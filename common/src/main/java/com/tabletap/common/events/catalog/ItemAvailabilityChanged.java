package com.tabletap.common.events.catalog;

import java.util.Objects;
import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * Whether diners can order a menu item changed. An item is orderable when the owner has it switched on,
 * it has not been removed from the menu, and (if its stock is tracked) at least one portion remains.
 * The restaurant ID is in the envelope.
 */
@EventType(name = "ItemAvailabilityChanged", version = 1)
public record ItemAvailabilityChanged(UUID itemId, String itemName, boolean available, Reason reason)
        implements DomainEvent {

    public enum Reason {
        /** The owner switched the item on or off. */
        MANUAL,
        /** The last portion was reserved. */
        SOLD_OUT,
        /** Stock went from zero to above zero (restock, or a cancelled order released it). */
        RESTOCKED,
        /** The item was removed from the menu. */
        REMOVED
    }

    public ItemAvailabilityChanged {
        Objects.requireNonNull(itemId, "itemId");
        Objects.requireNonNull(itemName, "itemName");
        Objects.requireNonNull(reason, "reason");
    }
}
