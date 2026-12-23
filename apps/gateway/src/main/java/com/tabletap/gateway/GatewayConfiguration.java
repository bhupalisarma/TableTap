package com.tabletap.gateway;

import java.time.Duration;
import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;

import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.AsyncProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.RedisClient;

@Configuration(proxyBeanMethods = false)
public class GatewayConfiguration {

    @Bean
    ClientIpRateLimitFilter clientIpRateLimitFilter(LettuceConnectionFactory redis, GatewayProperties properties) {
        return new ClientIpRateLimitFilter(lazyBuckets(redis, properties.rateLimit().timeout()), properties);
    }

    /** Built on first use, so the gateway starts while Redis is down; retried until it succeeds. */
    private static Supplier<AsyncProxyManager<byte[]>> lazyBuckets(LettuceConnectionFactory redis, Duration timeout) {
        return new Supplier<>() {
            private volatile AsyncProxyManager<byte[]> buckets;

            @Override
            public AsyncProxyManager<byte[]> get() {
                AsyncProxyManager<byte[]> resolved = buckets;
                if (resolved == null) {
                    synchronized (this) {
                        resolved = buckets;
                        if (resolved == null) {
                            if (!(redis.getNativeClient() instanceof RedisClient client)) {
                                throw new IllegalStateException("Rate limits need a standalone Redis");
                            }
                            resolved = Bucket4jLettuce.casBasedBuilder(client)
                                    .requestTimeout(timeout)
                                    .expirationAfterWrite(ExpirationAfterWriteStrategy
                                            .basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(10)))
                                    .build()
                                    .asAsync();
                            buckets = resolved;
                        }
                    }
                }
                return resolved;
            }
        };
    }

    /** Errors the gateway raises itself (no route: 404; a service down: 502/504) in the platform's format. */
    @Bean
    @Order(-2)
    ErrorWebExceptionHandler gatewayErrors() {
        return (exchange, e) -> {
            HttpStatus status = e instanceof ResponseStatusException rse
                    ? HttpStatus.resolve(rse.getStatusCode().value()) : null;
            if (status == null) {
                status = e instanceof java.net.ConnectException || e.getCause() instanceof java.net.ConnectException
                        ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
            }
            if (status == HttpStatus.NOT_FOUND) {
                return ErrorResponses.write(exchange, status, "NOT_FOUND", "No such endpoint");
            }
            if (status.is4xxClientError()) {
                return ErrorResponses.write(exchange, status, ErrorResponses.codeFor(status.value()),
                        "The request could not be processed");
            }
            if (status == HttpStatus.SERVICE_UNAVAILABLE || status == HttpStatus.GATEWAY_TIMEOUT
                    || status == HttpStatus.BAD_GATEWAY) {
                exchange.getResponse().getHeaders().set("Retry-After", "2");
                return ErrorResponses.write(exchange, status, "SERVICE_UNAVAILABLE",
                        "A service is temporarily unavailable; try again shortly");
            }
            return ErrorResponses.write(exchange, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                    "Something went wrong");
        };
    }

}
