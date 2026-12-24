package com.tabletap.common.persistence;

import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Makes event consumers idempotent. Each consuming module has a {@code processed_events} table in its
 * schema; an event is handled only if its ID is not recorded yet for that consumer, and the record is
 * written in the same transaction as the handling. A duplicate delivery, even a concurrent one, is
 * therefore skipped.
 *
 * <p>Side effects outside the database (sending an email) cannot join the transaction: if the email
 * is sent and the commit then fails, a redelivery sends it again. That is the at-least-once trade-off.
 */
@Component
public class ProcessedEvents {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    /** Records this process has written (or tried to): the clean-up skips its run when this has not moved. */
    private final java.util.concurrent.atomic.AtomicLong recorded = new java.util.concurrent.atomic.AtomicLong();

    public ProcessedEvents(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** @return {@code true} if the action ran, {@code false} if the event had already been processed */
    /** How many records this process has written since it started (DR-055). */
    public long recordedSinceStart() {
        return recorded.get();
    }

    public boolean runOnce(ModuleSchema schema, String consumer, UUID eventId, Runnable action) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            int inserted = jdbc.update("insert into " + schema.name() + ".processed_events (consumer, event_id) "
                    + "values (?, ?) on conflict do nothing", consumer, eventId);
            if (inserted == 0) {
                return false;
            }
            recorded.incrementAndGet();
            action.run();
            return true;
        }));
    }

    /**
     * Deletes this schema's records older than {@code retention} (by the database's clock, which also stamps
     * them), in batches of at most {@code batchSize} rows, each its own short statement: the table is never
     * locked for long, and inserts carry on in between (DR-049).
     *
     * @return rows deleted
     */
    public int deleteOlderThan(ModuleSchema schema, Duration retention, int batchSize) {
        String sql = "delete from " + schema.name() + ".processed_events where (consumer, event_id) in ("
                + "select consumer, event_id from " + schema.name() + ".processed_events "
                + "where processed_at < now() - make_interval(secs => ?) order by processed_at limit ?)";
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.update(sql, (double) retention.toSeconds(), batchSize);
            total += deleted;
        } while (deleted == batchSize);
        return total;
    }

    public boolean isProcessed(ModuleSchema schema, String consumer, UUID eventId) {
        Supplier<Integer> count = () -> jdbc.queryForObject("select count(*) from " + schema.name()
                + ".processed_events where consumer = ? and event_id = ?", Integer.class, consumer, eventId);
        return count.get() > 0;
    }
}
