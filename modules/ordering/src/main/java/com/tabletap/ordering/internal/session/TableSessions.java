package com.tabletap.ordering.internal.session;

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

import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.api.TableRef;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.ordering.TableSessionClosed;
import com.tabletap.common.events.ordering.TableSessionOpened;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.ordering.internal.OrderingErrors;

/**
 * Table sessions and who sits at them.
 *
 * <p>A diner access token joins exactly one session. Every diner request checks three things: the token
 * joined a session, the table's QR token is still the generation the diner signed in with (rotation
 * revokes access, even for a token that has not expired), and, to change anything, the session is open.
 */
@Service
public class TableSessions {

    private final TableSessionRepository sessions;
    private final SessionDinerRepository diners;
    private final TableDirectory tables;
    private final TableTokenGenerations generations;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ModuleOutbox outbox;
    private final Clock clock;

    TableSessions(TableSessionRepository sessions, SessionDinerRepository diners, TableDirectory tables,
            TableTokenGenerations generations, JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
            @Qualifier("orderingOutbox") ModuleOutbox orderingOutbox, Clock clock) {
        this.sessions = sessions;
        this.diners = diners;
        this.tables = tables;
        this.generations = generations;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.outbox = orderingOutbox;
        this.clock = clock;
    }

    /**
     * Seats the diner at their table's open session, opening one if there is none. Joining again with the
     * same token returns the same session; a token whose session has closed cannot join another.
     */
    public DinerSeat join(AuthenticatedUser diner) {
        TableRef table = currentTable(diner);
        return transactions.execute(status -> {
            var existing = diners.findByTokenId(diner.tokenId());
            if (existing.isPresent()) {
                return seat(diner, existing.get(), true);
            }
            Instant now = clock.instant();
            // The partial unique index allows one open session per table: concurrent first joins race on
            // the insert and every loser reads the winner's session.
            UUID newSession = UUID.randomUUID();
            int opened = jdbc.update("""
                    insert into ordering.table_sessions (id, restaurant_id, table_id, table_label, status, opened_at)
                    values (?, ?, ?, ?, 'OPEN', ?)
                    on conflict (table_id) where status = 'OPEN' do nothing""",
                    newSession, table.restaurantId().value(), table.tableId(), table.label(), Timestamp.from(now));
            if (opened == 1) {
                // Catalog keeps a copy, to refuse removing a table that has an open session.
                outbox.append(EventEnvelope.of(table.restaurantId(), new TableSessionOpened(newSession, table.tableId()),
                        clock));
            }
            UUID sessionId = jdbc.queryForObject(
                    "select id from ordering.table_sessions where table_id = ? and restaurant_id = ? and status = 'OPEN'",
                    UUID.class, table.tableId(), table.restaurantId().value());
            jdbc.update("""
                    insert into ordering.session_diners
                        (id, restaurant_id, session_id, diner_id, token_id, table_generation, joined_at)
                    values (?, ?, ?, ?, ?, ?, ?)
                    on conflict (token_id) do nothing""",
                    UUID.randomUUID(), table.restaurantId().value(), sessionId, diner.subjectId(), diner.tokenId(),
                    table.tokenGeneration(), Timestamp.from(now));
            return seat(diner, diners.findByTokenId(diner.tokenId()).orElseThrow(), true);
        });
    }

    /**
     * The diner's verified seat.
     *
     * @param mustBeOpen true for anything that changes the session (placing or cancelling orders)
     */
    @Transactional(readOnly = true)
    public DinerSeat requireSeat(AuthenticatedUser diner, boolean mustBeOpen) {
        // Checked against the local copy kept from TableTokenRotated events, not by calling catalog.
        if (!generations.stillValid(diner)) {
            throw OrderingErrors.tableAccessRevoked();
        }
        SessionDiner membership = diners.findByTokenId(diner.tokenId()).orElseThrow(OrderingErrors::notJoined);
        return seat(diner, membership, mustBeOpen);
    }

    @Transactional(readOnly = true)
    public TableSession get(RestaurantId restaurantId, UUID sessionId) {
        return sessions.findByIdAndRestaurantId(sessionId, restaurantId.value())
                .orElseThrow(OrderingErrors::sessionNotFound);
    }

    @Transactional(readOnly = true)
    public Page<TableSession> list(RestaurantId restaurantId, TableSession.Status status, Pageable pageable) {
        return sessions.findAll(restaurantId.value(), status, pageable);
    }

    @Transactional(readOnly = true)
    public long dinerCount(UUID sessionId) {
        return diners.countBySession(sessionId);
    }

    /**
     * Closes a session that has nothing to pay for (every order, if any, was rejected or cancelled).
     * Sessions with orders close when their bill is paid.
     */
    @Transactional
    public TableSession closeWithoutBill(AuthenticatedUser staff, UUID sessionId) {
        TableSession session = sessions.findForUpdate(sessionId, staff.restaurantId().value())
                .orElseThrow(OrderingErrors::sessionNotFound);
        if (!session.isOpen()) {
            throw OrderingErrors.sessionClosed();
        }
        Integer billable = jdbc.queryForObject("""
                select count(*) from ordering.orders
                where session_id = ? and status not in ('REJECTED', 'CANCELLED')""", Integer.class, sessionId);
        if (billable != null && billable > 0) {
            throw OrderingErrors.sessionHasOrders();
        }
        session.close(staff, clock.instant());
        cancelOpenWaiterCalls(sessionId);
        announceClosed(session);
        return session;
    }

    /** Locks the session against orders and other billing changes until the transaction ends. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public TableSession lockForBilling(RestaurantId restaurantId, UUID sessionId) {
        return sessions.findForUpdate(sessionId, restaurantId.value()).orElseThrow(OrderingErrors::sessionNotFound);
    }

    /** Closes a session whose bill was just paid, in the payment's transaction (session locked by the caller). */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void closeAfterPayment(AuthenticatedUser staff, TableSession lockedSession) {
        lockedSession.close(staff, clock.instant());
        cancelOpenWaiterCalls(lockedSession.id());
        announceClosed(lockedSession);
    }

    /** In the closing transaction (outbox): catalog then allows the table to be removed. */
    private void announceClosed(TableSession session) {
        outbox.append(EventEnvelope.of(session.restaurantId(), new TableSessionClosed(session.id(), session.tableId()),
                clock));
    }

    /** A closed table needs no waiter: its unanswered calls are withdrawn (no event; screens drop them). */
    void cancelOpenWaiterCalls(UUID sessionId) {
        jdbc.update("update ordering.waiter_calls set status = 'CANCELLED' where session_id = ? and status = 'OPEN'",
                sessionId);
    }

    /** Called inside an order's transaction: blocks a concurrent close until the order is recorded. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public boolean lockOpenForOrder(RestaurantId restaurantId, UUID sessionId) {
        return sessions.findForShare(sessionId, restaurantId.value()).map(TableSession::isOpen).orElse(false);
    }

    /**
     * The diner's table as catalog has it now; fails if it was removed or its QR token rotated since sign-in.
     * Used once per diner, on joining (it also gives the table's label); later requests use the local copy.
     */
    private TableRef currentTable(AuthenticatedUser diner) {
        UUID tableId = diner.tableId().orElseThrow(OrderingErrors::tableAccessRevoked);
        long generation = diner.tableGeneration().orElseThrow(OrderingErrors::tableAccessRevoked);
        TableRef table = tables.findById(diner.restaurantId(), tableId).orElseThrow(OrderingErrors::tableAccessRevoked);
        if (table.tokenGeneration() != generation) {
            throw OrderingErrors.tableAccessRevoked();
        }
        return table;
    }

    private DinerSeat seat(AuthenticatedUser diner, SessionDiner membership, boolean mustBeOpen) {
        if (!membership.restaurantId().equals(diner.restaurantId().value())) {
            throw OrderingErrors.notJoined(); // cannot happen with a valid token; never cross tenants
        }
        TableSession session = sessions.findByIdAndRestaurantId(membership.sessionId(), membership.restaurantId())
                .orElseThrow(OrderingErrors::notJoined);
        if (!session.tableId().equals(diner.tableId().orElse(null))) {
            throw OrderingErrors.tableAccessRevoked();
        }
        if (mustBeOpen && !session.isOpen()) {
            throw OrderingErrors.sessionClosed();
        }
        return new DinerSeat(diner.restaurantId(), membership.id(), membership.dinerId(), session);
    }
}
