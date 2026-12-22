package com.tabletap.ordering.internal.waiter;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.ordering.WaiterCallAcknowledged;
import com.tabletap.common.events.ordering.WaiterCalled;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.ordering.internal.OrderingErrors;
import com.tabletap.ordering.internal.config.OrderingProperties;
import com.tabletap.ordering.internal.session.DinerSeat;
import com.tabletap.ordering.internal.session.TableSession;
import com.tabletap.ordering.internal.session.TableSessions;

/**
 * "Call waiter". A table has at most one open call: calling again while it is open returns the same call
 * without alerting anyone again. New calls are rate-limited per table.
 */
@Service
public class WaiterCalls {

    /** @param created false when an open call already existed and was returned instead */
    public record Result(WaiterCall call, boolean created) {
    }

    private final TableSessions sessions;
    private final WaiterCallRepository calls;
    private final RateLimiter rateLimiter;
    private final OrderingProperties properties;
    private final ModuleOutbox outbox;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;

    WaiterCalls(TableSessions sessions, WaiterCallRepository calls, RateLimiter rateLimiter,
            OrderingProperties properties, @Qualifier("orderingOutbox") ModuleOutbox orderingOutbox, JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.sessions = sessions;
        this.calls = calls;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.outbox = orderingOutbox;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public Result call(AuthenticatedUser diner, String note) {
        DinerSeat seat = sessions.requireSeat(diner, true);
        TableSession session = seat.session();
        String cleanNote = note == null || note.isBlank() ? null : note.strip();
        Outcome outcome = transactions.execute(status -> {
            // One tap at a time per table: simultaneous taps find the first one's call instead of each
            // spending a rate-limit token. The lock is released when this transaction ends.
            jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null, "waiter-call:" + session.id());
            var open = calls.findOpen(session.id());
            if (open.isPresent()) {
                return new Outcome(open.get().id(), false);
            }
            rateLimiter.enforce(properties.waiterCallPolicy(), session.tableId().toString());
            UUID id = UUID.randomUUID();
            Instant now = clock.instant();
            jdbc.update("""
                    insert into ordering.waiter_calls (id, restaurant_id, session_id, table_id, table_label,
                        session_diner_id, note, status, created_at) values (?, ?, ?, ?, ?, ?, ?, 'OPEN', ?)""",
                    id, seat.restaurantId().value(), session.id(), session.tableId(), session.tableLabel(),
                    seat.sessionDinerId(), cleanNote, Timestamp.from(now));
            outbox.append(EventEnvelope.of(seat.restaurantId(), new WaiterCalled(id, session.id(), session.tableId(),
                    session.tableLabel(), cleanNote), clock));
            return new Outcome(id, true);
        });
        return new Result(calls.findById(outcome.callId()).orElseThrow(), outcome.created());
    }

    private record Outcome(UUID callId, boolean created) {
    }

    @Transactional
    public WaiterCall acknowledge(AuthenticatedUser waiter, UUID callId) {
        WaiterCall call = calls.findForUpdate(callId, waiter.restaurantId().value())
                .orElseThrow(OrderingErrors::waiterCallNotFound);
        if (call.status() != WaiterCall.Status.OPEN) {
            throw OrderingErrors.waiterCallNotOpen();
        }
        call.acknowledge(waiter.subjectId(), clock.instant());
        outbox.append(EventEnvelope.of(waiter.restaurantId(), new WaiterCallAcknowledged(call.id(), call.sessionId(),
                call.tableId(), call.tableLabel(), waiter.subjectId()), clock));
        return call;
    }

    @Transactional(readOnly = true)
    public Page<WaiterCall> list(RestaurantId restaurantId, WaiterCall.Status status, Pageable pageable) {
        return calls.search(restaurantId.value(), status, pageable);
    }

    /** The diner's table's open call, if any. */
    @Transactional(readOnly = true)
    public java.util.Optional<WaiterCall> openFor(AuthenticatedUser diner) {
        return calls.findOpen(sessions.requireSeat(diner, false).session().id());
    }
}
