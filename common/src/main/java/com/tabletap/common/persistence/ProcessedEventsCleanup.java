package com.tabletap.common.persistence;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;

/**
 * Deletes {@code processed_events} records older than the retention window, in every module schema of this
 * app, on one background thread (DR-049), and only after new records were written (DR-055). A failure is
 * logged and the next run tries again.
 */
public class ProcessedEventsCleanup implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ProcessedEventsCleanup.class);

    private final ProcessedEvents processedEvents;
    private final ObjectProvider<ModuleSchema> schemas;
    private final ProcessedEventsProperties properties;
    private volatile ScheduledExecutorService executor;
    /** {@link ProcessedEvents#recordedSinceStart()} at the last run; -1 so the first run after a start happens. */
    private volatile long recordedAtLastRun = -1;

    public ProcessedEventsCleanup(ProcessedEvents processedEvents, ObjectProvider<ModuleSchema> schemas,
            ProcessedEventsProperties properties) {
        this.processedEvents = processedEvents;
        this.schemas = schemas;
        this.properties = properties;
    }

    /**
     * The scheduled check (DR-055): cleans up only if this process wrote a record since the last run, or has
     * just started. With no new records nothing new can expire, so an idle app does not touch the database.
     * Records that come of age while the app is idle are deleted at the next run after new activity; keeping
     * them longer only makes duplicate detection more conservative.
     *
     * @return true if it ran
     */
    public boolean runIfNeeded() {
        long recorded = processedEvents.recordedSinceStart();
        if (recorded == recordedAtLastRun) {
            return false;
        }
        try {
            runOnce();
        } catch (RuntimeException e) {
            recordedAtLastRun = -1;   // failed: the next check tries again
            throw e;
        }
        recordedAtLastRun = recorded;
        return true;
    }

    /** Runs the clean-up once, synchronously. Used by the scheduler and by tests. */
    public int runOnce() {
        int total = 0;
        List<ModuleSchema> all = schemas.orderedStream().toList();
        for (ModuleSchema schema : all) {
            int deleted = processedEvents.deleteOlderThan(schema, properties.retention(), properties.batchSize());
            if (deleted > 0) {
                log.info("Deleted {} processed-event record(s) older than {} from {}", deleted,
                        properties.retention(), schema.name());
            }
            total += deleted;
        }
        return total;
    }

    private void runSafely() {
        try {
            runIfNeeded();
        } catch (RuntimeException e) {
            log.warn("Processed-events clean-up failed; tried again in {}: {}", properties.interval(), e.toString());
        }
    }

    @Override
    public synchronized void start() {
        if (executor == null) {
            executor = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().name("processed-events-cleanup").daemon(true).factory());
            long every = properties.interval().toMillis();
            executor.scheduleWithFixedDelay(this::runSafely, Math.min(every, 60_000), every, TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    @Override
    public boolean isRunning() {
        return executor != null;
    }
}
