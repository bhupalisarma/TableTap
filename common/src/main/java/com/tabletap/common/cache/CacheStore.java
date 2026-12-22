package com.tabletap.common.cache;

import java.util.Optional;
import java.util.function.Supplier;

import com.tabletap.common.tenant.RestaurantId;

/**
 * Tenant-scoped cache. One implementation per run mode. Every entry belongs to exactly one restaurant,
 * so one restaurant can never read another's cached data, and a restaurant's entries can be dropped
 * together when its data changes.
 *
 * <p>Values are stored as JSON in every mode: callers always get a fresh copy and must use types that
 * serialise to JSON (records are ideal). Cache names must be configured; unknown names are rejected.
 */
public interface CacheStore {

    <T> Optional<T> get(String cacheName, RestaurantId tenant, String key, Class<T> type);

    /** Returns the cached value, or loads, caches and returns it. A {@code null} from the loader is not cached. */
    <T> T getOrLoad(String cacheName, RestaurantId tenant, String key, Class<T> type, Supplier<T> loader);

    void put(String cacheName, RestaurantId tenant, String key, Object value);

    void evict(String cacheName, RestaurantId tenant, String key);

    /** Removes every entry of this restaurant in the named cache. */
    void evictTenant(String cacheName, RestaurantId tenant);
}
