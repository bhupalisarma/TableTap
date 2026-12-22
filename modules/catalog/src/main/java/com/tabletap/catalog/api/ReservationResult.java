package com.tabletap.catalog.api;

import java.util.List;
import java.util.UUID;

/** Outcome of {@link StockReservations#reserve}. */
public sealed interface ReservationResult {

    record Reserved(UUID reservationId, List<ReservedLine> lines) implements ReservationResult {

        public Reserved {
            lines = List.copyOf(lines);
        }
    }

    /**
     * @param itemIds the items that caused the rejection (empty for {@link Reason#ALREADY_RELEASED})
     */
    record Rejected(Reason reason, List<UUID> itemIds) implements ReservationResult {

        public Rejected {
            itemIds = List.copyOf(itemIds);
        }
    }

    enum Reason {
        /** An item does not exist in this restaurant, was removed, or is switched off. */
        ITEM_UNAVAILABLE,
        /** Not enough portions remain of a limited-stock item. */
        INSUFFICIENT_STOCK,
        /** This reservation ID was used before and has since been released. */
        ALREADY_RELEASED
    }
}
