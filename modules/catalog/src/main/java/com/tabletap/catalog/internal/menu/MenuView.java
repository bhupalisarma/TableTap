package com.tabletap.catalog.internal.menu;

import java.util.List;
import java.util.UUID;

/**
 * The menu as diners (and staff) see it: live categories in order, each with its items. Stock levels are
 * not shown, only whether an item can be ordered right now. Cached; must stay JSON-serialisable.
 */
public record MenuView(String restaurantName, long version, List<Category> categories) {

    public record Category(UUID id, String name, List<Item> items) {
    }

    /** @param veg vegetarian; null when the owner has not said */
    public record Item(UUID id, String name, String description, long pricePaise, boolean available, Boolean veg) {
    }
}
