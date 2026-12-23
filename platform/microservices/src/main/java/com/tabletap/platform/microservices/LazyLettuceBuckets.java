package com.tabletap.platform.microservices;

import java.time.Duration;
import java.util.function.Supplier;

import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.RedisClient;

/**
 * Builds the Bucket4j proxy manager on first use from Spring's Lettuce client, so a service starts even
 * while Redis is down; a failed build is tried again on the next request.
 */
final class LazyLettuceBuckets implements Supplier<ProxyManager<byte[]>> {

    private final LettuceConnectionFactory connectionFactory;
    private final Duration requestTimeout;
    private volatile ProxyManager<byte[]> buckets;

    LazyLettuceBuckets(LettuceConnectionFactory connectionFactory, Duration requestTimeout) {
        this.connectionFactory = connectionFactory;
        this.requestTimeout = requestTimeout;
    }

    @Override
    public ProxyManager<byte[]> get() {
        ProxyManager<byte[]> resolved = buckets;
        if (resolved == null) {
            synchronized (this) {
                resolved = buckets;
                if (resolved == null) {
                    if (!(connectionFactory.getNativeClient() instanceof RedisClient client)) {
                        throw new IllegalStateException("Rate limits need a standalone Redis (not cluster or sentinel)");
                    }
                    resolved = Bucket4jLettuce.casBasedBuilder(client)
                            .requestTimeout(requestTimeout)
                            .expirationAfterWrite(
                                    ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(10)))
                            .build();
                    buckets = resolved;
                }
            }
        }
        return resolved;
    }
}
