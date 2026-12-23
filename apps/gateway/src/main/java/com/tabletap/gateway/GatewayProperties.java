package com.tabletap.gateway;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * @param jwksUrl    identity service's public keys
 * @param jwtIssuer  expected {@code iss} of access tokens
 * @param keyPrefix  prefix of the gateway's Redis keys
 * @param rateLimit  per client IP, across every route (a coarse guard; endpoints keep their own limits)
 */
@Validated
@ConfigurationProperties("tabletap.gateway")
public record GatewayProperties(@NotBlank String jwksUrl, @NotBlank String jwtIssuer,
        @DefaultValue("tabletap:") @NotBlank String keyPrefix, @NotNull @Valid RateLimit rateLimit) {

    public GatewayProperties {
        rateLimit = rateLimit == null
                ? new RateLimit(300, Duration.ofMinutes(1), Duration.ofSeconds(1), Duration.ofSeconds(5)) : rateLimit;
    }

    /**
     * Chosen defaults, not measurements; to be tuned with the Phase 8 load tests.
     *
     * @param capacity requests per period per client IP
     * @param period   refill period
     * @param timeout  longest wait for Redis before using this instance's in-memory limit
     * @param redisRetryAfter after Redis fails, how long to use only the in-memory limit before trying it again
     */
    public record RateLimit(@DefaultValue("300") @Min(1) int capacity, @DefaultValue("1m") @NotNull Duration period,
            @DefaultValue("1s") @NotNull Duration timeout, @DefaultValue("5s") @NotNull Duration redisRetryAfter) {
    }
}
