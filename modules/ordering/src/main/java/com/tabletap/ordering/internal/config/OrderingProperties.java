package com.tabletap.ordering.internal.config;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import com.tabletap.common.ratelimit.RateLimitPolicy;

/**
 * Ordering settings ({@code tabletap.ordering.*}).
 *
 * @param pendingTakeoverAfter a retry may finish a placement whose first attempt has been silent this long
 * @param abandonAfter         an unfinished placement is abandoned (its stock released) after this long
 * @param keyRetention         idempotency keys are forgotten after this long
 * @param waiterCalls          new "call waiter" requests allowed per table within {@code waiterCallPeriod}
 * @param waiterCallPeriod     the window of that limit
 * @param sweepWhenIdle        true: the abandoned-placement sweep queries the database on every run. False
 *                             (combined mode, DR-055): only within {@code abandon-after} plus two sweep intervals
 *                             of this process's last placement activity or start
 */
@Validated
@ConfigurationProperties("tabletap.ordering")
public record OrderingProperties(
        @DefaultValue("30s") @NotNull Duration pendingTakeoverAfter,
        @DefaultValue("5m") @NotNull Duration abandonAfter,
        @DefaultValue("24h") @NotNull Duration keyRetention,
        @DefaultValue("3") @Min(1) int waiterCalls,
        @DefaultValue("10m") @NotNull Duration waiterCallPeriod,
        @DefaultValue("true") boolean sweepWhenIdle) {

    /** Calls per table: a stuck button or a bored child cannot flood the waiters' screens. */
    public RateLimitPolicy waiterCallPolicy() {
        return new RateLimitPolicy("waiter-calls-per-table", waiterCalls, waiterCallPeriod);
    }

    public OrderingProperties {
        if (abandonAfter != null && pendingTakeoverAfter != null && abandonAfter.compareTo(pendingTakeoverAfter) <= 0) {
            throw new IllegalArgumentException("tabletap.ordering.abandon-after must be longer than pending-takeover-after");
        }
    }
}
