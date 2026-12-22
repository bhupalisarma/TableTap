package com.tabletap.platform.inmemory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import com.tabletap.common.ratelimit.RateLimitExceededException;
import com.tabletap.common.ratelimit.RateLimitPolicy;

class InMemoryRateLimiterTest {

    private final InMemoryRateLimiter limiter = new InMemoryRateLimiter(1000);
    private final RateLimitPolicy threePerMinute = new RateLimitPolicy("login", 3, Duration.ofMinutes(1));

    @Test
    void allowsUpToCapacityThenRefusesWithARetryAfter() {
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryConsume(threePerMinute, "1.2.3.4").allowed()).isTrue();
        }
        var refused = limiter.tryConsume(threePerMinute, "1.2.3.4");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfter()).isPositive().isLessThanOrEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void keysAndPoliciesHaveSeparateBuckets() {
        for (int i = 0; i < 3; i++) {
            limiter.tryConsume(threePerMinute, "a");
        }
        assertThat(limiter.tryConsume(threePerMinute, "b").allowed()).isTrue();
        assertThat(limiter.tryConsume(new RateLimitPolicy("otp", 3, Duration.ofMinutes(1)), "a").allowed()).isTrue();
    }

    @Test
    void refillsOverTime() throws InterruptedException {
        RateLimitPolicy fast = new RateLimitPolicy("fast", 1, Duration.ofMillis(100));
        assertThat(limiter.tryConsume(fast, "k").allowed()).isTrue();
        assertThat(limiter.tryConsume(fast, "k").allowed()).isFalse();
        Thread.sleep(150);
        assertThat(limiter.tryConsume(fast, "k").allowed()).isTrue();
    }

    @Test
    void enforceThrowsA429WithRetryAfterInWholeSeconds() {
        RateLimitPolicy one = new RateLimitPolicy("one", 1, Duration.ofMinutes(1));
        limiter.enforce(one, "k");
        assertThatThrownBy(() -> limiter.enforce(one, "k"))
                .isInstanceOfSatisfying(RateLimitExceededException.class, e -> {
                    assertThat(e.status().value()).isEqualTo(429);
                    assertThat(e.retryAfterSeconds()).isBetween(1L, 60L);
                });
    }
}
