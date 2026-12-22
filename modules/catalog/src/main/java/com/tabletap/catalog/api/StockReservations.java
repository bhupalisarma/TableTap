package com.tabletap.catalog.api;

import java.util.List;
import java.util.UUID;

import com.tabletap.common.tenant.RestaurantId;

/**
 * Reserves menu items for an order. Implemented by the catalog module; the ordering module calls it when
 * an order is placed (in microservices mode through an HTTP client implementing this same interface).
 *
 * <p>Reservation is all or nothing: every line is checked and every limited-stock item is decremented
 * with a conditional update, so concurrent orders can never oversell. Both operations are idempotent per
 * reservation ID, so a retried call never reserves or releases twice.
 */
public interface StockReservations {

    /**
     * Checks that every item exists, belongs to the restaurant and is orderable, and takes the quantities
     * out of limited stock. Repeating a successful call with the same reservation ID returns the original
     * result without reserving again. A rejected call reserves nothing and is not remembered.
     *
     * @param lines at least one line, quantities of at least 1; lines for the same item are added together
     * @return the reserved lines with the name and price to charge, or why the reservation was rejected
     */
    ReservationResult reserve(RestaurantId restaurantId, UUID reservationId, List<ReservationLine> lines);

    /**
     * Puts a reservation's limited stock back (order rejected or cancelled).
     *
     * @return true if this call released it; false if it was already released or is unknown
     */
    boolean release(RestaurantId restaurantId, UUID reservationId);
}
