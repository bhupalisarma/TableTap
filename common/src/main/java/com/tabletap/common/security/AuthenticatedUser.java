package com.tabletap.common.security;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.tabletap.common.tenant.RestaurantId;

/**
 * The verified caller, built only from a validated access token.
 *
 * @param subjectId       staff user ID, or diner identity ID
 * @param tableId         present for diners only
 * @param tableGeneration present for diners only: the table's QR token generation at sign-in
 * @param tokenId         the access token's unique ID ({@code jti})
 */
public record AuthenticatedUser(UUID subjectId, RestaurantId restaurantId, Role role, Optional<UUID> tableId,
        Optional<Long> tableGeneration, String tokenId) {

    public AuthenticatedUser {
        Objects.requireNonNull(subjectId, "subjectId");
        Objects.requireNonNull(restaurantId, "restaurantId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(tableId, "tableId");
        Objects.requireNonNull(tableGeneration, "tableGeneration");
        Objects.requireNonNull(tokenId, "tokenId");
    }

    public boolean isStaff() {
        return role.isStaff();
    }
}
