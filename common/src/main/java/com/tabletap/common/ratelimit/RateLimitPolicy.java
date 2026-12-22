package com.tabletap.common.ratelimit;

import java.time.Duration;
import java.util.Objects;

/**
 * At most {@code capacity} requests per {@code period} for one key, refilled smoothly.
 *
 * @param name identifies the policy; keys of different policies never share a bucket
 */
public record RateLimitPolicy(String name, int capacity, Duration period) {

    /** Buckets idle longer than this may be forgotten, so no policy may use a longer period. */
    public static final Duration MAX_PERIOD = Duration.ofHours(6);

    public RateLimitPolicy {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(period, "period");
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        if (period.isNegative() || period.isZero() || period.compareTo(MAX_PERIOD) > 0) {
            throw new IllegalArgumentException("period must be between 0 and " + MAX_PERIOD);
        }
    }
}
