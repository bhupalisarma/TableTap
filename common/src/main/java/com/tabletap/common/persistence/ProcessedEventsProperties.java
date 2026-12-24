package com.tabletap.common.persistence;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Clean-up of the {@code processed_events} records consumers keep to ignore duplicates (DR-049).
 *
 * @param retention how long a record is kept. A duplicate arriving later than this would be handled again,
 *                  so it must be far longer than any automatic redelivery: those last seconds to minutes
 *                  (DR-049 lists them). At least one day; default 7 days
 * @param batchSize rows deleted per statement
 * @param interval  how often the clean-up runs
 */
@ConfigurationProperties("tabletap.processed-events")
public record ProcessedEventsProperties(
        @DefaultValue("7d") Duration retention,
        @DefaultValue("1000") int batchSize,
        @DefaultValue("1h") Duration interval) {

    public static final Duration MIN_RETENTION = Duration.ofDays(1);

    public ProcessedEventsProperties {
        if (retention.compareTo(MIN_RETENTION) < 0) {
            throw new IllegalArgumentException("tabletap.processed-events.retention must be at least " + MIN_RETENTION
                    + ": it has to outlast every redelivery of an event (DR-049)");
        }
        if (batchSize < 1 || batchSize > 10_000) {
            throw new IllegalArgumentException("tabletap.processed-events.batch-size must be between 1 and 10000");
        }
        if (interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException("tabletap.processed-events.interval must be positive");
        }
    }
}
