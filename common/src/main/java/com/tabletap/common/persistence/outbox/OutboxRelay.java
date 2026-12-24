package com.tabletap.common.persistence.outbox;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventBusUnavailableException;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.events.EventTracing;
import com.tabletap.common.events.KnownEvents;

import tools.jackson.databind.JavaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes every module's outbox. Runs on one background thread: woken right after a transaction that
 * appended events commits, and on a fixed poll as a safety net (e.g. after a crash or a failed publish).
 *
 * <p>Events are published in insertion order per module. A failed publish stops that module's batch
 * (preserving order) and is retried on the next run; after {@code maxAttempts} the event is parked and
 * an error is logged. Delivery is at least once: an event published just before a crash may be
 * published again, which idempotent consumers absorb.
 */
public class OutboxRelay implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final long CLEANUP_EVERY_N_RUNS = 600;

    private final ObjectProvider<ModuleOutbox> outboxes;
    private final EventPublisher publisher;
    private final TransactionTemplate transactions;
    private final JsonMapper jsonMapper;
    private final OutboxProperties properties;
    private final Clock clock;
    private final EventTracing tracing;
    private final AtomicBoolean wakeUpQueued = new AtomicBoolean();
    private volatile ScheduledExecutorService executor;
    private long runs;
    private volatile boolean busUnavailable;

    public OutboxRelay(ObjectProvider<ModuleOutbox> outboxes, EventPublisher publisher, TransactionTemplate transactions,
            JsonMapper jsonMapper, OutboxProperties properties, Clock clock) {
        this(outboxes, publisher, transactions, jsonMapper, properties, clock, EventTracing.NONE);
    }

    public OutboxRelay(ObjectProvider<ModuleOutbox> outboxes, EventPublisher publisher, TransactionTemplate transactions,
            JsonMapper jsonMapper, OutboxProperties properties, Clock clock, EventTracing tracing) {
        this.tracing = tracing;
        this.outboxes = outboxes;
        this.publisher = publisher;
        this.transactions = transactions;
        this.jsonMapper = jsonMapper;
        this.properties = properties;
        this.clock = clock;
    }

    /** Creates the outbox for a module schema. */
    public ModuleOutbox outboxFor(String schema, JdbcTemplate jdbc) {
        return new ModuleOutbox(schema, jdbc, jsonMapper, this::wakeUp, tracing);
    }

    /** Asks for a run soon; several requests before the run starts collapse into one. */
    public void wakeUp() {
        ScheduledExecutorService current = executor;
        if (current != null && wakeUpQueued.compareAndSet(false, true)) {
            current.execute(this::runSafely);
        }
    }

    /** Publishes everything currently pending, synchronously. Used by the scheduler and by tests. */
    public synchronized void relayAll() {
        for (ModuleOutbox outbox : outboxes.orderedStream().toList()) {
            while (relayBatch(outbox) == properties.batchSize()) {
                // a full batch: there may be more
            }
        }
        if (++runs % CLEANUP_EVERY_N_RUNS == 1) {
            Instant cutoff = clock.instant().minus(properties.retention());
            outboxes.orderedStream().forEach(o -> o.deletePublishedBefore(cutoff));
        }
    }

    private int relayBatch(ModuleOutbox outbox) {
        Integer published = transactions.execute(status -> {
            List<ModuleOutbox.Pending> pending = outbox.lockNext(properties.batchSize(), properties.maxAttempts());
            int done = 0;
            for (ModuleOutbox.Pending event : pending) {
                try {
                    publisher.publish(deserialize(event));
                    outbox.markPublished(event.id(), clock.instant());
                    done++;
                    if (busUnavailable) {
                        busUnavailable = false;
                        log.info("Event bus available again; relaying waiting events");
                    }
                } catch (EventBusUnavailableException e) {
                    // The bus is down, not this event: wait for it without spending the event's attempts.
                    if (!busUnavailable) {
                        busUnavailable = true;
                        log.warn("Event bus unavailable; events wait in the outbox until it is back: {}", e.toString());
                    }
                    return -1;
                } catch (RuntimeException e) {
                    int attempts = outbox.markFailed(event.id(), e.toString());
                    if (attempts >= properties.maxAttempts()) {
                        log.error("Outbox {} event {} ({}) parked after {} failed publish attempts",
                                outbox.schema(), event.id(), event.type(), attempts, e);
                    } else {
                        log.warn("Outbox {} event {} ({}) failed to publish (attempt {}): {}",
                                outbox.schema(), event.id(), event.type(), attempts, e.toString());
                    }
                    return -1; // stop this module's batch to keep order
                }
            }
            return done;
        });
        return published == null ? 0 : published;
    }

    private EventEnvelope<? extends DomainEvent> deserialize(ModuleOutbox.Pending event) {
        Class<? extends DomainEvent> payloadType = KnownEvents.find(event.type(), event.version())
                .orElseThrow(() -> new IllegalStateException("Unknown event " + event.type() + " v" + event.version()));
        JavaType type = jsonMapper.getTypeFactory().constructParametricType(EventEnvelope.class, payloadType);
        return jsonMapper.readValue(event.envelopeJson(), type);
    }

    private void runSafely() {
        wakeUpQueued.set(false);
        try {
            relayAll();
        } catch (RuntimeException e) {
            log.warn("Outbox relay run failed: {}", e.toString());
        }
    }

    @Override
    public void start() {
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("outbox-relay").daemon(true).factory());
        long period = properties.pollInterval().toMillis();
        executor.scheduleWithFixedDelay(this::runSafely, period, period, TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        ScheduledExecutorService current = executor;
        executor = null;
        if (current != null) {
            current.shutdown();
            try {
                if (!current.awaitTermination(10, TimeUnit.SECONDS)) {
                    current.shutdownNow();
                }
            } catch (InterruptedException e) {
                current.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return executor != null;
    }
}
