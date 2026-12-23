package com.tabletap.ordering.internal.billing;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.ordering.BillPaid;
import com.tabletap.common.events.ordering.BillRequested;
import com.tabletap.common.events.ordering.BillSplitChanged;
import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.ordering.internal.OrderingErrors;
import com.tabletap.ordering.internal.order.OrderService;
import com.tabletap.ordering.internal.session.TableSession;
import com.tabletap.ordering.internal.session.TableSessions;

/**
 * Bills: the table session's total, split equally or by items, marked paid at the counter (no payment
 * integration), which closes the session.
 * <p>
 * Every change takes the session's row lock, which also stops orders being added meanwhile (placement
 * holds a shared lock on the same row). While a bill is open its amounts are computed from the orders, so
 * it is always current; paying records the total and every share.
 */
@Service
public class Billing {

    /** A billable order line (from an order that was not rejected or cancelled). */
    public record Line(long orderItemId, UUID orderId, UUID orderedBy, String name, int quantity, long unitPricePaise,
            long lineTotalPaise, List<UUID> sharedBy) {
    }

    /** A diner at the table, labelled by the order in which they joined. */
    public record Diner(UUID id, String label) {
    }

    /**
     * Everything a bill screen shows. {@code bill} is null until the bill is first requested, split or paid.
     *
     * @param ordersInProgress orders not yet served (they are on the bill, but payment waits for them)
     */
    public record Statement(TableSession session, Bill bill, List<Diner> diners, List<Line> lines, long totalPaise,
            long ordersInProgress, List<BillSplit.Share> shares, Map<Long, List<UUID>> assignments) {

        public BillSplit.Mode splitMode() {
            return bill == null ? BillSplit.Mode.NONE : bill.splitMode();
        }

        /** 0 until the split is first changed. */
        public int splitVersion() {
            return bill == null ? 0 : bill.splitVersion();
        }

        public CurrentSplit currentSplit() {
            return new CurrentSplit(splitMode(), bill == null ? null : bill.splitWays(),
                    assignments.entrySet().stream().map(e -> new ItemSharers(e.getKey(), e.getValue())).toList(),
                    splitVersion(), shares);
        }
    }

    /**
     * What a split change asks for.
     *
     * @param basedOnVersion the split version the client last saw; the change is refused if it has moved on
     */
    public record SplitRequest(BillSplit.Mode mode, Integer ways, Map<Long, List<UUID>> sharedBy, int basedOnVersion) {
    }

    public record ItemSharers(long orderItemId, List<UUID> dinerIds) {
    }

    /** The split as it is now: returned with a conflict, so the client can show it and decide again. */
    public record CurrentSplit(BillSplit.Mode mode, Integer ways, List<ItemSharers> sharedBy, int version,
            List<BillSplit.Share> shares) {
    }

    /** @param replayed true when the bill had already been paid (a repeated click) */
    public record Payment(Statement statement, boolean replayed) {
    }

    private final TableSessions sessions;
    private final OrderService orders;
    private final BillRepository bills;
    private final JdbcTemplate jdbc;
    private final ModuleOutbox outbox;
    private final Clock clock;

    Billing(TableSessions sessions, OrderService orders, BillRepository bills, JdbcTemplate jdbc,
            @Qualifier("orderingOutbox") ModuleOutbox orderingOutbox, Clock clock) {
        this.sessions = sessions;
        this.orders = orders;
        this.bills = bills;
        this.jdbc = jdbc;
        this.outbox = orderingOutbox;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Statement forDiner(AuthenticatedUser diner) {
        return statement(sessions.requireSeat(diner, false).session());
    }

    @Transactional(readOnly = true)
    public Statement forStaff(AuthenticatedUser staff, UUID sessionId) {
        return statement(sessions.get(staff.restaurantId(), sessionId));
    }

    @Transactional(readOnly = true)
    public Page<Bill> list(RestaurantId restaurantId, Bill.Status status, boolean requestedOnly, Pageable pageable) {
        return bills.search(restaurantId.value(), status, requestedOnly, pageable);
    }

    /** A diner asks for the bill. Asking again changes nothing and alerts no one. */
    @Transactional
    public Statement request(AuthenticatedUser diner) {
        TableSession session = lockOpen(diner.restaurantId(), sessions.requireSeat(diner, true).session().id());
        Statement current = statement(session);
        if (current.lines().isEmpty()) {
            throw OrderingErrors.nothingToBill();
        }
        Bill bill = ensureBill(session);
        if (bill.markRequested(diner, clock.instant())) {
            outbox.append(EventEnvelope.of(diner.restaurantId(), new BillRequested(bill.id(), session.id(),
                    session.tableId(), session.tableLabel(), current.totalPaise()), clock));
        }
        return statement(session);
    }

    @Transactional
    public Statement splitForDiner(AuthenticatedUser diner, SplitRequest request) {
        return split(diner, sessions.requireSeat(diner, true).session().id(), request);
    }

    @Transactional
    public Statement split(AuthenticatedUser user, UUID sessionId, SplitRequest request) {
        TableSession session = lockOpen(user.restaurantId(), sessionId);
        Statement current = statement(session);
        if (request.basedOnVersion() != current.splitVersion()) {
            // Checked under the session lock, so two changes based on the same version cannot both pass.
            throw OrderingErrors.splitChanged(current.currentSplit());
        }
        validate(request, current);
        Bill bill = ensureBill(session);
        bill.split(request.mode(), request.ways());
        jdbc.update("delete from ordering.bill_item_assignments where bill_id = ?", bill.id());
        if (request.mode() == BillSplit.Mode.BY_ITEMS && request.sharedBy() != null) {
            List<Object[]> rows = new ArrayList<>();
            request.sharedBy().forEach((item, diners) -> diners.stream().distinct()
                    .forEach(d -> rows.add(new Object[] {bill.id(), item, d})));
            jdbc.batchUpdate("""
                    insert into ordering.bill_item_assignments (bill_id, order_item_id, session_diner_id)
                    values (?, ?, ?)""", rows);
        }
        bills.flush();
        Statement after = statement(session);
        // Same transaction (outbox): realtime pushes it to the table, so every screen there sees the new split.
        outbox.append(EventEnvelope.of(user.restaurantId(), splitChanged(after), clock));
        return after;
    }

    private static BillSplitChanged splitChanged(Statement s) {
        return new BillSplitChanged(s.bill().id(), s.session().id(), s.session().tableId(), s.splitVersion(),
                s.splitMode().name(), s.bill().splitWays(), s.totalPaise(),
                s.shares().stream().map(sh -> new BillSplitChanged.Share(sh.position(), sh.label(), sh.dinerId(),
                        sh.amountPaise())).toList(),
                s.lines().stream().map(l -> new BillSplitChanged.ItemSharers(l.orderItemId(), l.sharedBy())).toList());
    }

    /**
     * Staff record that the table paid at the counter. Closes the session. Repeating it returns the paid bill.
     * <p>
     * Orders still with the kitchen (PLACED, ACCEPTED, PREPARING) always block payment. READY orders block it
     * too, unless {@code serveReadyOrders}: then they are marked SERVED by this staff member in the same
     * transaction (the food is on its way to the table as they pay).
     */
    @Transactional
    public Payment markPaid(AuthenticatedUser staff, UUID sessionId, boolean serveReadyOrders) {
        TableSession session = sessions.lockForBilling(staff.restaurantId(), sessionId);
        var existing = bills.findBySessionIdAndRestaurantId(sessionId, staff.restaurantId().value());
        if (existing.isPresent() && existing.get().isPaid()) {
            return new Payment(statement(session), true);
        }
        if (!session.isOpen()) {
            throw OrderingErrors.sessionClosed();
        }
        if (statement(session).lines().isEmpty()) {
            throw OrderingErrors.nothingToBill();
        }
        long notReady = countOrders(session, "'PLACED', 'ACCEPTED', 'PREPARING'");
        if (notReady > 0) {
            throw OrderingErrors.ordersInProgress(notReady); // still with the kitchen: never served on payment
        }
        List<UUID> ready = jdbc.queryForList("""
                select id from ordering.orders where session_id = ? and restaurant_id = ? and status = 'READY'
                order by created_at, id""", UUID.class, session.id(), session.restaurantId().value());
        if (!ready.isEmpty() && !serveReadyOrders) {
            throw OrderingErrors.ordersReady(ready.size());
        }
        for (UUID orderId : ready) {
            // Same transaction: recorded with the waiter as actor, and undone if the payment fails.
            orders.transition(staff, orderId, OrderStatus.SERVED, "Served when the bill was paid");
        }
        Statement current = statement(session);
        Bill bill = ensureBill(session);
        Instant now = clock.instant();
        bill.markPaid(current.totalPaise(), staff, now);
        List<Object[]> rows = current.shares().stream()
                .map(s -> new Object[] {bill.id(), s.position(), s.label(), s.dinerId(), s.amountPaise()}).toList();
        jdbc.batchUpdate("""
                insert into ordering.bill_shares (bill_id, position, label, session_diner_id, amount_paise)
                values (?, ?, ?, ?, ?)""", rows);
        sessions.closeAfterPayment(staff, session);
        outbox.append(EventEnvelope.of(staff.restaurantId(), new BillPaid(bill.id(), session.id(), session.tableId(),
                session.tableLabel(), current.totalPaise(), staff.subjectId()), clock));
        bills.flush();
        return new Payment(statement(session), false);
    }

    private long countOrders(TableSession session, String statuses) {
        Long count = jdbc.queryForObject("select count(*) from ordering.orders where session_id = ? and restaurant_id = ? "
                + "and status in (" + statuses + ")", Long.class, session.id(), session.restaurantId().value());
        return count == null ? 0 : count;
    }

    private TableSession lockOpen(RestaurantId restaurantId, UUID sessionId) {
        TableSession session = sessions.lockForBilling(restaurantId, sessionId);
        if (!session.isOpen()) {
            throw OrderingErrors.sessionClosed();
        }
        return session;
    }

    private Bill ensureBill(TableSession session) {
        jdbc.update("""
                insert into ordering.bills (id, restaurant_id, session_id, table_id, table_label, status, split_mode,
                    created_at) values (?, ?, ?, ?, ?, 'OPEN', 'NONE', ?)
                on conflict (session_id) do nothing""", UUID.randomUUID(), session.restaurantId().value(), session.id(),
                session.tableId(), session.tableLabel(), Timestamp.from(clock.instant()));
        return bills.findBySessionIdAndRestaurantId(session.id(), session.restaurantId().value()).orElseThrow();
    }

    private void validate(SplitRequest request, Statement current) {
        if (request.mode() == null) {
            throw OrderingErrors.invalidSplit("Choose a split: NONE, EQUAL or BY_ITEMS");
        }
        if (request.mode() == BillSplit.Mode.EQUAL && (request.ways() == null || request.ways() < 2 || request.ways() > 50)) {
            throw OrderingErrors.invalidSplit("An equal split needs 'ways' between 2 and 50");
        }
        if (request.mode() != BillSplit.Mode.BY_ITEMS) {
            return;
        }
        if (current.lines().isEmpty()) {
            throw OrderingErrors.nothingToBill();
        }
        if (request.sharedBy() == null) {
            return;
        }
        Set<Long> items = new HashSet<>();
        current.lines().forEach(l -> items.add(l.orderItemId()));
        Set<UUID> diners = new HashSet<>();
        current.diners().forEach(d -> diners.add(d.id()));
        request.sharedBy().forEach((item, sharers) -> {
            if (!items.contains(item)) {
                throw OrderingErrors.invalidSplit("Item " + item + " is not on this table's bill");
            }
            if (sharers == null || sharers.isEmpty()) {
                throw OrderingErrors.invalidSplit("Item " + item + " needs at least one diner to pay for it");
            }
            if (!diners.containsAll(sharers)) {
                throw OrderingErrors.invalidSplit("Only diners at this table can share item " + item);
            }
        });
    }

    private Statement statement(TableSession session) {
        UUID restaurantId = session.restaurantId().value();
        Bill bill = bills.findBySessionIdAndRestaurantId(session.id(), restaurantId).orElse(null);
        List<Diner> diners = new ArrayList<>();
        jdbc.query("select id from ordering.session_diners where session_id = ? and restaurant_id = ? order by joined_at, id",
                rs -> {
                    diners.add(new Diner(rs.getObject(1, UUID.class), "Diner " + (diners.size() + 1)));
                }, session.id(), restaurantId);
        Map<Long, List<UUID>> sharedBy = new LinkedHashMap<>();
        if (bill != null) {
            jdbc.query("""
                    select a.order_item_id, a.session_diner_id from ordering.bill_item_assignments a
                    join ordering.session_diners d on d.id = a.session_diner_id
                    where a.bill_id = ? order by a.order_item_id, d.joined_at, d.id""",
                    rs -> {
                        sharedBy.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getObject(2, UUID.class));
                    }, bill.id());
        }
        List<Line> lines = jdbc.query("""
                select oi.id, oi.order_id, o.session_diner_id, oi.name, oi.quantity, oi.unit_price_paise,
                       oi.line_total_paise
                from ordering.order_items oi join ordering.orders o on o.id = oi.order_id
                where o.session_id = ? and o.restaurant_id = ? and o.status not in ('REJECTED', 'CANCELLED')
                order by o.created_at, o.id, oi.position""",
                (rs, n) -> {
                    long itemId = rs.getLong(1);
                    UUID orderedBy = rs.getObject(3, UUID.class);
                    return new Line(itemId, rs.getObject(2, UUID.class), orderedBy, rs.getString(4), rs.getInt(5),
                            rs.getLong(6), rs.getLong(7), List.copyOf(sharedBy.getOrDefault(itemId, List.of(orderedBy))));
                }, session.id(), restaurantId);
        Long inProgress = jdbc.queryForObject("""
                select count(*) from ordering.orders where session_id = ? and restaurant_id = ?
                and status in ('PLACED', 'ACCEPTED', 'PREPARING', 'READY')""", Long.class, session.id(), restaurantId);
        long total = lines.stream().mapToLong(Line::lineTotalPaise).sum();
        List<BillSplit.Share> shares;
        if (bill != null && bill.isPaid()) {
            shares = jdbc.query("""
                    select position, label, session_diner_id, amount_paise from ordering.bill_shares
                    where bill_id = ? order by position""",
                    (rs, n) -> new BillSplit.Share(rs.getInt(1), rs.getString(2), rs.getObject(3, UUID.class),
                            rs.getLong(4)), bill.id());
        } else {
            BillSplit.Mode mode = bill == null ? BillSplit.Mode.NONE : bill.splitMode();
            shares = BillSplit.compute(mode, bill == null ? null : bill.splitWays(),
                    diners.stream().map(Diner::id).toList(),
                    lines.stream().map(l -> new BillSplit.Item(l.orderItemId(), l.orderedBy(), l.lineTotalPaise())).toList(),
                    sharedBy);
        }
        return new Statement(session, bill, List.copyOf(diners), lines, total, inProgress == null ? 0 : inProgress,
                shares, sharedBy);
    }
}
