package com.tabletap.catalog.internal.menu;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.internal.CatalogErrors;
import com.tabletap.catalog.internal.restaurant.MenuVersions;
import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.common.tenant.RestaurantId;

/**
 * The owner's stock levels. The item row is locked first, so reservations wait and the availability
 * before and after the change is exact. Stock itself is written with SQL: the entity maps it read-only.
 */
@Service
public class StockLevels {

    private final JdbcTemplate jdbc;
    private final MenuItemRepository items;
    private final EntityManager entityManager;
    private final MenuVersions menuVersions;
    private final AvailabilityChanges availability;
    private final Clock clock;

    StockLevels(JdbcTemplate jdbc, MenuItemRepository items, EntityManager entityManager, MenuVersions menuVersions,
            AvailabilityChanges availability, Clock clock) {
        this.jdbc = jdbc;
        this.items = items;
        this.entityManager = entityManager;
        this.menuVersions = menuVersions;
        this.availability = availability;
        this.clock = clock;
    }

    /** Sets the stock level, or stops tracking it with {@code null}. */
    @Transactional
    public MenuItem setStock(RestaurantId restaurantId, UUID itemId, Integer stock) {
        MenuItem item = lockItem(restaurantId, itemId);
        boolean before = item.orderable();
        jdbc.update("update catalog.menu_items set stock = ?, updated_at = ? where id = ? and restaurant_id = ?",
                stock, Timestamp.from(clock.instant()), itemId, restaurantId.value());
        return afterStockChange(restaurantId, item, before);
    }

    /**
     * Adds (or with a negative delta, removes) portions relative to the current level: unlike
     * {@link #setStock}, it cannot undo reservations made since the owner last looked.
     */
    @Transactional
    public MenuItem adjustStock(RestaurantId restaurantId, UUID itemId, int delta) {
        MenuItem item = lockItem(restaurantId, itemId);
        if (item.stock() == null) {
            throw CatalogErrors.stockNotTracked();
        }
        if ((long) item.stock() + delta < 0) {
            throw CatalogErrors.stockWouldGoNegative();
        }
        boolean before = item.orderable();
        jdbc.update("update catalog.menu_items set stock = stock + ?, updated_at = ? where id = ? and restaurant_id = ?",
                delta, Timestamp.from(clock.instant()), itemId, restaurantId.value());
        return afterStockChange(restaurantId, item, before);
    }

    /**
     * Writes the stock level of an item the caller has already locked and flushed, without recording an
     * availability change: the caller compares availability before and after its whole change (DR-044).
     */
    void writeStock(RestaurantId restaurantId, MenuItem item, Integer stock) {
        jdbc.update("update catalog.menu_items set stock = ?, updated_at = ? where id = ? and restaurant_id = ?",
                stock, Timestamp.from(clock.instant()), item.id(), restaurantId.value());
        entityManager.refresh(item); // stock was changed with SQL; the entity maps it read-only
    }

    private MenuItem afterStockChange(RestaurantId restaurantId, MenuItem item, boolean before) {
        entityManager.refresh(item); // stock was changed with SQL; the entity maps it read-only
        boolean after = item.orderable();
        if (before != after) {
            availability.record(restaurantId, item.id(), item.name(), before, after,
                    after ? ItemAvailabilityChanged.Reason.RESTOCKED : ItemAvailabilityChanged.Reason.SOLD_OUT);
            menuVersions.increment(restaurantId);
        }
        return item;
    }

    private MenuItem lockItem(RestaurantId restaurantId, UUID itemId) {
        return items.findLiveForUpdate(itemId, restaurantId.value()).orElseThrow(CatalogErrors::itemNotFound);
    }
}
