package com.tabletap.platform.microservices;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.tabletap.common.cache.CacheStore;
import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

/**
 * {@link CacheStore} on Redis, shared by every instance of a service.
 * <p>
 * Keys: {@code <prefix>cache:<cache>:<restaurant>:g<generation>:<key>}. Evicting a whole restaurant bumps its
 * generation counter, an O(1) step: entries of older generations are never read again and expire with their
 * TTL. Values are JSON, as in the Caffeine store, so both modes cache the same thing.
 * <p>
 * The cache is an optimisation: when Redis fails, reads are misses (load from the database) and writes are
 * skipped, so an outage of Redis slows requests down but does not fail them. An eviction that fails is logged;
 * the TTL bounds how long the stale entry can be served (cached keys that carry a version, like the menu,
 * never serve stale data at all).
 */
public class RedisCacheStore implements CacheStore {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheStore.class);

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;
    private final Map<String, Duration> ttls;
    private final String prefix;

    public RedisCacheStore(StringRedisTemplate redis, JsonMapper jsonMapper,
            Map<String, MicroservicesProperties.CacheSpec> caches, String keyPrefix) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
        this.ttls = caches.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> e.getValue().ttl()));
        this.prefix = keyPrefix + "cache:";
    }

    @Override
    public <T> Optional<T> get(String cacheName, RestaurantId tenant, String key, Class<T> type) {
        ttl(cacheName);
        Objects.requireNonNull(type, "type");
        String json;
        try {
            json = redis.opsForValue().get(entryKey(cacheName, tenant, key));
        } catch (RuntimeException e) {
            log.warn("Cache {} unavailable for a read; loading from the source: {}", cacheName, e.toString());
            return Optional.empty();
        }
        return Optional.ofNullable(json).map(j -> jsonMapper.readValue(j, type));
    }

    @Override
    public <T> T getOrLoad(String cacheName, RestaurantId tenant, String key, Class<T> type, Supplier<T> loader) {
        Optional<T> cached = get(cacheName, tenant, key, type);
        if (cached.isPresent()) {
            return cached.get();
        }
        T loaded = loader.get();
        if (loaded != null) {
            put(cacheName, tenant, key, loaded);
        }
        return loaded;
    }

    @Override
    public void put(String cacheName, RestaurantId tenant, String key, Object value) {
        Duration ttl = ttl(cacheName);
        Objects.requireNonNull(value, "value");
        String json = jsonMapper.writeValueAsString(value);
        try {
            redis.opsForValue().set(entryKey(cacheName, tenant, key), json, ttl);
        } catch (RuntimeException e) {
            log.warn("Cache {} unavailable for a write; skipped: {}", cacheName, e.toString());
        }
    }

    @Override
    public void evict(String cacheName, RestaurantId tenant, String key) {
        ttl(cacheName);
        try {
            redis.delete(entryKey(cacheName, tenant, key));
        } catch (RuntimeException e) {
            log.error("Cache {} eviction failed; the entry may be served until its TTL ends: {}", cacheName, e.toString());
        }
    }

    @Override
    public void evictTenant(String cacheName, RestaurantId tenant) {
        ttl(cacheName);
        try {
            redis.opsForValue().increment(generationKey(cacheName, tenant));
        } catch (RuntimeException e) {
            log.error("Cache {} eviction failed; entries may be served until their TTL ends: {}", cacheName, e.toString());
        }
    }

    private Duration ttl(String cacheName) {
        Duration ttl = ttls.get(cacheName);
        if (ttl == null) {
            throw new IllegalArgumentException(
                    "Unknown cache '" + cacheName + "': configure it under tabletap.microservices.caches");
        }
        return ttl;
    }

    private String entryKey(String cacheName, RestaurantId tenant, String key) {
        Objects.requireNonNull(key, "key");
        String generation = redis.opsForValue().get(generationKey(cacheName, tenant));
        return prefix + cacheName + ":" + tenant.value() + ":g" + (generation == null ? "0" : generation) + ":" + key;
    }

    private String generationKey(String cacheName, RestaurantId tenant) {
        Objects.requireNonNull(tenant, "tenant");
        return prefix + cacheName + ":" + tenant.value() + ":generation";
    }
}
