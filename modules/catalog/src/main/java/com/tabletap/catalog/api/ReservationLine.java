package com.tabletap.catalog.api;

import java.util.Objects;
import java.util.UUID;

/** One item and how many portions of it to reserve. */
public record ReservationLine(UUID itemId, int quantity) {

    public ReservationLine {
        Objects.requireNonNull(itemId, "itemId");
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity must be at least 1");
        }
    }
}
