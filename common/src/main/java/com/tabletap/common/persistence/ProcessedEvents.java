package com.tabletap.common.persistence;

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

    public ProcessedEvents(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** @return {@code true} if the action ran, {@code false} if the event had already been processed */
    public boolean runOnce(ModuleSchema schema, String consumer, UUID eventId, Runnable action) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            int inserted = jdbc.update("insert into " + schema.name() + ".processed_events (consumer, event_id) "
                    + "values (?, ?) on conflict do nothing", consumer, eventId);
            if (inserted == 0) {
                return false;
            }
            action.run();
            return true;
        }));
    }

    public boolean isProcessed(ModuleSchema schema, String consumer, UUID eventId) {
        Supplier<Integer> count = () -> jdbc.queryForObject("select count(*) from " + schema.name()
                + ".processed_events where consumer = ? and event_id = ?", Integer.class, consumer, eventId);
        return count.get() > 0;
    }
}
