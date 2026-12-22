package com.tabletap.catalog.api;

import java.util.Objects;
import java.util.UUID;

import com.tabletap.common.tenant.RestaurantId;

/**
 * A table, as other modules see it.
 *
 * @param tokenGeneration generation of the table's current QR token: 1, then +1 per rotation. Diner
 *                        tokens record it, and are only honoured while it is still current.
 */
public record TableRef(RestaurantId restaurantId, UUID tableId, String label, long tokenGeneration) {

    public TableRef {
        Objects.requireNonNull(restaurantId, "restaurantId");
        Objects.requireNonNull(tableId, "tableId");
        Objects.requireNonNull(label, "label");
    }
}
