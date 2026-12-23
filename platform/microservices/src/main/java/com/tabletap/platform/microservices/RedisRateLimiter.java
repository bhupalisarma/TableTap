package com.tabletap.platform.microservices;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.tabletap.common.ratelimit.RateLimitPolicy;
import com.tabletap.common.ratelimit.RateLimiter;

import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.proxy.ProxyManager;

/**
 * {@link RateLimiter} on Redis (Bucket4j, compare-and-swap): the limit holds across every instance of a
 * service, not per instance.
 * <p>
 * Keys are SHA-256 hashes of policy and key, so emails and IP addresses are not stored in Redis in clear.
 * <p>
 * When Redis cannot answer in time, the same policy is enforced by in-memory buckets in this instance
 * (the {@code fallback}): limits stay on, but per instance, so with N instances a key can get up to N times
 * the capacity until Redis is back. After a failure Redis is not tried again for {@code redisRetryAfter}, so
 * requests during an outage do not each wait for the Redis timeout. Recorded as a design decision (DR-025).
 */
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private final Supplier<ProxyManager<byte[]>> buckets;
    private final String prefix;
    private final RateLimiter fallback;
    private final long redisRetryAfterNanos;
    private final LongSupplier nanoTime;
    /** System.nanoTime() before which Redis is not tried; 0 while Redis is healthy. */
    private volatile long redisDownUntil;

    public RedisRateLimiter(Supplier<ProxyManager<byte[]>> buckets, String keyPrefix, RateLimiter fallback,
            Duration redisRetryAfter) {
        this(buckets, keyPrefix, fallback, redisRetryAfter, System::nanoTime);
    }

    RedisRateLimiter(Supplier<ProxyManager<byte[]>> buckets, String keyPrefix, RateLimiter fallback,
            Duration redisRetryAfter, LongSupplier nanoTime) {
        this.buckets = buckets;
        this.prefix = keyPrefix + "ratelimit:";
        this.fallback = fallback;
        this.redisRetryAfterNanos = redisRetryAfter.toNanos();
        this.nanoTime = nanoTime;
    }

    @Override
    public Decision tryConsume(RateLimitPolicy policy, String key) {
        long downUntil = redisDownUntil;
        if (downUntil != 0 && nanoTime.getAsLong() - downUntil < 0) {
            return fallback.tryConsume(policy, key);
        }
        BucketConfiguration configuration = BucketConfiguration.builder()
                .addLimit(limit -> limit.capacity(policy.capacity()).refillGreedy(policy.capacity(), policy.period()))
                .build();
        ConsumptionProbe probe;
        try {
            probe = buckets.get().getProxy(bucketKey(policy, key), () -> configuration)
                    .tryConsumeAndReturnRemaining(1);
        } catch (RuntimeException e) {
            if (downUntil == 0) {
                log.warn("Redis unavailable for rate limits; enforcing them per instance, in memory: {}", e.toString());
            }
            redisDownUntil = nanoTime.getAsLong() + redisRetryAfterNanos;
            if (redisDownUntil == 0) {
                redisDownUntil = 1; // 0 means healthy
            }
            return fallback.tryConsume(policy, key);
        }
        if (downUntil != 0) {
            redisDownUntil = 0;
            log.info("Redis is back; rate limits are shared across instances again");
        }
        return probe.isConsumed()
                ? new Decision(true, Duration.ZERO)
                : new Decision(false, Duration.ofNanos(probe.getNanosToWaitForRefill()));
    }

    private byte[] bucketKey(RateLimitPolicy policy, String key) {
        return (prefix + policy.name() + ":" + sha256(key)).getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(String.valueOf(value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
