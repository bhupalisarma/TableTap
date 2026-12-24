package com.tabletap.common.persistence.outbox;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbox relay settings ({@code tabletap.outbox.*}).
 *
 * @param pollInterval  the fallback check: how often the relay looks for unpublished events. Events are
 *                      relayed right after their transaction commits; this catches the rest
 * @param pollWhenIdle  true: every fallback check queries the database. False (combined mode, DR-055): a
 *                      check touches the database only if this process appended an event since the last run,
 *                      the last run left events unpublished, or the app has just started; events left
 *                      unpublished are retried with backoff from one second up to {@code pollInterval}
 * @param batchSize    events published per transaction
 * @param maxAttempts  failed publishes before an event is parked and an error is logged
 * @param retention    how long published events are kept before being deleted. Kept short: some
 *                     events carry one-time codes
 */
@ConfigurationProperties("tabletap.outbox")
public record OutboxProperties(
        @DefaultValue("1s") Duration pollInterval,
        @DefaultValue("100") int batchSize,
        @DefaultValue("10") int maxAttempts,
        @DefaultValue("1h") Duration retention,
        @DefaultValue("true") boolean pollWhenIdle) {

    @ConstructorBinding
    public OutboxProperties {
    }

    public OutboxProperties(Duration pollInterval, int batchSize, int maxAttempts, Duration retention) {
        this(pollInterval, batchSize, maxAttempts, retention, true);
    }
}
