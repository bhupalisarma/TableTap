package com.tabletap.platform.inmemory;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.cache.Cache;
import org.springframework.cache.caffeine.CaffeineCacheManager;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.tabletap.common.cache.CacheStore;
import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

/**
 * Combined-mode {@link CacheStore}: Spring Cache backed by Caffeine. Values are stored as JSON strings,
 * as they will be in Redis, so callers always receive a copy and cannot mutate shared cached state.
 * Keys are prefixed with the restaurant ID, so tenants can never see each other's entries.
 */
public class CaffeineCacheStore implements CacheStore {

    private final CaffeineCacheManager cacheManager = new CaffeineCacheManager();
    private final JsonMapper jsonMapper;

    public CaffeineCacheStore(Map<String, InMemoryProperties.CacheSpec> specs, JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
        // Only the configured caches exist: a typo in a cache name fails loudly instead of caching forever.
        cacheManager.setCacheNames(List.of());
        specs.forEach((name, spec) -> cacheManager.registerCustomCache(name, Caffeine.newBuilder()
                .expireAfterWrite(spec.ttl())
                .maximumSize(spec.maximumSize())
                .build()));
    }

    @Override
    public <T> Optional<T> get(String cacheName, RestaurantId tenant, String key, Class<T> type) {
        Cache.ValueWrapper wrapper = cache(cacheName).get(compositeKey(tenant, key));
        if (wrapper == null) {
            return Optional.empty();
        }
        return Optional.of(jsonMapper.readValue((String) wrapper.get(), type));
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
        Objects.requireNonNull(value, "value");
        cache(cacheName).put(compositeKey(tenant, key), jsonMapper.writeValueAsString(value));
    }

    @Override
    public void evict(String cacheName, RestaurantId tenant, String key) {
        cache(cacheName).evict(compositeKey(tenant, key));
    }

    @Override
    @SuppressWarnings("unchecked")
    public void evictTenant(String cacheName, RestaurantId tenant) {
        String prefix = tenant.value() + ":";
        com.github.benmanes.caffeine.cache.Cache<Object, Object> nativeCache =
                (com.github.benmanes.caffeine.cache.Cache<Object, Object>) cache(cacheName).getNativeCache();
        nativeCache.asMap().keySet().removeIf(k -> ((String) k).startsWith(prefix));
    }

    private Cache cache(String cacheName) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache == null) {
            throw new IllegalArgumentException("Unknown cache '" + cacheName + "': configure it under tabletap.inmemory.caches");
        }
        return cache;
    }

    private static String compositeKey(RestaurantId tenant, String key) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(key, "key");
        return tenant.value() + ":" + key;
    }
}
