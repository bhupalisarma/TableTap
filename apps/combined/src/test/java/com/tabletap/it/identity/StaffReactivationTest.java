package com.tabletap.it.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

/** Reactivating deactivated staff, and why re-inviting them is refused. */
class StaffReactivationTest extends ApiTestBase {

    private Staff owner;
    private Staff waiter;

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        waiter = inviteAndAccept(owner, "WAITER");
    }

    @Test
    void theOwnerCanReactivateAndThePersonSignsInWithTheirOldPassword() {
        deactivate(waiter);
        assertThat(login(waiter).status()).as("deactivated: cannot sign in").isEqualTo(401);

        TestApi.Response reactivated = reactivate(waiter, owner);

        assertThat(reactivated.status()).isEqualTo(200);
        assertThat(reactivated.body().get("active").asBoolean()).isTrue();
        assertThat(reactivated.body().get("id").asString()).as("same account").isEqualTo(waiter.userId().toString());
        assertThat(reactivated.body().get("email").asString()).isEqualTo(waiter.email());
        assertThat(reactivated.body().get("role").asString()).isEqualTo("WAITER");
        TestApi.Response signedIn = login(waiter);
        assertThat(signedIn.status()).as("signs in with the existing password").isEqualTo(200);
        assertThat(api.get("/api/v1/staff/me", signedIn.text("accessToken")).body().get("id").asString())
                .isEqualTo(waiter.userId().toString());
    }

    @Test
    void refreshTokensFromBeforeDeactivationStayRevoked() {
        deactivate(waiter);
        reactivate(waiter, owner);

        TestApi.Response refresh = api.post("/api/v1/auth/refresh", Map.of("refreshToken", waiter.refreshToken()), null);

        assertThat(refresh.status()).isEqualTo(401);
        assertThat(refresh.error()).isEqualTo("REFRESH_TOKEN_INVALID");
        String fresh = login(waiter).text("refreshToken");
        assertThat(api.post("/api/v1/auth/refresh", Map.of("refreshToken", fresh), null).status())
                .as("a fresh sign-in's refresh token works").isEqualTo(200);
    }

    @Test
    void onlyTheOwnerCanReactivate() {
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");
        Staff otherWaiter = inviteAndAccept(owner, "WAITER");
        deactivate(waiter);

        for (Staff caller : List.of(kitchen, otherWaiter)) {
            TestApi.Response response = reactivate(waiter, caller);
            assertThat(response.status()).as(caller.email()).isEqualTo(403);
            assertThat(response.error()).isEqualTo("FORBIDDEN");
        }
        assertThat(login(waiter).status()).as("still deactivated").isEqualTo(401);
    }

    @Test
    void anOwnerCannotReactivateAnotherRestaurantsStaff() {
        Staff ownerB = signUpOwner();
        Staff waiterB = inviteAndAccept(ownerB, "WAITER");
        deactivate(waiterB, ownerB);

        TestApi.Response response = reactivate(waiterB, owner);

        TestApi.Response deactivateResponse = api.post("/api/v1/staff/" + waiterB.userId() + "/deactivate", Map.of(),
                owner.accessToken());
        assertThat(response.status()).isEqualTo(404);
        assertThat(response.error()).as("the same not-found error as deactivate")
                .isEqualTo(deactivateResponse.error()).isEqualTo("STAFF_NOT_FOUND");
        assertThat(login(waiterB).status()).as("B's waiter is still deactivated").isEqualTo(401);
        assertThat(reactivate(new Staff(null, UUID.randomUUID(), null, null, null), owner).error())
                .as("an unknown ID looks the same").isEqualTo("STAFF_NOT_FOUND");
    }

    @Test
    void theOwnerAccountCannotBeTargeted() {
        TestApi.Response response = reactivate(owner, owner);

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.error()).isEqualTo("CANNOT_REACTIVATE");
    }

    @Test
    void reactivatingAnActiveMemberIsAConflict() {
        TestApi.Response response = reactivate(waiter, owner);

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.error()).isEqualTo("STAFF_ALREADY_ACTIVE");

        deactivate(waiter);
        assertThat(reactivate(waiter, owner).status()).isEqualTo(200);
        assertThat(reactivate(waiter, owner).error()).as("a second reactivation").isEqualTo("STAFF_ALREADY_ACTIVE");
    }

    @Test
    void invitingADeactivatedMembersEmailIsRefusedAtInviteTime() {
        deactivate(waiter);
        int emailsBefore = emails.to(waiter.email()).size();

        TestApi.Response invite = api.post("/api/v1/staff/invitations",
                Map.of("email", waiter.email().toUpperCase(), "role", "KITCHEN"), owner.accessToken());

        assertThat(invite.status()).isEqualTo(409);
        assertThat(invite.error()).isEqualTo("STAFF_DEACTIVATED");
        assertThat(invite.text("message")).contains("reactivate");
        assertThat(jdbc.queryForObject("select count(*) from identity.staff_invitations where email = ?",
                Integer.class, waiter.email())).as("only the original, accepted invitation").isEqualTo(1);
        assertThat(emails.to(waiter.email())).as("no invitation email was sent").hasSize(emailsBefore);
    }

    @Test
    void theStaffListShowsActiveAndDeactivatedMembers() {
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");
        deactivate(waiter);

        JsonNode list = api.get("/api/v1/staff", owner.accessToken()).body().get("items");

        Map<String, Boolean> activeById = new java.util.HashMap<>();
        list.forEach(s -> activeById.put(s.get("id").asString(), s.get("active").asBoolean()));
        assertThat(activeById).containsEntry(owner.userId().toString(), true)
                .containsEntry(kitchen.userId().toString(), true)
                .containsEntry(waiter.userId().toString(), false)
                .hasSize(3);

        reactivate(waiter, owner);
        List<Boolean> after = new ArrayList<>();
        api.get("/api/v1/staff", owner.accessToken()).body().get("items").forEach(s -> after.add(s.get("active").asBoolean()));
        assertThat(after).containsOnly(true).hasSize(3);
    }

    private void deactivate(Staff member) {
        deactivate(member, owner);
    }

    private void deactivate(Staff member, Staff by) {
        assertThat(api.post("/api/v1/staff/" + member.userId() + "/deactivate", Map.of(), by.accessToken()).status())
                .isEqualTo(200);
    }

    private TestApi.Response reactivate(Staff member, Staff by) {
        return api.post("/api/v1/staff/" + member.userId() + "/reactivate", Map.of(), by.accessToken());
    }

    private TestApi.Response login(Staff member) {
        return api.post("/api/v1/auth/login", Map.of("email", member.email(), "password", PASSWORD), null);
    }
}
