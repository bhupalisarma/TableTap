package com.tabletap.platform.inmemory;

import java.time.Duration;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.tabletap.common.ratelimit.RateLimitPolicy;
import com.tabletap.common.ratelimit.RateLimiter;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;

/**
 * Combined-mode {@link RateLimiter}: one Bucket4j token bucket per (policy, key), held in memory. Buckets
 * idle for longer than any policy period are dropped, and the total is capped, so an attacker rotating
 * keys cannot exhaust memory (a dropped bucket only resets to full, which is no worse than a new key).
 */
public class InMemoryRateLimiter implements RateLimiter {

    private final Cache<String, Bucket> buckets;

    public InMemoryRateLimiter(long maximumBuckets) {
        this.buckets = Caffeine.newBuilder()
                .expireAfterAccess(RateLimitPolicy.MAX_PERIOD)
                .maximumSize(maximumBuckets)
                .build();
    }

    @Override
    public Decision tryConsume(RateLimitPolicy policy, String key) {
        Bucket bucket = buckets.get(policy.name() + "|" + key, k -> Bucket.builder()
                .addLimit(limit -> limit.capacity(policy.capacity()).refillGreedy(policy.capacity(), policy.period()))
                .build());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        return probe.isConsumed()
                ? new Decision(true, Duration.ZERO)
                : new Decision(false, Duration.ofNanos(probe.getNanosToWaitForRefill()));
    }
}
