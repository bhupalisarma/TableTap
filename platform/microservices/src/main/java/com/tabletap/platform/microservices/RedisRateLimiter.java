package com.tabletap.platform.microservices;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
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
 * When Redis cannot answer in time the request is <b>allowed</b> (fail open) and a warning is logged: a
 * Redis outage must not lock every diner and owner out. What still protects the system meanwhile: OTP codes
 * lock after 5 wrong attempts and expire in 5 minutes (stored in PostgreSQL), passwords are BCrypt-hashed,
 * and the gateway's own per-IP limit. Recorded as a design decision.
 */
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private final Supplier<ProxyManager<byte[]>> buckets;
    private final String prefix;

    public RedisRateLimiter(Supplier<ProxyManager<byte[]>> buckets, String keyPrefix) {
        this.buckets = buckets;
        this.prefix = keyPrefix + "ratelimit:";
    }

    @Override
    public Decision tryConsume(RateLimitPolicy policy, String key) {
        BucketConfiguration configuration = BucketConfiguration.builder()
                .addLimit(limit -> limit.capacity(policy.capacity()).refillGreedy(policy.capacity(), policy.period()))
                .build();
        try {
            ConsumptionProbe probe = buckets.get().getProxy(bucketKey(policy, key), () -> configuration)
                    .tryConsumeAndReturnRemaining(1);
            return probe.isConsumed()
                    ? new Decision(true, Duration.ZERO)
                    : new Decision(false, Duration.ofNanos(probe.getNanosToWaitForRefill()));
        } catch (RuntimeException e) {
            log.warn("Rate limit {} not checked (Redis unavailable); request allowed: {}", policy.name(), e.toString());
            return new Decision(true, Duration.ZERO);
        }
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
