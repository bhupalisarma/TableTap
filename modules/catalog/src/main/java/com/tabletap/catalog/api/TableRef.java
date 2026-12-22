package com.tabletap.catalog.api;

import java.util.Objects;
import java.util.UUID;

import com.tabletap.common.tenant.RestaurantId;

/** A table, as other modules see it. */
public record TableRef(RestaurantId restaurantId, UUID tableId, String label) {

    public TableRef {
        Objects.requireNonNull(restaurantId, "restaurantId");
        Objects.requireNonNull(tableId, "tableId");
        Objects.requireNonNull(label, "label");
    }
}
