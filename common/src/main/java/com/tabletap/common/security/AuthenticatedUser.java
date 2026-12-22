package com.tabletap.common.security;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.tabletap.common.tenant.RestaurantId;

/**
 * The verified caller, built only from a validated access token.
 *
 * @param subjectId staff user ID, or diner identity ID
 * @param tableId   present for diners only
 */
public record AuthenticatedUser(UUID subjectId, RestaurantId restaurantId, Role role, Optional<UUID> tableId) {

    public AuthenticatedUser {
        Objects.requireNonNull(subjectId, "subjectId");
        Objects.requireNonNull(restaurantId, "restaurantId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(tableId, "tableId");
    }

    public boolean isStaff() {
        return role.isStaff();
    }
}
