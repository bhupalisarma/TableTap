package com.tabletap.common.persistence.outbox;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbox relay settings ({@code tabletap.outbox.*}).
 *
 * @param pollInterval how often the relay looks for unpublished events (it is also woken after each commit)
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
        @DefaultValue("1h") Duration retention) {
}
