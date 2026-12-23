package com.tabletap.ordering.internal.order;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.ordering.internal.config.OrderingProperties;

/**
 * The idempotency record of order placement, keyed by the diner's seat and the client's key.
 * See {@link OrderPlacement} for how the states are used.
 */
@Component
class IdempotencyKeys {

    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{8,100}");

    sealed interface Claim {
        /** First use: go ahead and place the order under this ID. */
        record Fresh(UUID orderId) implements Claim {
        }

        /** An earlier attempt went silent; this retry finishes it, under the same order ID. */
        record TakenOver(UUID orderId) implements Claim {
        }

        record Completed(UUID orderId) implements Claim {
        }

        record Rejected(String errorCode) implements Claim {
        }

        record InProgress() implements Claim {
        }

        record Mismatch() implements Claim {
        }
    }

    record Pending(RestaurantId restaurantId, UUID sessionDinerId, String key, UUID orderId) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate ownTransaction;
    private final OrderingProperties properties;
    private final Clock clock;

    IdempotencyKeys(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, OrderingProperties properties,
            Clock clock) {
        this.jdbc = jdbc;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.properties = properties;
        this.clock = clock;
    }

    static boolean wellFormed(String key) {
        return key != null && FORMAT.matcher(key).matches();
    }

    /**
     * Claims the key, in a transaction of its own that commits at once. A concurrent request with the same
     * key waits on the primary key until this commits, then sees the claim and is told to retry.
     */
    Claim claim(RestaurantId restaurantId, UUID sessionDinerId, String key, String requestHash) {
        return ownTransaction.execute(status -> {
            Timestamp now = Timestamp.from(clock.instant());
            UUID orderId = UUID.randomUUID();
            int inserted = jdbc.update("""
                    insert into ordering.idempotency_keys (session_diner_id, idempotency_key, restaurant_id,
                        request_hash, order_id, status, created_at, updated_at)
                    values (?, ?, ?, ?, ?, 'PENDING', ?, ?)
                    on conflict (session_diner_id, idempotency_key) do nothing""",
                    sessionDinerId, key, restaurantId.value(), requestHash, orderId, now, now);
            if (inserted == 1) {
                return new Claim.Fresh(orderId);
            }
            return jdbc.query("""
                    select request_hash, order_id, status, error_code, updated_at from ordering.idempotency_keys
                    where session_diner_id = ? and idempotency_key = ? for update""",
                    rs -> {
                        rs.next();
                        if (!rs.getString("request_hash").equals(requestHash)) {
                            return new Claim.Mismatch();
                        }
                        UUID existing = rs.getObject("order_id", UUID.class);
                        return switch (rs.getString("status")) {
                            case "COMPLETED" -> new Claim.Completed(existing);
                            case "REJECTED" -> new Claim.Rejected(rs.getString("error_code"));
                            case "ABANDONED" -> new Claim.Rejected("ORDER_NOT_PLACED");
                            default -> {
                                Instant lastSeen = rs.getTimestamp("updated_at").toInstant();
                                if (lastSeen.plus(properties.pendingTakeoverAfter()).isAfter(clock.instant())) {
                                    yield new Claim.InProgress();
                                }
                                jdbc.update("""
                                        update ordering.idempotency_keys set updated_at = ?
                                        where session_diner_id = ? and idempotency_key = ?""", now, sessionDinerId, key);
                                yield new Claim.TakenOver(existing);
                            }
                        };
                    }, sessionDinerId, key);
        });
    }

    /** Marks the claim done, inside the order's transaction. False if it is no longer pending. */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean complete(UUID sessionDinerId, String key, UUID orderId) {
        return jdbc.update("""
                update ordering.idempotency_keys set status = 'COMPLETED', updated_at = ?
                where session_diner_id = ? and idempotency_key = ? and order_id = ? and status = 'PENDING'""",
                Timestamp.from(clock.instant()), sessionDinerId, key, orderId) == 1;
    }

    /** Records why the order was not placed, so retries get the same answer. */
    void reject(UUID sessionDinerId, String key, String errorCode) {
        ownTransaction.executeWithoutResult(status -> jdbc.update("""
                update ordering.idempotency_keys set status = 'REJECTED', error_code = ?, updated_at = ?
                where session_diner_id = ? and idempotency_key = ? and status = 'PENDING'""",
                errorCode, Timestamp.from(clock.instant()), sessionDinerId, key));
    }

    /**
     * Lets the next request with this key take a PENDING claim over immediately (same order ID), instead of
     * waiting for {@code pendingTakeoverAfter}: used when the placement could not finish because another
     * service was unavailable.
     */
    void releaseForRetry(UUID sessionDinerId, String key) {
        Instant takeoverNow = clock.instant().minus(properties.pendingTakeoverAfter());
        ownTransaction.executeWithoutResult(status -> jdbc.update("""
                update ordering.idempotency_keys set updated_at = ?
                where session_diner_id = ? and idempotency_key = ? and status = 'PENDING'""",
                Timestamp.from(takeoverNow), sessionDinerId, key));
    }

    /** The outcome after losing a race to finish the same claim. */
    Claim outcome(UUID sessionDinerId, String key) {
        return jdbc.query("""
                select order_id, status, error_code from ordering.idempotency_keys
                where session_diner_id = ? and idempotency_key = ?""",
                rs -> {
                    rs.next();
                    return switch (rs.getString("status")) {
                        case "COMPLETED" -> new Claim.Completed(rs.getObject("order_id", UUID.class));
                        case "REJECTED" -> new Claim.Rejected(rs.getString("error_code"));
                        case "ABANDONED" -> new Claim.Rejected("ORDER_NOT_PLACED");
                        default -> new Claim.InProgress();
                    };
                }, sessionDinerId, key);
    }

    /** Locks a batch of placements that have been pending too long; the caller releases and abandons them. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<Pending> lockAbandoned(int limit) {
        return jdbc.query("""
                select restaurant_id, session_diner_id, idempotency_key, order_id from ordering.idempotency_keys
                where status = 'PENDING' and updated_at < ?
                order by updated_at limit ? for update skip locked""",
                (rs, n) -> new Pending(RestaurantId.of(rs.getObject("restaurant_id", UUID.class)),
                        rs.getObject("session_diner_id", UUID.class), rs.getString("idempotency_key"),
                        rs.getObject("order_id", UUID.class)),
                Timestamp.from(clock.instant().minus(properties.abandonAfter())), limit);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void markAbandoned(Pending pending) {
        jdbc.update("""
                update ordering.idempotency_keys set status = 'ABANDONED', updated_at = ?
                where session_diner_id = ? and idempotency_key = ? and status = 'PENDING'""",
                Timestamp.from(clock.instant()), pending.sessionDinerId(), pending.key());
    }

    /** Finished keys are kept for a while (so late retries are answered), then forgotten. */
    int deleteFinishedBefore(Instant cutoff) {
        return jdbc.update("""
                delete from ordering.idempotency_keys where status <> 'PENDING' and created_at < ?""",
                Timestamp.from(cutoff));
    }
}
