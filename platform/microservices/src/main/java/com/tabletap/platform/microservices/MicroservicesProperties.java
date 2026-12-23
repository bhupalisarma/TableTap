package com.tabletap.platform.microservices;

import java.time.Duration;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Microservices-mode settings. Every number here is a chosen default, not a measurement.
 *
 * @param events   RabbitMQ event bus
 * @param redis    Redis cache, rate limits and realtime fan-out
 * @param caches   the caches that exist, by name (an unknown name fails loudly)
 */
@Validated
@ConfigurationProperties("tabletap.microservices")
public record MicroservicesProperties(@NotNull @Valid Events events, @NotNull @Valid Redis redis,
        @NotNull Map<String, @Valid CacheSpec> caches) {

    public MicroservicesProperties {
        events = events == null ? new Events("tabletap.events", 4, Duration.ofMillis(500), 2.0, Duration.ofSeconds(10), 2,
                Duration.ofSeconds(5)) : events;
        redis = redis == null ? new Redis("tabletap:", Duration.ofSeconds(1), Duration.ofSeconds(5)) : redis;
        caches = caches == null ? Map.of() : Map.copyOf(caches);
    }

    /**
     * @param exchange        topic exchange every event is published to (routing key {@code <type>.v<version>})
     * @param maxAttempts     deliveries of one message to a consumer before it is dead-lettered
     * @param initialBackoff  before the second attempt
     * @param backoffMultiplier for each further attempt
     * @param maxBackoff      longest wait between attempts
     * @param concurrency     consumers per queue in each instance
     * @param confirmTimeout  longest wait for the broker to confirm a published event
     */
    public record Events(
            @DefaultValue("tabletap.events") @NotBlank String exchange,
            @DefaultValue("4") @Min(1) @Max(20) int maxAttempts,
            @DefaultValue("500ms") @NotNull Duration initialBackoff,
            @DefaultValue("2.0") @DecimalMin("1.0") double backoffMultiplier,
            @DefaultValue("10s") @NotNull Duration maxBackoff,
            @DefaultValue("2") @Min(1) @Max(32) int concurrency,
            @DefaultValue("5s") @NotNull Duration confirmTimeout) {
    }

    /**
     * @param keyPrefix       prefix of every key and channel, so one Redis can be shared safely
     * @param rateLimitTimeout longest wait for Redis on a rate-limit check before using the in-memory limits
     * @param rateLimitRedisRetryAfter after Redis fails a rate-limit check, how long to use only the in-memory
     *                                 limits before trying Redis again
     */
    public record Redis(@DefaultValue("tabletap:") @NotBlank String keyPrefix,
            @DefaultValue("1s") @NotNull Duration rateLimitTimeout,
            @DefaultValue("5s") @NotNull Duration rateLimitRedisRetryAfter) {
    }

    /** @param ttl how long an entry lives */
    public record CacheSpec(@NotNull Duration ttl) {
    }
}
