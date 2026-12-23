package com.tabletap.platform.microservices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.tabletap.common.ratelimit.RateLimitPolicy;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.realtime.LocalRealtimeDelivery;
import com.tabletap.common.realtime.RealtimeMessage;
import com.tabletap.common.realtime.RealtimeTopic;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.platform.inmemory.InMemoryRateLimiter;

import tools.jackson.databind.json.JsonMapper;

/** Cache, rate limits and realtime fan-out against a real Redis, with two "instances" sharing it. */
@Tag("containers")
class RedisContainerTest {

    private final JsonMapper json = JsonMapper.builder().build();
    /** A fallback that must not be used while Redis is up. */
    private static final RateLimiter NEVER = (policy, key) -> {
        throw new AssertionError("in-memory fallback used while Redis is up");
    };

    private final String prefix = "test-" + UUID.randomUUID().toString().substring(0, 8) + ":";
    private final RestaurantId tenant = RestaurantId.of(UUID.randomUUID());
    private final RestaurantId otherTenant = RestaurantId.of(UUID.randomUUID());
    private LettuceConnectionFactory factory;
    private StringRedisTemplate redis;
    private final List<RedisRealtimeBroadcaster> broadcasters = new ArrayList<>();

    record Menu(String name, int version) {
    }

    @BeforeEach
    void connect() {
        factory = TestBrokers.redisConnectionFactory();
        redis = new StringRedisTemplate(factory);
    }

    @AfterEach
    void cleanUp() {
        broadcasters.forEach(RedisRealtimeBroadcaster::stop);
        var keys = redis.keys(prefix + "*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
        factory.destroy();
    }

    private RedisCacheStore cache(Duration ttl) {
        return new RedisCacheStore(redis, json, Map.of("menu", new MicroservicesProperties.CacheSpec(ttl)), prefix);
    }

    @Test
    void cachedValuesAreSharedPerTenantAndEvictable() {
        RedisCacheStore instanceA = cache(Duration.ofMinutes(1));
        RedisCacheStore instanceB = cache(Duration.ofMinutes(1));

        instanceA.put("menu", tenant, "v1", new Menu("a", 1));
        instanceA.put("menu", tenant, "v2", new Menu("a", 2));
        instanceA.put("menu", otherTenant, "v1", new Menu("other", 1));

        assertThat(instanceB.get("menu", tenant, "v1", Menu.class)).contains(new Menu("a", 1));
        instanceB.evict("menu", tenant, "v1");
        assertThat(instanceA.get("menu", tenant, "v1", Menu.class)).isEmpty();

        instanceB.evictTenant("menu", tenant);
        assertThat(instanceA.get("menu", tenant, "v2", Menu.class)).isEmpty();
        assertThat(instanceA.get("menu", otherTenant, "v1", Menu.class)).as("other tenant untouched")
                .contains(new Menu("other", 1));
        assertThat(instanceA.getOrLoad("menu", tenant, "v2", Menu.class, () -> new Menu("reloaded", 2)))
                .isEqualTo(new Menu("reloaded", 2));
        assertThat(instanceB.get("menu", tenant, "v2", Menu.class)).contains(new Menu("reloaded", 2));
    }

    @Test
    void entriesExpireWithTheirTtl() {
        RedisCacheStore cache = cache(Duration.ofSeconds(1));
        cache.put("menu", tenant, "v1", new Menu("a", 1));

        await().atMost(Duration.ofSeconds(5)).until(() -> cache.get("menu", tenant, "v1", Menu.class).isEmpty());
    }

    @Test
    void aLimitHoldsAcrossInstancesUnderConcurrency() throws Exception {
        RedisRateLimiter instanceA = new RedisRateLimiter(new LazyLettuceBuckets(factory, Duration.ofSeconds(2)), prefix,
                NEVER, Duration.ofSeconds(5));
        RedisRateLimiter instanceB = new RedisRateLimiter(new LazyLettuceBuckets(factory, Duration.ofSeconds(2)), prefix,
                NEVER, Duration.ofSeconds(5));
        RateLimitPolicy policy = new RateLimitPolicy("waiter-call", 5, Duration.ofMinutes(1));
        List<Callable<Boolean>> attempts = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            RedisRateLimiter limiter = i % 2 == 0 ? instanceA : instanceB;
            attempts.add(() -> limiter.tryConsume(policy, "table-1").allowed());
        }

        long allowed;
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            allowed = pool.invokeAll(attempts).stream().filter(f -> {
                try {
                    return f.get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).count();
        }

        assertThat(allowed).isEqualTo(5);
        var refused = instanceA.tryConsume(policy, "table-1");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfter()).isPositive();
        assertThat(instanceB.tryConsume(policy, "table-2").allowed()).as("separate key").isTrue();
        assertThat(redis.keys(prefix + "ratelimit:*")).as("no clear-text keys")
                .allSatisfy(k -> assertThat(k).doesNotContain("table-1"));
    }

    @Test
    void limitsMoveBackToRedisWhenItRecovers() {
        AtomicBoolean down = new AtomicBoolean(true);
        LazyLettuceBuckets real = new LazyLettuceBuckets(factory, Duration.ofSeconds(2));
        AtomicLong now = new AtomicLong(1_000);
        RedisRateLimiter limiter = new RedisRateLimiter(() -> {
            if (down.get()) {
                throw new IllegalStateException("Redis down");
            }
            return real.get();
        }, prefix, new InMemoryRateLimiter(1_000), Duration.ofSeconds(5), now::get);
        RateLimitPolicy policy = new RateLimitPolicy("otp", 1, Duration.ofMinutes(1));

        assertThat(limiter.tryConsume(policy, "a@example.com").allowed()).as("in memory").isTrue();
        assertThat(limiter.tryConsume(policy, "a@example.com").allowed()).as("in memory, over the limit").isFalse();
        assertThat(redis.keys(prefix + "ratelimit:*")).isEmpty();

        down.set(false);
        now.addAndGet(Duration.ofSeconds(5).toNanos());
        assertThat(limiter.tryConsume(policy, "a@example.com").allowed()).as("a fresh bucket in Redis").isTrue();
        assertThat(limiter.tryConsume(policy, "a@example.com").allowed()).as("Redis enforces it").isFalse();
        assertThat(redis.keys(prefix + "ratelimit:*")).hasSize(1);
    }

    @Test
    void aBroadcastReachesEveryInstancesScreens() {
        List<RealtimeMessage> onA = new CopyOnWriteArrayList<>();
        List<RealtimeMessage> onB = new CopyOnWriteArrayList<>();
        RedisRealtimeBroadcaster a = broadcaster(onA::add);
        RedisRealtimeBroadcaster b = broadcaster(onB::add);
        RedisRealtimeBroadcaster publisherOnly = new RedisRealtimeBroadcaster(redis, factory, List::of, json, prefix);
        RealtimeMessage message = new RealtimeMessage(RealtimeTopic.kitchen(tenant), "OrderPlaced", Map.of("id", "o1"));

        await().atMost(Duration.ofSeconds(10)).until(() -> a.subscribed() && b.subscribed());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            publisherOnly.broadcast(message);  // repeated in case a subscription is not yet registered server-side
            assertThat(onA).isNotEmpty();
            assertThat(onB).isNotEmpty();
        });
        RealtimeMessage received = onA.getFirst();
        assertThat(received.topic()).isEqualTo(message.topic());
        assertThat(received.type()).isEqualTo("OrderPlaced");
        assertThat(a.isRunning()).isTrue();
        assertThat(b.isRunning()).isTrue();
    }

    private RedisRealtimeBroadcaster broadcaster(LocalRealtimeDelivery delivery) {
        RedisRealtimeBroadcaster broadcaster = new RedisRealtimeBroadcaster(redis, factory, () -> List.of(delivery), json,
                prefix);
        broadcaster.start();
        broadcasters.add(broadcaster);
        return broadcaster;
    }

}
