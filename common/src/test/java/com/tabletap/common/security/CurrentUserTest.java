package com.tabletap.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import com.tabletap.common.error.ApiException;

class CurrentUserTest {

    private final UUID subject = UUID.randomUUID();
    private final UUID restaurant = UUID.randomUUID();

    private Jwt.Builder jwt() {
        return Jwt.withTokenValue("t").header("alg", "RS256").issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60)).subject(subject.toString()).jti("jti-1")
                .claim(TokenClaims.RESTAURANT_ID, restaurant.toString());
    }

    @Test
    void staffTokenGivesSubjectRestaurantAndRole() {
        AuthenticatedUser user = CurrentUser.fromJwt(jwt().claim(TokenClaims.ROLES, List.of("WAITER")).build());

        assertThat(user.subjectId()).isEqualTo(subject);
        assertThat(user.restaurantId().value()).isEqualTo(restaurant);
        assertThat(user.role()).isEqualTo(Role.WAITER);
        assertThat(user.tableId()).isEmpty();
    }

    @Test
    void dinerTokenCarriesItsTable() {
        UUID table = UUID.randomUUID();
        AuthenticatedUser user = CurrentUser.fromJwt(jwt().claim(TokenClaims.ROLES, List.of("DINER"))
                .claim(TokenClaims.TABLE_ID, table.toString()).claim(TokenClaims.TABLE_GENERATION, 3).build());

        assertThat(user.tableId()).contains(table);
        assertThat(user.tableGeneration()).contains(3L);
        assertThat(user.tokenId()).isEqualTo("jti-1");
        assertThat(user.isStaff()).isFalse();
    }

    @Test
    void tokensMissingClaimsOrWithOddRolesAreRejected() {
        assertThatThrownBy(() -> CurrentUser.fromJwt(jwt().claim(TokenClaims.ROLES, List.of("DINER")).build()))
                .as("diner without table").isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> CurrentUser.fromJwt(jwt().claim(TokenClaims.ROLES, List.of("DINER"))
                .claim(TokenClaims.TABLE_ID, UUID.randomUUID().toString()).build()))
                .as("diner without table generation").isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> CurrentUser.fromJwt(jwt().claim(TokenClaims.ROLES, List.of("OWNER", "WAITER")).build()))
                .as("two roles").isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> CurrentUser.fromJwt(jwt().claim(TokenClaims.ROLES, List.of("ADMIN")).build()))
                .as("unknown role").isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> CurrentUser.fromJwt(Jwt.withTokenValue("t").header("alg", "RS256")
                .subject(subject.toString()).claim(TokenClaims.ROLES, List.of("OWNER")).build()))
                .as("no restaurant").isInstanceOf(ApiException.class);
    }
}
