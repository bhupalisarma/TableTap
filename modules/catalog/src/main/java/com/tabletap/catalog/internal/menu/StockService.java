package com.tabletap.catalog.internal.menu;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.ReservationResult;
import com.tabletap.catalog.api.ReservationResult.Reason;
import com.tabletap.catalog.api.ReservedLine;
import com.tabletap.catalog.api.StockReservations;
import com.tabletap.catalog.internal.restaurant.MenuVersions;
import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

/**
 * Limited stock. Reservations take portions with one conditional update per item
 * ({@code stock >= quantity}), so two orders racing for the last portion cannot both get it; the
 * database's {@code check (stock >= 0)} backs this up.
 *
 * <p>Deadlocks are avoided by always updating an order's items in the same (ID) order.
 */
@Service
class StockService implements StockReservations {

    /** What a reservation row remembers per line: enough to answer a retry and to put stock back. */
    record StoredLine(UUID itemId, String name, long unitPricePaise, int quantity, boolean limited) {
    }

    private record ItemRow(UUID id, String name, long pricePaise, boolean available, boolean archived, Integer stock) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final MenuVersions menuVersions;
    private final AvailabilityChanges availability;
    private final JsonMapper json;
    private final Clock clock;

    StockService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, MenuVersions menuVersions,
            AvailabilityChanges availability, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        // Always a transaction of its own: this is another service's operation, even when it runs in the
        // same process. Joining a caller's transaction would let a rejection mark the caller's work
        // rollback-only, and would behave differently from microservices mode.
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.menuVersions = menuVersions;
        this.availability = availability;
        this.json = json;
        this.clock = clock;
    }

    // ---- reservations (used by ordering) ----

    @Override
    public ReservationResult reserve(RestaurantId restaurantId, UUID reservationId, List<ReservationLine> lines) {
        Objects.requireNonNull(restaurantId, "restaurantId");
        Objects.requireNonNull(reservationId, "reservationId");
        Map<UUID, Integer> wanted = merge(lines);
        return transactions.execute(status -> {
            Instant now = clock.instant();
            // Claim the ID first. A concurrent call with the same ID waits here until this one commits or
            // rolls back, then sees the outcome: the reservation can never be taken twice.
            int claimed = jdbc.update("""
                    insert into catalog.stock_reservations (reservation_id, restaurant_id, status, lines, created_at)
                    select ?, id, 'RESERVED', '[]'::jsonb, ? from catalog.restaurants where id = ?
                    on conflict (reservation_id) do nothing""",
                    reservationId, Timestamp.from(now), restaurantId.value());
            if (claimed == 0) {
                ReservationResult earlier = earlierOutcome(restaurantId, reservationId);
                if (earlier != null) {
                    return earlier;
                }
                status.setRollbackOnly(); // unknown restaurant: nothing here can be ordered
                return new ReservationResult.Rejected(Reason.ITEM_UNAVAILABLE, List.copyOf(wanted.keySet()));
            }

            Map<UUID, ItemRow> rows = loadItems(restaurantId, wanted.keySet());
            List<UUID> unavailable = wanted.keySet().stream()
                    .filter(id -> !rows.containsKey(id) || !rows.get(id).available() || rows.get(id).archived())
                    .toList();
            if (!unavailable.isEmpty()) {
                status.setRollbackOnly();
                return new ReservationResult.Rejected(Reason.ITEM_UNAVAILABLE, unavailable);
            }

            List<UUID> insufficient = new ArrayList<>();
            List<ItemRow> soldOut = new ArrayList<>();
            List<StoredLine> stored = new ArrayList<>();
            for (Map.Entry<UUID, Integer> line : wanted.entrySet()) { // ID order: see class comment
                ItemRow row = rows.get(line.getKey());
                int quantity = line.getValue();
                if (row.stock() != null) {
                    Integer left = jdbc.query("""
                            update catalog.menu_items set stock = stock - ?, updated_at = ?
                            where id = ? and restaurant_id = ? and available and not archived
                              and (stock is null or stock >= ?)
                            returning stock""",
                            rs -> rs.next() ? (Integer) rs.getObject(1) : Integer.valueOf(-1),
                            quantity, Timestamp.from(now), row.id(), restaurantId.value(), quantity);
                    if (left != null && left == -1) {
                        insufficient.add(row.id());
                        continue;
                    }
                    if (left != null && left == 0) {
                        soldOut.add(row);
                    }
                }
                stored.add(new StoredLine(row.id(), row.name(), row.pricePaise(), quantity, row.stock() != null));
            }
            if (!insufficient.isEmpty()) {
                status.setRollbackOnly();
                return new ReservationResult.Rejected(Reason.INSUFFICIENT_STOCK, insufficient);
            }

            for (ItemRow row : soldOut) {
                availability.record(restaurantId, row.id(), row.name(), true, false,
                        ItemAvailabilityChanged.Reason.SOLD_OUT);
            }
            if (!soldOut.isEmpty()) {
                menuVersions.increment(restaurantId);
            }
            jdbc.update("update catalog.stock_reservations set lines = ?::jsonb where reservation_id = ?",
                    json.writeValueAsString(stored), reservationId);
            return reserved(reservationId, stored);
        });
    }

    @Override
    public boolean release(RestaurantId restaurantId, UUID reservationId) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            Instant now = clock.instant();
            String linesJson = jdbc.query("""
                    update catalog.stock_reservations set status = 'RELEASED', released_at = ?
                    where reservation_id = ? and restaurant_id = ? and status = 'RESERVED'
                    returning lines::text""",
                    rs -> rs.next() ? rs.getString(1) : null, Timestamp.from(now), reservationId, restaurantId.value());
            if (linesJson == null) {
                return false; // already released, or never reserved
            }
            TreeMap<UUID, StoredLine> limited = new TreeMap<>();
            for (StoredLine line : json.readValue(linesJson, StoredLine[].class)) {
                if (line.limited()) {
                    limited.put(line.itemId(), line);
                }
            }
            boolean restocked = false;
            for (StoredLine line : limited.values()) {
                // Stock that the owner stopped tracking since (null) stays untracked.
                ItemRow row = jdbc.query("""
                        update catalog.menu_items set stock = stock + ?, updated_at = ?
                        where id = ? and restaurant_id = ? and stock is not null
                        returning id, name, price_paise, available, archived, stock""",
                        rs -> rs.next() ? itemRow(rs) : null,
                        line.quantity(), Timestamp.from(now), line.itemId(), restaurantId.value());
                if (row != null && row.stock() == line.quantity() && row.available() && !row.archived()) {
                    availability.record(restaurantId, row.id(), row.name(), false, true,
                            ItemAvailabilityChanged.Reason.RESTOCKED);
                    restocked = true;
                }
            }
            if (restocked) {
                menuVersions.increment(restaurantId);
            }
            return true;
        }));
    }

    // ---- helpers ----

    private static Map<UUID, Integer> merge(List<ReservationLine> lines) {
        if (lines == null || lines.isEmpty()) {
            throw new IllegalArgumentException("A reservation needs at least one line");
        }
        TreeMap<UUID, Integer> merged = new TreeMap<>();
        for (ReservationLine line : lines) {
            merged.merge(line.itemId(), line.quantity(), Math::addExact);
        }
        return merged;
    }

    private ReservationResult earlierOutcome(RestaurantId restaurantId, UUID reservationId) {
        return jdbc.query("select restaurant_id, status, lines::text from catalog.stock_reservations where reservation_id = ?",
                rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    if (!restaurantId.value().equals(rs.getObject(1, UUID.class))) {
                        throw new IllegalStateException("Reservation " + reservationId + " belongs to another restaurant");
                    }
                    if ("RELEASED".equals(rs.getString(2))) {
                        return new ReservationResult.Rejected(Reason.ALREADY_RELEASED, List.of());
                    }
                    return reserved(reservationId, List.of(json.readValue(rs.getString(3), StoredLine[].class)));
                }, reservationId);
    }

    private static ReservationResult.Reserved reserved(UUID reservationId, List<StoredLine> stored) {
        return new ReservationResult.Reserved(reservationId, stored.stream()
                .map(l -> new ReservedLine(l.itemId(), l.name(), l.unitPricePaise(), l.quantity()))
                .toList());
    }

    private Map<UUID, ItemRow> loadItems(RestaurantId restaurantId, Set<UUID> ids) {
        Map<UUID, ItemRow> rows = new HashMap<>();
        jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    select id, name, price_paise, available, archived, stock from catalog.menu_items
                    where restaurant_id = ? and id = any(?)""");
            statement.setObject(1, restaurantId.value());
            statement.setArray(2, connection.createArrayOf("uuid", ids.toArray()));
            return statement;
        }, (ResultSet rs) -> {
            ItemRow row = itemRow(rs);
            rows.put(row.id(), row);
        });
        return rows;
    }

    private static ItemRow itemRow(ResultSet rs) throws SQLException {
        return new ItemRow(rs.getObject("id", UUID.class), rs.getString("name"), rs.getLong("price_paise"),
                rs.getBoolean("available"), rs.getBoolean("archived"), (Integer) rs.getObject("stock"));
    }
}
