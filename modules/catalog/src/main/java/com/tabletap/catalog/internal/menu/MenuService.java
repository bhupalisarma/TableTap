package com.tabletap.catalog.internal.menu;

import java.time.Clock;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.internal.CatalogErrors;
import com.tabletap.catalog.internal.restaurant.MenuVersions;
import com.tabletap.catalog.internal.restaurant.RestaurantService;
import com.tabletap.common.events.catalog.ItemAvailabilityChanged.Reason;
import com.tabletap.common.tenant.RestaurantId;

/**
 * The owner's menu editing. Every change diners can see increments the menu version in the same
 * transaction, which retires the cached menu.
 */
@Service
public class MenuService {

    private static final UUID NONE = new UUID(0, 0);

    private final MenuCategoryRepository categories;
    private final MenuItemRepository items;
    private final RestaurantService restaurants;
    private final MenuVersions menuVersions;
    private final AvailabilityChanges availability;
    private final StockLevels stockLevels;
    private final Clock clock;

    MenuService(MenuCategoryRepository categories, MenuItemRepository items, RestaurantService restaurants,
            MenuVersions menuVersions, AvailabilityChanges availability, StockLevels stockLevels, Clock clock) {
        this.categories = categories;
        this.items = items;
        this.restaurants = restaurants;
        this.menuVersions = menuVersions;
        this.availability = availability;
        this.stockLevels = stockLevels;
        this.clock = clock;
    }

    /** What an owner sends to create or edit an item. */
    /** @param veg vegetarian, or null: not stated on create, left unchanged on edit */
    /**
     * @param veg      on update, null leaves the type as it is
     * @param clearVeg on update, sets the type back to "not stated" (DR-039); never together with veg
     */
    public record ItemInput(UUID categoryId, String name, String description, long pricePaise, int position,
            Boolean veg, boolean clearVeg) {

        MenuItem.Details details() {
            String cleanDescription = description == null || description.isBlank() ? null : description.strip();
            return new MenuItem.Details(name.strip(), cleanDescription, pricePaise, position);
        }
    }

    // ---- categories ----

    @Transactional
    public MenuCategory createCategory(RestaurantId restaurantId, String name, int position) {
        restaurants.requireExists(restaurantId);
        String clean = name.strip();
        if (categories.nameTaken(restaurantId.value(), clean, NONE)) {
            throw CatalogErrors.categoryNameTaken();
        }
        MenuCategory category = saveCategory(new MenuCategory(restaurantId, clean, position, clock.instant()));
        menuVersions.increment(restaurantId);
        return category;
    }

    @Transactional(readOnly = true)
    public Page<MenuCategory> listCategories(RestaurantId restaurantId, Pageable pageable) {
        return categories.findLive(restaurantId.value(), pageable);
    }

    @Transactional
    public MenuCategory updateCategory(RestaurantId restaurantId, UUID categoryId, String name, int position) {
        MenuCategory category = findCategory(restaurantId, categoryId);
        String clean = name.strip();
        if (categories.nameTaken(restaurantId.value(), clean, categoryId)) {
            throw CatalogErrors.categoryNameTaken();
        }
        category.update(clean, position);
        saveCategory(category);
        menuVersions.increment(restaurantId);
        return category;
    }

    /** Only an empty category can be removed, so no item is ever left without a section. */
    @Transactional
    public void removeCategory(RestaurantId restaurantId, UUID categoryId) {
        MenuCategory category = findCategory(restaurantId, categoryId);
        if (items.categoryHasItems(restaurantId.value(), categoryId)) {
            throw CatalogErrors.categoryNotEmpty();
        }
        category.archive();
        menuVersions.increment(restaurantId);
    }

    // ---- items ----

    @Transactional
    public MenuItem createItem(RestaurantId restaurantId, ItemInput input, boolean available, Integer stock) {
        findCategory(restaurantId, input.categoryId());
        MenuItem.Details details = input.details();
        if (items.nameTaken(restaurantId.value(), details.name(), NONE)) {
            throw CatalogErrors.itemNameTaken();
        }
        MenuItem created = new MenuItem(restaurantId, input.categoryId(), details, available, stock, clock.instant());
        created.setVeg(input.veg(), clock.instant());
        MenuItem item = saveItem(created);
        menuVersions.increment(restaurantId);
        return item;
    }

    @Transactional(readOnly = true)
    public Page<MenuItem> listItems(RestaurantId restaurantId, UUID categoryId, Pageable pageable) {
        return items.findLive(restaurantId.value(), categoryId, pageable);
    }

    @Transactional(readOnly = true)
    public MenuItem getItem(RestaurantId restaurantId, UUID itemId) {
        return items.findLive(itemId, restaurantId.value()).orElseThrow(CatalogErrors::itemNotFound);
    }

    @Transactional
    public MenuItem updateItem(RestaurantId restaurantId, UUID itemId, ItemInput input) {
        MenuItem item = lockItem(restaurantId, itemId);
        findCategory(restaurantId, input.categoryId());
        MenuItem.Details details = input.details();
        if (items.nameTaken(restaurantId.value(), details.name(), itemId)) {
            throw CatalogErrors.itemNameTaken();
        }
        item.apply(input.categoryId(), details, clock.instant());
        if (input.clearVeg()) {
            item.setVeg(null, clock.instant());
        } else if (input.veg() != null) {
            item.setVeg(input.veg(), clock.instant());
        }
        saveItem(item);
        menuVersions.increment(restaurantId);
        return item;
    }

    /**
     * What the owner's dish form saves: the details, the on/off switch and, when the owner changed it, the stock
     * level ({@code null} stops tracking it).
     *
     * @param updateStock false leaves the stock as it is, so portions reserved while the form was open are kept
     */
    public record StockUpdate(boolean updateStock, Integer stock) {

        public static final StockUpdate KEEP = new StockUpdate(false, null);
    }

    /**
     * Saves a whole dish in one transaction (DR-044): details, type, availability and stock are all saved, or
     * none is. One {@code ItemAvailabilityChanged} is recorded if, and only if, the dish's orderability differs
     * between the start and the end of the change: MANUAL when the owner flipped the switch, otherwise
     * SOLD_OUT or RESTOCKED from the stock.
     */
    @Transactional
    public MenuItem saveDish(RestaurantId restaurantId, UUID itemId, ItemInput input, boolean available,
            StockUpdate stock) {
        MenuItem item = lockItem(restaurantId, itemId);
        findCategory(restaurantId, input.categoryId());
        MenuItem.Details details = input.details();
        if (items.nameTaken(restaurantId.value(), details.name(), itemId)) {
            throw CatalogErrors.itemNameTaken();
        }
        boolean orderableBefore = item.orderable();
        boolean switchedBefore = item.available();
        item.apply(input.categoryId(), details, clock.instant());
        if (input.clearVeg()) {
            item.setVeg(null, clock.instant());
        } else if (input.veg() != null) {
            item.setVeg(input.veg(), clock.instant());
        }
        item.setAvailable(available, clock.instant());
        saveItem(item); // flushed before the stock is written with SQL and the entity refreshed
        if (stock.updateStock()) {
            stockLevels.writeStock(restaurantId, item, stock.stock());
        }
        boolean orderableAfter = item.orderable();
        Reason reason = switchedBefore != available ? Reason.MANUAL
                : orderableAfter ? Reason.RESTOCKED : Reason.SOLD_OUT;
        availability.record(restaurantId, item.id(), item.name(), orderableBefore, orderableAfter, reason);
        menuVersions.increment(restaurantId);
        return item;
    }

    /** The owner's on/off switch ("not serving this today"), independent of stock. */
    @Transactional
    public MenuItem setAvailable(RestaurantId restaurantId, UUID itemId, boolean available) {
        MenuItem item = lockItem(restaurantId, itemId);
        boolean before = item.orderable();
        item.setAvailable(available, clock.instant());
        availability.record(restaurantId, item.id(), item.name(), before, item.orderable(), Reason.MANUAL);
        menuVersions.increment(restaurantId);
        return item;
    }

    /** Removed items are archived: orders that reference them keep making sense. */
    @Transactional
    public void removeItem(RestaurantId restaurantId, UUID itemId) {
        MenuItem item = lockItem(restaurantId, itemId);
        boolean before = item.orderable();
        item.archive(clock.instant());
        availability.record(restaurantId, item.id(), item.name(), before, false, Reason.REMOVED);
        menuVersions.increment(restaurantId);
    }

    private MenuCategory findCategory(RestaurantId restaurantId, UUID categoryId) {
        return categories.findLive(categoryId, restaurantId.value()).orElseThrow(CatalogErrors::categoryNotFound);
    }

    private MenuItem lockItem(RestaurantId restaurantId, UUID itemId) {
        return items.findLiveForUpdate(itemId, restaurantId.value()).orElseThrow(CatalogErrors::itemNotFound);
    }

    private MenuCategory saveCategory(MenuCategory category) {
        try {
            return categories.saveAndFlush(category);
        } catch (DataIntegrityViolationException e) {
            throw CatalogErrors.categoryNameTaken(); // lost a race with a concurrent save of the same name
        }
    }

    private MenuItem saveItem(MenuItem item) {
        try {
            return items.saveAndFlush(item);
        } catch (DataIntegrityViolationException e) {
            throw CatalogErrors.itemNameTaken();
        }
    }
}
