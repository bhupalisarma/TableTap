package com.tabletap.ordering.internal.order;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.ReservationResult;
import com.tabletap.catalog.api.ReservedLine;
import com.tabletap.catalog.api.StockReservations;
import com.tabletap.common.error.DependencyUnavailableException;
import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.ordering.internal.OrderingErrors;
import com.tabletap.ordering.internal.session.DinerSeat;
import com.tabletap.ordering.internal.session.TableSessions;

/**
 * Places an order exactly once per idempotency key, in three steps, none of which holds a database
 * transaction open across the call to the catalog (a remote call in microservices mode):
 *
 * <ol>
 * <li><b>Claim</b> the key (own transaction, committed at once), fixing the order ID.</li>
 * <li><b>Reserve</b> stock in the catalog under that order ID. Idempotent, so it may be repeated.</li>
 * <li><b>Record</b> the order, its history and the {@code OrderPlaced} event, and mark the key completed,
 * in one transaction that also holds a shared lock on the table session (so it cannot close meanwhile).</li>
 * </ol>
 *
 * A request that dies between steps leaves the key PENDING. A retry after
 * {@code pending-takeover-after} finishes it (same order ID, so the reservation is reused). If nobody
 * retries, {@link AbandonedPlacementSweeper} releases the stock after {@code abandon-after}.
 */
@Service
public class OrderPlacement {

    public record Line(UUID itemId, int quantity, String note) {
    }

    public record Result(Order order, boolean replayed) {
    }

    private enum Recorded { OK, SESSION_CLOSED, LOST_RACE }

    private final TableSessions sessions;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OrderPlacement.class);

    private final IdempotencyKeys keys;
    private final StockReservations stock;
    private final OrderRepository orders;
    private final EntityManager entityManager;
    private final OrderEvents events;
    private final OrderNumbers numbers;
    private final TransactionTemplate transactions;
    private final Clock clock;

    OrderPlacement(TableSessions sessions, IdempotencyKeys keys, StockReservations stock, OrderRepository orders,
            EntityManager entityManager, OrderEvents events, OrderNumbers numbers,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.numbers = numbers;
        this.sessions = sessions;
        this.keys = keys;
        this.stock = stock;
        this.orders = orders;
        this.entityManager = entityManager;
        this.events = events;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public Result place(AuthenticatedUser diner, String idempotencyKey, List<Line> lines) {
        if (!IdempotencyKeys.wellFormed(idempotencyKey)) {
            throw OrderingErrors.idempotencyKeyMissing();
        }
        DinerSeat seat = sessions.requireSeat(diner, true);
        RestaurantId restaurant = seat.restaurantId();

        // 1. Claim
        IdempotencyKeys.Claim claim = keys.claim(restaurant, seat.sessionDinerId(), idempotencyKey, hash(lines));
        if (claim instanceof IdempotencyKeys.Claim.Completed done) {
            return replay(restaurant, done.orderId());
        }
        UUID orderId = switch (claim) {
            case IdempotencyKeys.Claim.Fresh fresh -> fresh.orderId();
            case IdempotencyKeys.Claim.TakenOver takenOver -> takenOver.orderId();
            case IdempotencyKeys.Claim.Completed done -> done.orderId(); // handled above
            case IdempotencyKeys.Claim.Rejected rejected -> throw OrderingErrors.byCode(rejected.errorCode(), rejected.itemIds());
            case IdempotencyKeys.Claim.InProgress inProgress -> throw OrderingErrors.orderInProgress();
            case IdempotencyKeys.Claim.Mismatch mismatch -> throw OrderingErrors.idempotencyKeyReused();
        };

        // 2. Reserve
        ReservationResult reservation;
        try {
            reservation = stock.reserve(restaurant, orderId,
                    lines.stream().map(l -> new ReservationLine(l.itemId(), l.quantity())).toList());
        } catch (DependencyUnavailableException e) {
            // Stock may or may not have been reserved. Hand the key back at once: a retry with the same key
            // takes it over with the same order ID, and reserving is idempotent per order ID. If nobody
            // retries, the sweeper releases whatever was reserved.
            keys.releaseForRetry(seat.sessionDinerId(), idempotencyKey);
            throw e;
        }
        if (reservation instanceof ReservationResult.Rejected rejected) {
            String code = switch (rejected.reason()) {
                case ITEM_UNAVAILABLE -> "ITEMS_UNAVAILABLE";
                case INSUFFICIENT_STOCK -> "INSUFFICIENT_STOCK";
                case ALREADY_RELEASED -> "ORDER_NOT_PLACED";
            };
            // The item IDs are kept with the refusal, so a retry with the same key gets the same body.
            List<UUID> itemIds = code.equals("ORDER_NOT_PLACED") ? List.of() : rejected.itemIds();
            keys.reject(seat.sessionDinerId(), idempotencyKey, code, itemIds);
            throw OrderingErrors.byCode(code, itemIds);
        }
        ReservationResult.Reserved reserved = (ReservationResult.Reserved) reservation;

        // 3. Record
        Recorded outcome = transactions.execute(status -> {
            if (!sessions.lockOpenForOrder(restaurant, seat.session().id())) {
                return Recorded.SESSION_CLOSED;
            }
            if (!keys.complete(seat.sessionDinerId(), idempotencyKey, orderId)) {
                return Recorded.LOST_RACE;
            }
            Instant now = clock.instant();
            // Taken last, just before the insert: the counter row stays locked only for the rest of this transaction.
            Order order = new Order(orderId, numbers.next(restaurant), restaurant, seat.session().id(), seat.sessionDinerId(), seat.dinerId(),
                    items(lines, reserved), now);
            entityManager.persist(order);
            entityManager.persist(new OrderStatusChange(restaurant.value(), orderId, null, OrderStatus.PLACED,
                    diner.subjectId(), diner.role().name(), null, now));
            events.placed(order, seat.session());
            return Recorded.OK;
        });
        return switch (outcome) {
            case OK -> new Result(orders.findByIdAndRestaurantId(orderId, restaurant.value()).orElseThrow(), false);
            case SESSION_CLOSED -> {
                // Release first: if it fails, the key stays PENDING and the sweeper releases the stock later.
                try {
                    stock.release(restaurant, orderId);
                    keys.reject(seat.sessionDinerId(), idempotencyKey, "TABLE_SESSION_CLOSED", List.of());
                } catch (DependencyUnavailableException e) {
                    log.warn("Could not release stock of order {} at a closed table now; the sweeper will", orderId);
                }
                throw OrderingErrors.sessionClosed();
            }
            case LOST_RACE -> switch (keys.outcome(seat.sessionDinerId(), idempotencyKey)) {
                case IdempotencyKeys.Claim.Completed done -> replay(restaurant, done.orderId());
                case IdempotencyKeys.Claim.Rejected rejected -> throw OrderingErrors.byCode(rejected.errorCode(), rejected.itemIds());
                default -> throw OrderingErrors.orderInProgress();
            };
        };
    }

    private Result replay(RestaurantId restaurant, UUID orderId) {
        return new Result(orders.findByIdAndRestaurantId(orderId, restaurant.value())
                .orElseThrow(OrderingErrors::orderNotPlaced), true);
    }

    /** Lines keep the diner's order and notes; names and prices come from the reservation. */
    private static List<OrderItem> items(List<Line> lines, ReservationResult.Reserved reserved) {
        Map<UUID, ReservedLine> byItem = reserved.lines().stream()
                .collect(Collectors.toMap(ReservedLine::itemId, Function.identity()));
        List<OrderItem> items = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            ReservedLine priced = byItem.get(line.itemId());
            items.add(new OrderItem(line.itemId(), priced.name(), priced.unitPricePaise(), line.quantity(),
                    cleanNote(line.note()), i));
        }
        return items;
    }

    private static String cleanNote(String note) {
        return note == null || note.isBlank() ? null : note.strip();
    }

    /** Same key with a different body must be refused, so the body is fingerprinted. */
    static String hash(List<Line> lines) {
        StringBuilder canonical = new StringBuilder();
        for (Line line : lines) {
            String note = cleanNote(line.note());
            canonical.append(line.itemId()).append('|').append(line.quantity()).append('|')
                    .append(note == null ? "" : note.length() + ":" + note).append('\n');
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
