package com.tabletap.ordering.internal.session;

import java.util.UUID;

import com.tabletap.common.tenant.RestaurantId;

/**
 * A diner's verified place at a table session: their token joined this session, the table's QR token
 * has not been rotated since they signed in, and (when required) the session is still open.
 */
public record DinerSeat(RestaurantId restaurantId, UUID sessionDinerId, UUID dinerId, TableSession session) {
}
