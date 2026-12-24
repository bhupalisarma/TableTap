package com.tabletap.common.persistence.outbox;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventTracing;
import com.tabletap.common.persistence.ModuleSchema;

import tools.jackson.databind.json.JsonMapper;

/**
 * One module's outbox: the {@code outbox_events} table in that module's schema. Events are appended in
 * the same transaction as the business change, so they are published if and only if the change
 * commits. The {@link OutboxRelay} publishes them afterwards.
 */
public class ModuleOutbox {

    /** An unpublished event, as read by the relay. */
    record Pending(long id, String type, int version, String envelopeJson) {
    }

    private final String schema;
    private final JdbcTemplate jdbc;
    private final JsonMapper jsonMapper;
    private final Runnable afterCommit;
    private final EventTracing tracing;

    ModuleOutbox(String schema, JdbcTemplate jdbc, JsonMapper jsonMapper, Runnable afterCommit, EventTracing tracing) {
        this.schema = new ModuleSchema(schema).name(); // validated: it is interpolated into SQL
        this.jdbc = jdbc;
        this.jsonMapper = jsonMapper;
        this.afterCommit = afterCommit;
        this.tracing = tracing;
    }

    public String schema() {
        return schema;
    }

    /**
     * Records an event for publication. Must run inside the transaction that makes the business change:
     * calling it without one is a bug and fails. The current trace context, if any, is stored with the event
     * so its handlers continue the same trace (DR-050).
     */
    public void append(EventEnvelope<? extends DomainEvent> event) {
        Objects.requireNonNull(event, "event");
        if (event.traceparent() == null) {
            String traceparent = tracing.currentTraceparent();
            if (traceparent != null) {
                event = event.withTraceparent(traceparent);
            }
        }
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Outbox append must run inside the business transaction");
        }
        jdbc.update("insert into " + schema + ".outbox_events "
                        + "(event_id, event_type, event_version, restaurant_id, envelope, occurred_at) "
                        + "values (?, ?, ?, ?, ?::jsonb, ?)",
                event.eventId(), event.type(), event.version(), event.restaurantId(),
                jsonMapper.writeValueAsString(event), Timestamp.from(event.occurredAt()));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                ModuleOutbox.this.afterCommit.run();
            }
        });
    }

    /** Locks the next unpublished events; rows locked by another relay instance are skipped. */
    List<Pending> lockNext(int batchSize, int maxAttempts) {
        return jdbc.query("select id, event_type, event_version, envelope::text from " + schema + ".outbox_events "
                        + "where published_at is null and attempts < ? order by id limit ? for update skip locked",
                (rs, n) -> new Pending(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4)),
                maxAttempts, batchSize);
    }

    void markPublished(long id, Instant at) {
        jdbc.update("update " + schema + ".outbox_events set published_at = ? where id = ?", Timestamp.from(at), id);
    }

    /** @return attempts made so far, including this one */
    int markFailed(long id, String error) {
        return jdbc.queryForObject("update " + schema + ".outbox_events set attempts = attempts + 1, last_error = ? "
                + "where id = ? returning attempts", Integer.class, truncate(error), id);
    }

    int deletePublishedBefore(Instant cutoff) {
        return jdbc.update("delete from " + schema + ".outbox_events where published_at < ?", Timestamp.from(cutoff));
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 1000 ? s : s.substring(0, 1000);
    }
}
