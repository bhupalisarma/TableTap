package com.tabletap.gateway;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.proxy.AsyncProxyManager;
import reactor.core.publisher.Mono;

/**
 * Limits requests per client IP across all gateway instances (Bucket4j on Redis), before anything else runs
 * (including token checks). Over the limit: 429 with {@code Retry-After}.
 * <p>
 * If Redis does not answer in time, the same limit is enforced by in-memory buckets in this gateway instance
 * (per instance until Redis is back), and Redis is not tried again for {@code redisRetryAfter}, so requests
 * during an outage do not each wait for the timeout (DR-025).
 */
public class ClientIpRateLimitFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(ClientIpRateLimitFilter.class);

    private final Supplier<AsyncProxyManager<byte[]>> buckets;
    private final BucketConfiguration configuration;
    private final String prefix;
    private final Duration timeout;
    private final int capacity;
    private final Duration period;
    private final long redisRetryAfterNanos;
    /** Per-instance buckets used while Redis is unavailable; idle ones expire, and their number is capped. */
    private final Cache<String, Bucket> localBuckets;
    /** System.nanoTime() before which Redis is not tried; 0 while Redis is healthy. */
    private volatile long redisDownUntil;

    public ClientIpRateLimitFilter(Supplier<AsyncProxyManager<byte[]>> buckets, GatewayProperties properties) {
        this.buckets = buckets;
        GatewayProperties.RateLimit limit = properties.rateLimit();
        this.configuration = BucketConfiguration.builder()
                .addLimit(l -> l.capacity(limit.capacity()).refillGreedy(limit.capacity(), limit.period()))
                .build();
        this.prefix = properties.keyPrefix() + "gateway:ip:";
        this.timeout = limit.timeout();
        this.capacity = limit.capacity();
        this.period = limit.period();
        this.redisRetryAfterNanos = limit.redisRetryAfter().toNanos();
        this.localBuckets = Caffeine.newBuilder()
                .expireAfterAccess(limit.period().multipliedBy(2))
                .maximumSize(100_000)
                .build();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 100; // before Spring Security (-100) and routing
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (path.startsWith("/actuator/health")) {
            return chain.filter(exchange);
        }
        String hashedIp = sha256(clientIp(exchange));
        long downUntil = redisDownUntil;
        Mono<ConsumptionProbe> decision;
        if (downUntil != 0 && System.nanoTime() - downUntil < 0) {
            decision = Mono.fromSupplier(() -> consumeLocally(hashedIp));
        } else {
            byte[] key = (prefix + hashedIp).getBytes(StandardCharsets.UTF_8);
            decision = Mono.defer(() -> Mono.fromFuture(
                            buckets.get().getProxy(key, () -> CompletableFuture.completedFuture(configuration))
                                    .tryConsumeAndReturnRemaining(1)))
                    .timeout(timeout)
                    .doOnNext(probe -> {
                        if (redisDownUntil != 0) {
                            redisDownUntil = 0;
                            log.info("Redis is back; the gateway's per-IP limit is shared across instances again");
                        }
                    })
                    .onErrorResume(e -> {
                        if (redisDownUntil == 0) {
                            log.warn("Redis unavailable for the per-IP limit; enforcing it per gateway instance, "
                                    + "in memory: {}", e.toString());
                        }
                        long until = System.nanoTime() + redisRetryAfterNanos;
                        redisDownUntil = until == 0 ? 1 : until; // 0 means healthy
                        return Mono.fromSupplier(() -> consumeLocally(hashedIp));
                    });
        }
        return decision
                .flatMap(probe -> {
                    if (!probe.isConsumed()) {
                        long seconds = Math.max(1, (probe.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L); // rounded up
                        exchange.getResponse().getHeaders().set("Retry-After", Long.toString(seconds));
                        return ErrorResponses.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                                "Too many requests; try again later");
                    }
                    return chain.filter(exchange);
                });
    }

    private ConsumptionProbe consumeLocally(String hashedIp) {
        return localBuckets.get(hashedIp, k -> Bucket.builder()
                        .addLimit(l -> l.capacity(capacity).refillGreedy(capacity, period))
                        .build())
                .tryConsumeAndReturnRemaining(1);
    }

    private static String clientIp(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
