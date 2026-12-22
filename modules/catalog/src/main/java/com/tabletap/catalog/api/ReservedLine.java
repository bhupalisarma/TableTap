package com.tabletap.catalog.api;

import java.util.UUID;

/** A reserved line, with the item's name and price at the moment of reservation (what the order charges). */
public record ReservedLine(UUID itemId, String name, long unitPricePaise, int quantity) {
}
