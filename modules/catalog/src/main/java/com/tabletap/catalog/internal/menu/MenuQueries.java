package com.tabletap.catalog.internal.menu;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.catalog.internal.CatalogErrors;
import com.tabletap.catalog.internal.config.CatalogConfiguration;
import com.tabletap.catalog.internal.restaurant.MenuVersions;
import com.tabletap.catalog.internal.restaurant.RestaurantRepository;
import com.tabletap.common.cache.CacheStore;
import com.tabletap.common.tenant.RestaurantId;

/**
 * Reads the diner-facing menu through the cache.
 *
 * <p><b>Invalidation by version.</b> The cache key includes the restaurant's menu version, which every
 * change increments in its own transaction. A read first fetches the version (a primary-key lookup), then
 * the menu for that version. A change therefore makes the old entry unreachable at the moment it commits,
 * with no eviction step that could race: a slow reader that loaded the menu just before a change can only
 * store it under the old version's key, which nobody asks for again (it ages out by TTL). Content stored
 * under a version is never older than that version, because it is read after the version was.
 */
@Service
public class MenuQueries {

    private final MenuVersions menuVersions;
    private final CacheStore cache;
    private final RestaurantRepository restaurants;
    private final MenuCategoryRepository categories;
    private final MenuItemRepository items;
    private final TransactionTemplate readOnly;

    MenuQueries(MenuVersions menuVersions, CacheStore cache, RestaurantRepository restaurants,
            MenuCategoryRepository categories, MenuItemRepository items, PlatformTransactionManager transactionManager) {
        this.menuVersions = menuVersions;
        this.cache = cache;
        this.restaurants = restaurants;
        this.categories = categories;
        this.items = items;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    public MenuView menu(RestaurantId restaurantId) {
        long version = menuVersions.current(restaurantId);
        if (version < 0) {
            throw CatalogErrors.restaurantNotReady();
        }
        return cache.getOrLoad(CatalogConfiguration.MENU_CACHE, restaurantId, "v" + version, MenuView.class,
                () -> load(restaurantId, version));
    }

    private MenuView load(RestaurantId restaurantId, long version) {
        return readOnly.execute(status -> {
            String restaurantName = restaurants.findById(restaurantId.value())
                    .orElseThrow(CatalogErrors::restaurantNotReady).name();
            Map<UUID, List<MenuItem>> byCategory = items.findLiveOrdered(restaurantId.value()).stream()
                    .collect(Collectors.groupingBy(MenuItem::categoryId, LinkedHashMap::new, Collectors.toList()));
            List<MenuView.Category> sections = categories.findLiveOrdered(restaurantId.value()).stream()
                    .filter(c -> byCategory.containsKey(c.id())) // diners never see empty sections
                    .map(c -> new MenuView.Category(c.id(), c.name(), byCategory.get(c.id()).stream()
                            .map(i -> new MenuView.Item(i.id(), i.name(), i.description(), i.pricePaise(), i.orderable(),
                                    i.veg()))
                            .toList()))
                    .toList();
            return new MenuView(restaurantName, version, sections);
        });
    }
}
