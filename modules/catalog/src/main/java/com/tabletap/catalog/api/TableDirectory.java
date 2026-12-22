package com.tabletap.catalog.api;

import java.util.Optional;

/**
 * Resolves the token printed in a table's QR code to the table it belongs to. Implemented by the catalog
 * module in Phase 2; in microservices mode other services reach it through an HTTP client implementing
 * this same interface.
 */
public interface TableDirectory {

    /** @return the table, or empty if the token is unknown or has been rotated away */
    Optional<TableRef> findByToken(String tableToken);
}
