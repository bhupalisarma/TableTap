package com.tabletap.catalog.internal.table;

import java.time.Clock;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.internal.CatalogErrors;
import com.tabletap.catalog.internal.restaurant.RestaurantService;
import com.tabletap.common.tenant.RestaurantId;

/** Tables and their QR tokens. Every method takes the caller's restaurant, from their token. */
@Service
public class TableService {

    private static final UUID NONE = new UUID(0, 0);

    private final DiningTableRepository tables;
    private final RestaurantService restaurants;
    private final Clock clock;

    TableService(DiningTableRepository tables, RestaurantService restaurants, Clock clock) {
        this.tables = tables;
        this.restaurants = restaurants;
        this.clock = clock;
    }

    @Transactional
    public DiningTable create(RestaurantId restaurantId, String label) {
        restaurants.requireExists(restaurantId);
        String clean = label.strip();
        if (tables.labelTaken(restaurantId.value(), clean, NONE)) {
            throw CatalogErrors.tableLabelTaken();
        }
        try {
            return tables.saveAndFlush(new DiningTable(restaurantId, clean, TableTokens.generate(), clock.instant()));
        } catch (DataIntegrityViolationException e) {
            throw CatalogErrors.tableLabelTaken(); // lost a race with a concurrent create of the same label
        }
    }

    @Transactional(readOnly = true)
    public Page<DiningTable> list(RestaurantId restaurantId, Pageable pageable) {
        return tables.findByRestaurantIdAndActiveTrue(restaurantId.value(), pageable);
    }

    @Transactional(readOnly = true)
    public DiningTable get(RestaurantId restaurantId, UUID tableId) {
        return find(restaurantId, tableId);
    }

    @Transactional
    public DiningTable relabel(RestaurantId restaurantId, UUID tableId, String label) {
        DiningTable table = find(restaurantId, tableId);
        String clean = label.strip();
        if (tables.labelTaken(restaurantId.value(), clean, tableId)) {
            throw CatalogErrors.tableLabelTaken();
        }
        table.relabel(clean);
        try {
            return tables.saveAndFlush(table);
        } catch (DataIntegrityViolationException e) {
            throw CatalogErrors.tableLabelTaken();
        }
    }

    @Transactional
    public DiningTable rotateToken(RestaurantId restaurantId, UUID tableId) {
        DiningTable table = find(restaurantId, tableId);
        table.rotateToken(TableTokens.generate(), clock.instant());
        return table;
    }

    @Transactional
    public void remove(RestaurantId restaurantId, UUID tableId) {
        find(restaurantId, tableId).deactivate();
    }

    private DiningTable find(RestaurantId restaurantId, UUID tableId) {
        return tables.findByIdAndRestaurantIdAndActiveTrue(tableId, restaurantId.value())
                .orElseThrow(CatalogErrors::tableNotFound);
    }
}
