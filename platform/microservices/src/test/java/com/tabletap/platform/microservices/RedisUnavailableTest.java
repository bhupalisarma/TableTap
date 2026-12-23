package com.tabletap.platform.microservices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.tabletap.common.ratelimit.RateLimitPolicy;
import com.tabletap.common.realtime.LocalRealtimeDelivery;
import com.tabletap.common.realtime.RealtimeMessage;
import com.tabletap.common.realtime.RealtimeTopic;
import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

/**
 * With Redis unreachable (nothing listens on the port), every Redis-backed port degrades instead of failing
 * the request. Runs without Docker or Redis.
 */
class RedisUnavailableTest {

    private static final RestaurantId TENANT = RestaurantId.of(UUID.randomUUID());
    private final JsonMapper json = JsonMapper.builder().build();
    private LettuceConnectionFactory factory;
    private StringRedisTemplate redis;

    @BeforeEach
    void connectToNothing() {
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(500)).build());
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
    }

    @AfterEach
    void close() {
        factory.destroy();
    }

    record Menu(String name) {
    }

    @Test
    void theCacheBecomesAPassThrough() {
        RedisCacheStore cache = new RedisCacheStore(redis, json,
                Map.of("menu", new MicroservicesProperties.CacheSpec(Duration.ofMinutes(1))), "test:");
        AtomicInteger loads = new AtomicInteger();

        assertThat(cache.get("menu", TENANT, "k", Menu.class)).isEmpty();
        assertThat(cache.getOrLoad("menu", TENANT, "k", Menu.class, () -> {
            loads.incrementAndGet();
            return new Menu("from the database");
        })).isEqualTo(new Menu("from the database"));
        cache.put("menu", TENANT, "k", new Menu("x"));
        cache.evict("menu", TENANT, "k");
        cache.evictTenant("menu", TENANT);
        assertThat(loads).hasValue(1);
        assertThatThrownBy(() -> cache.get("nope", TENANT, "k", Menu.class))
                .as("a typo still fails loudly").isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rateLimitsFailOpen() {
        RedisRateLimiter limiter = new RedisRateLimiter(new LazyLettuceBuckets(factory, Duration.ofMillis(500)), "test:");
        RateLimitPolicy policy = new RateLimitPolicy("otp", 1, Duration.ofMinutes(1));

        assertThat(limiter.tryConsume(policy, "a@example.com").allowed()).isTrue();
        assertThat(limiter.tryConsume(policy, "a@example.com").allowed()).isTrue();
    }

    @Test
    void realtimeStillReachesThisInstancesScreens() {
        List<RealtimeMessage> delivered = new CopyOnWriteArrayList<>();
        LocalRealtimeDelivery local = delivered::add;
        RedisRealtimeBroadcaster broadcaster = new RedisRealtimeBroadcaster(redis, factory, () -> List.of(local), json,
                "test:");
        RealtimeMessage message = new RealtimeMessage(RealtimeTopic.kitchen(TENANT), "OrderPlaced", Map.of("id", "1"));

        broadcaster.start(); // must not fail: subscribing is retried in the background
        try {
            broadcaster.broadcast(message);

            assertThat(delivered).containsExactly(message);
            assertThat(broadcaster.isRunning()).isTrue();
            assertThat(broadcaster.subscribed()).isFalse();
        } finally {
            broadcaster.stop();
        }
    }

    @Test
    void theWireFormatKeepsTopicTypeAndPayload() {
        RedisRealtimeBroadcaster broadcaster = new RedisRealtimeBroadcaster(redis, factory, List::of, json, "test:");
        UUID table = UUID.randomUUID();
        RealtimeMessage message = new RealtimeMessage(RealtimeTopic.table(TENANT, table), "OrderStatusChanged",
                Map.of("orderId", "o1", "status", "READY", "lines", List.of(1, 2)));

        RealtimeMessage decoded = broadcaster.decode(broadcaster.encode(message));

        assertThat(decoded.topic()).isEqualTo(message.topic());
        assertThat(decoded.type()).isEqualTo("OrderStatusChanged");
        assertThat(json.writeValueAsString(decoded.payload())).isEqualTo(json.writeValueAsString(message.payload()));
    }
}
