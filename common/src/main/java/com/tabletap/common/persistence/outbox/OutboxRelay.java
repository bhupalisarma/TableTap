package com.tabletap.common.persistence.outbox;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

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
    /** Published events are deleted at most this often, and only during a run that happens anyway. */
    private static final Duration CLEANUP_EVERY = Duration.ofMinutes(10);
    private static final Duration FIRST_RETRY = Duration.ofSeconds(1);

    private final ObjectProvider<ModuleOutbox> outboxes;
    private final EventPublisher publisher;
    private final TransactionTemplate transactions;
    private final JsonMapper jsonMapper;
    private final OutboxProperties properties;
    private final Clock clock;
    private final EventTracing tracing;
    private final AtomicBoolean wakeUpQueued = new AtomicBoolean();
    private volatile ScheduledExecutorService executor;
    private volatile boolean busUnavailable;
    /** Events this process committed to an outbox; compared with {@link #appendsSeen} (DR-055). */
    private final AtomicLong appendsCommitted = new AtomicLong();
    private volatile long appendsSeen;
    /** True until a run finds every outbox empty: at startup, and after a failed or partial run. */
    private volatile boolean workLeft = true;
    private Instant lastCleanup = Instant.MIN;
    private final AtomicBoolean retryScheduled = new AtomicBoolean();
    private Duration nextRetry = FIRST_RETRY;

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
        return new ModuleOutbox(schema, jdbc, jsonMapper, this::appendCommitted, tracing);
    }

    private void appendCommitted() {
        appendsCommitted.incrementAndGet();
        wakeUp();
    }

    /** Asks for a run soon; several requests before the run starts collapse into one. */
    public void wakeUp() {
        ScheduledExecutorService current = executor;
        if (current != null && wakeUpQueued.compareAndSet(false, true)) {
            current.execute(this::runSafely);
        }
    }

    /**
     * The fallback check (DR-055). With {@code pollWhenIdle} off it touches the database only when there may be
     * something to publish: an event appended by this process since the last run, events a run left behind, or
     * a fresh start (events committed before a crash).
     *
     * @return true if it ran
     */
    public boolean pollIfNeeded() {
        if (properties.pollWhenIdle() || workLeft || appendsCommitted.get() != appendsSeen) {
            runSafely();
            return true;
        }
        return false;
    }

    /** True if the last run left events unpublished (or none has finished yet). */
    public boolean hasWorkLeft() {
        return workLeft;
    }

    /** Publishes everything currently pending, synchronously. Used by the scheduler and by tests. */
    public synchronized void relayAll() {
        appendsSeen = appendsCommitted.get();
        workLeft = true;   // until this run gets through every outbox
        boolean complete = true;
        for (ModuleOutbox outbox : outboxes.orderedStream().toList()) {
            int published;
            while ((published = relayBatch(outbox)) == properties.batchSize()) {
                // a full batch: there may be more
            }
            if (published < 0) {
                complete = false;   // a failure or an unavailable bus: try again later
            }
        }
        Instant now = clock.instant();
        if (!now.isBefore(lastCleanup.plus(CLEANUP_EVERY))) {
            lastCleanup = now;
            Instant cutoff = now.minus(properties.retention());
            outboxes.orderedStream().forEach(o -> o.deletePublishedBefore(cutoff));
        }
        workLeft = !complete;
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
            workLeft = true;
            log.warn("Outbox relay run failed: {}", e.toString());
        }
        if (workLeft) {
            scheduleRetry();
        } else {
            nextRetry = FIRST_RETRY;
        }
    }

    /**
     * Without idle polling, events a run left behind are retried with backoff (1 s, 2 s, 4 s, ... up to the poll
     * interval), so a failure never waits longer than the fallback window (DR-055). With idle polling the
     * regular poll retries them.
     */
    private void scheduleRetry() {
        ScheduledExecutorService current = executor;
        if (properties.pollWhenIdle() || current == null || !retryScheduled.compareAndSet(false, true)) {
            return;
        }
        Duration delay = nextRetry;
        Duration doubled = nextRetry.multipliedBy(2);
        nextRetry = doubled.compareTo(properties.pollInterval()) > 0 ? properties.pollInterval() : doubled;
        try {
            current.schedule(() -> {
                retryScheduled.set(false);
                runSafely();
            }, delay.toMillis(), TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException stopping) {
            retryScheduled.set(false);
        }
    }

    @Override
    public void start() {
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("outbox-relay").daemon(true).factory());
        long period = properties.pollInterval().toMillis();
        executor.execute(this::runSafely);   // events committed before a restart
        executor.scheduleWithFixedDelay(this::pollIfNeeded, period, period, TimeUnit.MILLISECONDS);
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
