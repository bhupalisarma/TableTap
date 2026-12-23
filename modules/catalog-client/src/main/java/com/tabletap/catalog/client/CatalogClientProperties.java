package com.tabletap.catalog.client;

import java.time.Duration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * How this service reaches the catalog service. Every value here is a chosen default, not a measurement;
 * tune them with load tests (Phase 8).
 *
 * @param baseUrl            e.g. {@code http://localhost:8082}; setting it is what turns the client on
 * @param connectTimeout     to establish the connection
 * @param readTimeout        longest wait for data from the catalog once connected (socket read timeout)
 * @param maxAttempts        per call, including the first (every catalog operation is safe to repeat)
 * @param retryWait          before the first retry; doubles for each further one
 * @param failureRateThreshold percentage of failed calls in the window that opens the circuit
 * @param slidingWindowSize  calls the failure rate is measured over
 * @param minimumCalls       before the failure rate is considered at all
 * @param openFor            how long an open circuit refuses calls before letting a few through
 */
@Validated
@ConfigurationProperties("tabletap.clients.catalog")
public record CatalogClientProperties(
        @NotBlank String baseUrl,
        @DefaultValue("1s") @NotNull Duration connectTimeout,
        @DefaultValue("2s") @NotNull Duration readTimeout,
        @DefaultValue("3") @Min(1) @Max(5) int maxAttempts,
        @DefaultValue("100ms") @NotNull Duration retryWait,
        @DefaultValue("50") @Min(1) @Max(100) int failureRateThreshold,
        @DefaultValue("20") @Min(1) int slidingWindowSize,
        @DefaultValue("10") @Min(1) int minimumCalls,
        @DefaultValue("10s") @NotNull Duration openFor) {
}
