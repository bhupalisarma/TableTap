package com.tabletap.common.security;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import com.tabletap.common.error.ApiException;
import com.tabletap.common.error.ErrorCodes;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.common.tenant.TenantContext;

/**
 * The authenticated caller of the current request, and therefore the tenant. Everything comes from the
 * validated JWT; nothing from request parameters.
 */
@Component
public class CurrentUser implements TenantContext {

    public AuthenticatedUser require() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHENTICATED,
                    "Authentication is required");
        }
        return fromJwt(token.getToken());
    }

    @Override
    public RestaurantId requireRestaurantId() {
        return require().restaurantId();
    }

    /** Parses and checks TableTap's claims; a token missing any of them is rejected outright. */
    public static AuthenticatedUser fromJwt(Jwt jwt) {
        try {
            UUID subject = UUID.fromString(jwt.getSubject());
            RestaurantId restaurant = RestaurantId.of(UUID.fromString(jwt.getClaimAsString(TokenClaims.RESTAURANT_ID)));
            List<String> roles = jwt.getClaimAsStringList(TokenClaims.ROLES);
            if (roles == null || roles.size() != 1) {
                throw new IllegalArgumentException("exactly one role expected");
            }
            Role role = Role.valueOf(roles.getFirst());
            Optional<UUID> table = Optional.ofNullable(jwt.getClaimAsString(TokenClaims.TABLE_ID)).map(UUID::fromString);
            Optional<Long> generation = Optional.ofNullable(jwt.getClaimAsString(TokenClaims.TABLE_GENERATION))
                    .map(Long::valueOf);
            if (role == Role.DINER && (table.isEmpty() || generation.isEmpty())) {
                throw new IllegalArgumentException("diner token without table");
            }
            String tokenId = jwt.getId();
            if (tokenId == null || tokenId.isBlank()) {
                throw new IllegalArgumentException("token without jti");
            }
            return new AuthenticatedUser(subject, restaurant, role, table, generation, tokenId);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHENTICATED,
                    "Access token is not valid");
        }
    }
}
