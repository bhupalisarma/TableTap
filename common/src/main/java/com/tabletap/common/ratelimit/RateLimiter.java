package com.tabletap.common.ratelimit;

import java.time.Duration;

/**
 * Token-bucket rate limiting. One implementation per run mode: in-process buckets in combined mode,
 * buckets shared through Redis in microservices mode (so every instance sees the same counts).
 */
public interface RateLimiter {

    /** Takes one token from the bucket for {@code key} under {@code policy}. */
    Decision tryConsume(RateLimitPolicy policy, String key);

    /** Throws {@link RateLimitExceededException} when the bucket is empty. */
    default void enforce(RateLimitPolicy policy, String key) {
        Decision decision = tryConsume(policy, key);
        if (!decision.allowed()) {
            throw new RateLimitExceededException(decision.retryAfter());
        }
    }

    /** @param retryAfter how long until a token is available; zero when allowed */
    record Decision(boolean allowed, Duration retryAfter) {
    }
}
