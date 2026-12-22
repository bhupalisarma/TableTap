package com.tabletap.platform.inmemory;

import java.time.Duration;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Settings for the combined-mode implementations ({@code tabletap.inmemory.*}).
 *
 * @param events event bus retry settings
 * @param caches cache name to its settings; only configured caches can be used
 */
@Validated
@ConfigurationProperties("tabletap.inmemory")
public record InMemoryProperties(@NotNull @Valid Events events, @NotNull Map<String, @Valid CacheSpec> caches) {

    public InMemoryProperties {
        caches = caches == null ? Map.of() : Map.copyOf(caches);
        events = events == null ? new Events(4, Duration.ofMillis(200), 2.0, 4) : events;
    }

    /**
     * @param maxAttempts       deliveries per handler before the event is dead-lettered (first attempt included)
     * @param initialBackoff    wait before the first retry
     * @param backoffMultiplier growth of the wait between retries
     * @param workerThreads     threads delivering events
     */
    public record Events(
            @DefaultValue("4") @Min(1) int maxAttempts,
            @DefaultValue("200ms") @NotNull Duration initialBackoff,
            @DefaultValue("2.0") double backoffMultiplier,
            @DefaultValue("4") @Min(1) int workerThreads) {
    }

    /**
     * @param ttl         time an entry lives after being written
     * @param maximumSize upper bound on entries, across all restaurants
     */
    public record CacheSpec(@NotNull Duration ttl, @DefaultValue("10000") @Min(1) long maximumSize) {
    }
}
