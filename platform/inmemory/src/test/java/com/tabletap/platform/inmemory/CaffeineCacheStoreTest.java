package com.tabletap.platform.inmemory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

class CaffeineCacheStoreTest {

    record Menu(String name, List<String> items) {
    }

    private final RestaurantId tenantA = RestaurantId.of(UUID.randomUUID());
    private final RestaurantId tenantB = RestaurantId.of(UUID.randomUUID());
    private final CaffeineCacheStore store = new CaffeineCacheStore(Map.of(
            "menu", new InMemoryProperties.CacheSpec(Duration.ofMinutes(5), 100),
            "short", new InMemoryProperties.CacheSpec(Duration.ofMillis(50), 100)),
            JsonMapper.builder().build());

    @Test
    void storesAndReturnsValues() {
        store.put("menu", tenantA, "main", new Menu("Lunch", List.of("dal", "rice")));

        assertThat(store.get("menu", tenantA, "main", Menu.class)).contains(new Menu("Lunch", List.of("dal", "rice")));
        assertThat(store.get("menu", tenantA, "missing", Menu.class)).isEmpty();
    }

    @Test
    void sameKeyInDifferentRestaurantsNeverCollides() {
        store.put("menu", tenantA, "main", new Menu("A", List.of()));

        assertThat(store.get("menu", tenantB, "main", Menu.class)).isEmpty();

        store.put("menu", tenantB, "main", new Menu("B", List.of()));
        assertThat(store.get("menu", tenantA, "main", Menu.class)).map(Menu::name).contains("A");
        assertThat(store.get("menu", tenantB, "main", Menu.class)).map(Menu::name).contains("B");
    }

    @Test
    void callersGetCopiesSoCachedStateCannotBeMutated() {
        List<String> original = new ArrayList<>(List.of("dal"));
        store.put("menu", tenantA, "list", original);
        original.add("added after caching");

        @SuppressWarnings("unchecked")
        List<String> first = store.get("menu", tenantA, "list", List.class).orElseThrow();
        first.add("mutated by a caller");

        assertThat(store.get("menu", tenantA, "list", List.class).orElseThrow()).containsExactly("dal");
    }

    @Test
    void evictTenantDropsOnlyThatRestaurantsEntries() {
        store.put("menu", tenantA, "one", new Menu("A1", List.of()));
        store.put("menu", tenantA, "two", new Menu("A2", List.of()));
        store.put("menu", tenantB, "one", new Menu("B1", List.of()));

        store.evictTenant("menu", tenantA);

        assertThat(store.get("menu", tenantA, "one", Menu.class)).isEmpty();
        assertThat(store.get("menu", tenantA, "two", Menu.class)).isEmpty();
        assertThat(store.get("menu", tenantB, "one", Menu.class)).isPresent();
    }

    @Test
    void evictRemovesOneEntry() {
        store.put("menu", tenantA, "one", new Menu("A1", List.of()));
        store.put("menu", tenantA, "two", new Menu("A2", List.of()));

        store.evict("menu", tenantA, "one");

        assertThat(store.get("menu", tenantA, "one", Menu.class)).isEmpty();
        assertThat(store.get("menu", tenantA, "two", Menu.class)).isPresent();
    }

    @Test
    void getOrLoadCallsTheLoaderOnlyOnAMiss() {
        AtomicInteger loads = new AtomicInteger();

        Menu first = store.getOrLoad("menu", tenantA, "main", Menu.class, () -> {
            loads.incrementAndGet();
            return new Menu("Loaded", List.of());
        });
        Menu second = store.getOrLoad("menu", tenantA, "main", Menu.class, () -> {
            loads.incrementAndGet();
            return new Menu("Again", List.of());
        });

        assertThat(first).isEqualTo(second);
        assertThat(loads).hasValue(1);
    }

    @Test
    void nullFromLoaderIsNotCached() {
        assertThat(store.getOrLoad("menu", tenantA, "nothing", Menu.class, () -> null)).isNull();
        assertThat(store.get("menu", tenantA, "nothing", Menu.class)).isEmpty();
    }

    @Test
    void entriesExpireAfterTheirTtl() {
        store.put("short", tenantA, "k", new Menu("soon gone", List.of()));

        await().atMost(Duration.ofSeconds(2)).until(() -> store.get("short", tenantA, "k", Menu.class).isEmpty());
    }

    @Test
    void unknownCacheNamesAreRejected() {
        assertThatThrownBy(() -> store.put("menuu", tenantA, "k", new Menu("x", List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("menuu");
    }
}
