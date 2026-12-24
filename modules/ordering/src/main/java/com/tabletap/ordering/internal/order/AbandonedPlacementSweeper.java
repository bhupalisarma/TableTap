package com.tabletap.ordering.internal.order;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.catalog.api.StockReservations;
import com.tabletap.ordering.internal.config.OrderingProperties;

/**
 * Cleans up order placements that never finished (the request died after reserving stock and nobody
 * retried): releases their stock and marks the key ABANDONED, so later retries are told to start again.
 * Also forgets finished keys after their retention. Safe to run on several instances (SKIP LOCKED).
 */
@Component
public class AbandonedPlacementSweeper {

    private static final Logger log = LoggerFactory.getLogger(AbandonedPlacementSweeper.class);
    private static final int BATCH = 50;

    private final IdempotencyKeys keys;
    private final StockReservations stock;
    private final TransactionTemplate transactions;
    private final OrderingProperties properties;
    private final Clock clock;
    private final PlacementActivity activity;
    private final Duration sweepInterval;

    AbandonedPlacementSweeper(IdempotencyKeys keys, StockReservations stock, PlatformTransactionManager transactionManager,
            OrderingProperties properties, Clock clock, PlacementActivity activity,
            @Value("${tabletap.ordering.sweep-interval-ms:60000}") long sweepIntervalMs) {
        this.activity = activity;
        this.sweepInterval = Duration.ofMillis(sweepIntervalMs);
        this.keys = keys;
        this.stock = stock;
        this.transactions = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${tabletap.ordering.sweep-interval-ms:60000}",
            initialDelayString = "${tabletap.ordering.sweep-interval-ms:60000}")
    void scheduled() {
        try {
            sweepIfNeeded();
        } catch (RuntimeException e) {
            log.warn("Sweeping abandoned order placements failed; will retry", e);
        }
    }

    /**
     * The scheduled check (DR-055). Without {@code sweep-when-idle}, it touches the database only while an
     * unfinished placement could exist and come of age: up to {@code abandon-after} plus two sweep intervals
     * after this process last started, finished or released a placement, or started up. Finished keys past
     * their retention are forgotten during those sweeps; when idle they are kept longer, which changes nothing
     * for a client.
     *
     * @return true if it swept
     */
    public boolean sweepIfNeeded() {
        if (!properties.sweepWhenIdle()) {
            Instant watchUntil = activity.last().plus(properties.abandonAfter()).plus(sweepInterval.multipliedBy(2));
            if (clock.instant().isAfter(watchUntil)) {
                return false;
            }
        }
        sweepOnce();
        return true;
    }

    /** @return how many placements were abandoned */
    public int sweepOnce() {
        Integer abandoned = transactions.execute(status -> {
            List<IdempotencyKeys.Pending> pending = keys.lockAbandoned(BATCH);
            for (IdempotencyKeys.Pending p : pending) {
                stock.release(p.restaurantId(), p.orderId()); // idempotent; false if nothing was reserved
                keys.markAbandoned(p);
                log.warn("Abandoned unfinished order placement {} in restaurant {}", p.orderId(), p.restaurantId());
            }
            return pending.size();
        });
        int forgotten = keys.deleteFinishedBefore(clock.instant().minus(properties.keyRetention()));
        if (forgotten > 0) {
            log.info("Forgot {} finished idempotency keys", forgotten);
        }
        return abandoned == null ? 0 : abandoned;
    }
}
