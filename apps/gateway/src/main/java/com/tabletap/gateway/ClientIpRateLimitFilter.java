package com.tabletap.gateway;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.proxy.AsyncProxyManager;
import reactor.core.publisher.Mono;

/**
 * Limits requests per client IP across all gateway instances (Bucket4j on Redis), before anything else runs
 * (including token checks). Over the limit: 429 with {@code Retry-After}. If Redis does not answer in time the
 * request is let through (fail open, logged): the services' own per-endpoint limits still apply.
 */
public class ClientIpRateLimitFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(ClientIpRateLimitFilter.class);

    private final Supplier<AsyncProxyManager<byte[]>> buckets;
    private final BucketConfiguration configuration;
    private final String prefix;
    private final Duration timeout;

    public ClientIpRateLimitFilter(Supplier<AsyncProxyManager<byte[]>> buckets, GatewayProperties properties) {
        this.buckets = buckets;
        GatewayProperties.RateLimit limit = properties.rateLimit();
        this.configuration = BucketConfiguration.builder()
                .addLimit(l -> l.capacity(limit.capacity()).refillGreedy(limit.capacity(), limit.period()))
                .build();
        this.prefix = properties.keyPrefix() + "gateway:ip:";
        this.timeout = limit.timeout();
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
        byte[] key = (prefix + sha256(clientIp(exchange))).getBytes(StandardCharsets.UTF_8);
        return Mono.defer(() -> Mono.fromFuture(
                        buckets.get().getProxy(key, () -> java.util.concurrent.CompletableFuture.completedFuture(configuration))
                                .tryConsumeAndReturnRemaining(1)))
                .timeout(timeout)
                .map(probe -> (Object) probe)
                .onErrorResume(e -> {
                    log.warn("Gateway rate limit not checked (Redis unavailable); request allowed: {}", e.toString());
                    return Mono.just(Boolean.TRUE);
                })
                .flatMap(result -> {
                    if (result instanceof ConsumptionProbe probe && !probe.isConsumed()) {
                        long seconds = Math.max(1, Duration.ofNanos(probe.getNanosToWaitForRefill()).toSeconds());
                        exchange.getResponse().getHeaders().set("Retry-After", Long.toString(seconds));
                        return ErrorResponses.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                                "Too many requests; try again later");
                    }
                    return chain.filter(exchange);
                });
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
