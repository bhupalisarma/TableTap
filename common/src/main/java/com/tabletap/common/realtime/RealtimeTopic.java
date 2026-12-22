package com.tabletap.common.realtime;

import java.util.Objects;
import java.util.UUID;

import com.tabletap.common.tenant.RestaurantId;

/**
 * Where a realtime message goes. Always scoped to one restaurant; subscriptions are authorised against
 * the same scope (Phase 4).
 *
 * @param destination STOMP destination, e.g. {@code /topic/restaurants/{id}/kitchen}
 */
public record RealtimeTopic(RestaurantId restaurantId, String destination) {

    public RealtimeTopic {
        Objects.requireNonNull(restaurantId, "restaurantId");
        Objects.requireNonNull(destination, "destination");
    }

    public static RealtimeTopic kitchen(RestaurantId restaurantId) {
        return new RealtimeTopic(restaurantId, base(restaurantId) + "/kitchen");
    }

    public static RealtimeTopic waiters(RestaurantId restaurantId) {
        return new RealtimeTopic(restaurantId, base(restaurantId) + "/waiters");
    }

    public static RealtimeTopic table(RestaurantId restaurantId, UUID tableId) {
        Objects.requireNonNull(tableId, "tableId");
        return new RealtimeTopic(restaurantId, base(restaurantId) + "/tables/" + tableId);
    }

    /** Restaurant-wide menu changes (availability): anyone at the restaurant may listen. */
    public static RealtimeTopic menu(RestaurantId restaurantId) {
        return new RealtimeTopic(restaurantId, base(restaurantId) + "/menu");
    }

    private static String base(RestaurantId restaurantId) {
        return "/topic/restaurants/" + restaurantId.value();
    }
}
