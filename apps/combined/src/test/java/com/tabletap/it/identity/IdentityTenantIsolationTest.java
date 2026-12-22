package com.tabletap.it.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

/** One restaurant's staff can neither see nor change another restaurant's identity data. */
class IdentityTenantIsolationTest extends ApiTestBase {

    @Test
    void staffListsOnlyContainTheCallersRestaurant() {
        Staff ownerA = signUpOwner();
        Staff ownerB = signUpOwner();
        Staff waiterB = inviteAndAccept(ownerB, "WAITER");

        TestApi.Response listA = api.get("/api/v1/staff?size=100", ownerA.accessToken());

        assertThat(listA.body().get("totalItems").asLong()).isEqualTo(1);
        assertThat(listA.body().toString()).doesNotContain(waiterB.email()).doesNotContain(ownerB.email());
    }

    @Test
    void cannotDeactivateAnotherRestaurantsStaff() {
        Staff ownerA = signUpOwner();
        Staff ownerB = signUpOwner();
        Staff waiterB = inviteAndAccept(ownerB, "WAITER");

        TestApi.Response response = api.post("/api/v1/staff/" + waiterB.userId() + "/deactivate", Map.of(),
                ownerA.accessToken());

        assertThat(response.status()).isEqualTo(404);
        assertThat(api.post("/api/v1/auth/login", Map.of("email", waiterB.email(), "password", PASSWORD), null).status())
                .as("B's waiter is unaffected").isEqualTo(200);
    }

    @Test
    void cannotSeeOrRevokeAnotherRestaurantsInvitations() {
        Staff ownerA = signUpOwner();
        Staff ownerB = signUpOwner();
        String emailB = uniqueEmail("invitee");
        String invitationB = api.post("/api/v1/staff/invitations", Map.of("email", emailB, "role", "WAITER"),
                ownerB.accessToken()).text("id");

        assertThat(api.get("/api/v1/staff/invitations", ownerA.accessToken()).body().toString()).doesNotContain(emailB);
        assertThat(api.delete("/api/v1/staff/invitations/" + invitationB, ownerA.accessToken()).status()).isEqualTo(404);
        assertThat(api.get("/api/v1/staff/invitations", ownerB.accessToken()).body().get("items").get(0)
                .get("status").asString()).isEqualTo("PENDING");
    }

    @Test
    void theRestaurantComesFromTheTokenNotFromTheRequest() {
        Staff ownerA = signUpOwner();
        Staff ownerB = signUpOwner();

        TestApi.Response response = api.get("/api/v1/staff?restaurantId=" + ownerB.restaurantId(), ownerA.accessToken());

        assertThat(response.body().toString()).doesNotContain(ownerB.email()).contains(ownerA.email());
    }

    @Test
    void staffInvitedByOneRestaurantJoinOnlyThatRestaurant() {
        Staff ownerA = signUpOwner();
        signUpOwner();

        Staff waiterA = inviteAndAccept(ownerA, "WAITER");

        assertThat(waiterA.restaurantId()).isEqualTo(ownerA.restaurantId());
    }
}
