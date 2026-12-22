package com.tabletap.catalog.api;

import java.util.Optional;
import java.util.UUID;

import com.tabletap.common.tenant.RestaurantId;

/**
 * Resolves the token printed in a table's QR code to the table it belongs to. Implemented by the catalog
 * module; in microservices mode other services reach it through an HTTP client implementing this same
 * interface.
 */
public interface TableDirectory {

    /** @return the table, or empty if the token is unknown, was rotated away, or its table was removed */
    Optional<TableRef> findByToken(String tableToken);

    /** @return the restaurant's table, or empty if it does not exist there or was removed */
    Optional<TableRef> findById(RestaurantId restaurantId, UUID tableId);
}
