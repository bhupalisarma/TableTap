package com.tabletap.ordering.internal.order;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.common.error.ApiException;
import com.tabletap.common.error.ErrorCodes;
import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.security.Role;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.ordering.internal.OrderingErrors;
import com.tabletap.ordering.internal.session.DinerSeat;
import com.tabletap.ordering.internal.session.TableSession;
import com.tabletap.ordering.internal.session.TableSessions;

/** Order transitions and reads. Every method is scoped by the caller's restaurant. */
@Service
public class OrderService {

    public record OrderWithHistory(Order order, List<OrderStatusChange> history) {
    }

    private final OrderRepository orders;
    private final OrderStatusChangeRepository history;
    private final TableSessions sessions;
    private final OrderEvents events;
    private final EntityManager entityManager;
    private final Clock clock;

    OrderService(OrderRepository orders, OrderStatusChangeRepository history, TableSessions sessions,
            OrderEvents events, EntityManager entityManager, Clock clock) {
        this.orders = orders;
        this.history = history;
        this.sessions = sessions;
        this.events = events;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /**
     * Moves an order to {@code to}. The order row is locked, so concurrent changes are applied one at a
     * time and each is checked against the state the previous one left.
     */
    @Transactional
    public Order transition(AuthenticatedUser actor, UUID orderId, OrderStatus to, String reason) {
        RestaurantId restaurant = actor.restaurantId();
        DinerSeat seat = actor.role() == Role.DINER ? sessions.requireSeat(actor, true) : null;
        Order order = orders.findForUpdate(orderId, restaurant.value()).orElseThrow(OrderingErrors::orderNotFound);
        if (seat != null) {
            if (!order.sessionId().equals(seat.session().id())) {
                throw OrderingErrors.orderNotFound(); // other tables' orders do not exist for a diner
            }
            if (!order.dinerId().equals(actor.subjectId())) {
                throw OrderingErrors.transitionNotAllowed(to); // a diner cancels only their own orders
            }
        }
        if (!OrderStateMachine.mayMoveTo(actor.role(), to)) {
            throw OrderingErrors.transitionNotAllowed(to);
        }
        OrderStatus from = order.status();
        if (!OrderStateMachine.canMove(from, to)) {
            throw OrderingErrors.invalidTransition(from, to);
        }
        Instant now = clock.instant();
        String cleanReason = reason == null || reason.isBlank() ? null : reason.strip();
        order.moveTo(to, now);
        entityManager.persist(new OrderStatusChange(restaurant.value(), order.id(), from, to, actor.subjectId(),
                actor.role().name(), cleanReason, now));
        TableSession session = sessions.get(restaurant, order.sessionId());
        events.statusChanged(order, session, from, actor.role().name(), cleanReason);
        return order;
    }

    @Transactional(readOnly = true)
    public OrderWithHistory get(RestaurantId restaurant, UUID orderId) {
        Order order = orders.findByIdAndRestaurantId(orderId, restaurant.value()).orElseThrow(OrderingErrors::orderNotFound);
        order.items().size();
        return new OrderWithHistory(order, history.history(orderId, restaurant.value()));
    }

    /** Before any order: used when the range has no start. */
    private static final Instant NO_START = Instant.EPOCH;
    /** After any order: used when the range has no end. */
    private static final Instant NO_END = Instant.parse("9999-12-31T00:00:00Z");

    /**
     * Orders placed in [from, to) (DR-040); a null bound leaves that side open.
     *
     * @throws ApiException VALIDATION_FAILED (400) if from is not before to
     */
    @Transactional(readOnly = true)
    public Page<Order> search(RestaurantId restaurant, Collection<OrderStatus> statuses, UUID sessionId,
            Instant from, Instant to, Pageable pageable) {
        requireRange(from, to);
        Collection<OrderStatus> wanted = statuses == null || statuses.isEmpty() ? EnumSet.allOf(OrderStatus.class) : statuses;
        Page<Order> page = orders.search(restaurant.value(), wanted, sessionId, from == null ? NO_START : from,
                to == null ? NO_END : to, pageable);
        page.forEach(o -> o.items().size());
        return page;
    }

    /** How many orders of each status were placed in [from, to): every status is present, zero if none (DR-040). */
    @Transactional(readOnly = true)
    public Map<OrderStatus, Long> countByStatus(RestaurantId restaurant, Instant from, Instant to) {
        requireRange(from, to);
        Map<OrderStatus, Long> counts = new EnumMap<>(OrderStatus.class);
        for (OrderStatus status : OrderStatus.values()) {
            counts.put(status, 0L);
        }
        for (Object[] row : orders.countByStatus(restaurant.value(), from == null ? NO_START : from,
                to == null ? NO_END : to)) {
            counts.put((OrderStatus) row[0], (Long) row[1]);
        }
        return counts;
    }

    private static void requireRange(Instant from, Instant to) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_FAILED, "from must be before to");
        }
    }

    @Transactional(readOnly = true)
    public List<Order> forSession(RestaurantId restaurant, UUID sessionId) {
        List<Order> found = orders.findBySession(restaurant.value(), sessionId);
        found.forEach(o -> o.items().size());
        return found;
    }

    /** The diner's own table session, with all of its orders (every diner at the table sees them). */
    @Transactional(readOnly = true)
    public List<Order> forDiner(AuthenticatedUser diner) {
        DinerSeat seat = sessions.requireSeat(diner, false);
        return forSession(seat.restaurantId(), seat.session().id());
    }
}
