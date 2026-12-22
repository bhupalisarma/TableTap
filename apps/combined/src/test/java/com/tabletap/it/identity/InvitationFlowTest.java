package com.tabletap.it.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

class InvitationFlowTest extends ApiTestBase {

    @Test
    void invitedWaiterAcceptsAndSignsInWithTheirRole() {
        Staff owner = signUpOwner();

        Staff waiter = inviteAndAccept(owner, "WAITER");

        TestApi.Response me = api.get("/api/v1/staff/me", waiter.accessToken());
        assertThat(me.text("role")).isEqualTo("WAITER");
        assertThat(waiter.restaurantId()).isEqualTo(owner.restaurantId());
        TestApi.Response login = api.post("/api/v1/auth/login", Map.of("email", waiter.email(), "password", PASSWORD), null);
        assertThat(login.status()).isEqualTo(200);
    }

    @Test
    void invitationEmailLinksToTheFrontendWithTheTokenInTheFragment() {
        Staff owner = signUpOwner();
        String email = uniqueEmail("kitchen");

        api.post("/api/v1/staff/invitations", Map.of("email", email, "role", "KITCHEN"), owner.accessToken());

        var mail = emails.awaitEmail(email, 1);
        assertThat(mail.body()).contains("Asha Owner").contains("Kitchen").contains("http://localhost:5173/invite#");
    }

    @Test
    void previewShowsWhoTheInvitationIsFor() {
        Staff owner = signUpOwner();
        String email = uniqueEmail("kitchen");
        api.post("/api/v1/staff/invitations", Map.of("email", email, "role", "KITCHEN"), owner.accessToken());
        String token = emails.awaitInvitationToken(email, 1);

        TestApi.Response preview = api.post("/api/v1/auth/invitations/preview", Map.of("token", token), null);

        assertThat(preview.status()).isEqualTo(200);
        assertThat(preview.text("email")).isEqualTo(email);
        assertThat(preview.text("role")).isEqualTo("KITCHEN");
    }

    @Test
    void anInvitationCanBeAcceptedOnlyOnce() {
        Staff owner = signUpOwner();
        String email = uniqueEmail("waiter");
        api.post("/api/v1/staff/invitations", Map.of("email", email, "role", "WAITER"), owner.accessToken());
        String token = emails.awaitInvitationToken(email, 1);
        Map<String, String> accept = Map.of("token", token, "password", PASSWORD, "displayName", "W");

        assertThat(api.post("/api/v1/auth/invitations/accept", accept, null).status()).isEqualTo(201);
        TestApi.Response again = api.post("/api/v1/auth/invitations/accept", accept, null);
        assertThat(again.status()).isEqualTo(404);
        assertThat(again.error()).isEqualTo("INVITATION_INVALID");
    }

    @Test
    void reinvitingReplacesThePendingInvitation() {
        Staff owner = signUpOwner();
        String email = uniqueEmail("waiter");
        api.post("/api/v1/staff/invitations", Map.of("email", email, "role", "WAITER"), owner.accessToken());
        String first = emails.awaitInvitationToken(email, 1);
        api.post("/api/v1/staff/invitations", Map.of("email", email, "role", "KITCHEN"), owner.accessToken());
        String second = emails.awaitInvitationToken(email, 2);

        assertThat(api.post("/api/v1/auth/invitations/preview", Map.of("token", first), null).status()).isEqualTo(404);
        TestApi.Response accepted = api.post("/api/v1/auth/invitations/accept",
                Map.of("token", second, "password", PASSWORD, "displayName", "K"), null);
        assertThat(accepted.body().get("user").get("role").asString()).isEqualTo("KITCHEN");
    }

    @Test
    void revokedInvitationsCannotBeAccepted() {
        Staff owner = signUpOwner();
        String email = uniqueEmail("waiter");
        String id = api.post("/api/v1/staff/invitations", Map.of("email", email, "role", "WAITER"), owner.accessToken())
                .text("id");
        String token = emails.awaitInvitationToken(email, 1);

        assertThat(api.delete("/api/v1/staff/invitations/" + id, owner.accessToken()).status()).isEqualTo(204);

        assertThat(api.post("/api/v1/auth/invitations/accept",
                Map.of("token", token, "password", PASSWORD, "displayName", "W"), null).status()).isEqualTo(404);
        TestApi.Response list = api.get("/api/v1/staff/invitations", owner.accessToken());
        assertThat(list.body().get("items").get(0).get("status").asString()).isEqualTo("REVOKED");
    }

    @Test
    void onlyOwnersManageStaff() {
        Staff owner = signUpOwner();
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");

        TestApi.Response invite = api.post("/api/v1/staff/invitations",
                Map.of("email", uniqueEmail("x"), "role", "WAITER"), kitchen.accessToken());
        assertThat(invite.status()).isEqualTo(403);
        assertThat(invite.error()).isEqualTo("FORBIDDEN");
        assertThat(api.get("/api/v1/staff", kitchen.accessToken()).status()).isEqualTo(403);
        assertThat(api.post("/api/v1/staff/" + owner.userId() + "/deactivate", Map.of(), kitchen.accessToken()).status())
                .isEqualTo(403);
    }

    @Test
    void ownersCannotBeInvitedOrDeactivated() {
        Staff owner = signUpOwner();

        TestApi.Response inviteOwner = api.post("/api/v1/staff/invitations",
                Map.of("email", uniqueEmail("o"), "role", "OWNER"), owner.accessToken());
        assertThat(inviteOwner.status()).isEqualTo(400);
        assertThat(inviteOwner.error()).isEqualTo("INVALID_ROLE");

        TestApi.Response deactivateSelf = api.post("/api/v1/staff/" + owner.userId() + "/deactivate", Map.of(),
                owner.accessToken());
        assertThat(deactivateSelf.status()).isEqualTo(409);
        assertThat(deactivateSelf.error()).isEqualTo("CANNOT_DEACTIVATE");
    }

    @Test
    void deactivatedStaffCanNoLongerLogInOrRefresh() {
        Staff owner = signUpOwner();
        Staff waiter = inviteAndAccept(owner, "WAITER");

        TestApi.Response deactivated = api.post("/api/v1/staff/" + waiter.userId() + "/deactivate", Map.of(),
                owner.accessToken());
        assertThat(deactivated.status()).isEqualTo(200);
        assertThat(deactivated.body().get("active").asBoolean()).isFalse();

        assertThat(api.post("/api/v1/auth/login", Map.of("email", waiter.email(), "password", PASSWORD), null).status())
                .isEqualTo(401);
        assertThat(api.post("/api/v1/auth/refresh", Map.of("refreshToken", waiter.refreshToken()), null).status())
                .isEqualTo(401);
        assertThat(api.get("/api/v1/staff/me", waiter.accessToken()).status()).isEqualTo(404);
    }

    @Test
    void someoneAlreadyOnStaffCannotBeInvitedAgain() {
        Staff owner = signUpOwner();
        Staff waiter = inviteAndAccept(owner, "WAITER");

        TestApi.Response response = api.post("/api/v1/staff/invitations",
                Map.of("email", waiter.email(), "role", "KITCHEN"), owner.accessToken());

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.error()).isEqualTo("ALREADY_STAFF");
    }

    @Test
    void staffListIsPaginated() {
        Staff owner = signUpOwner();
        inviteAndAccept(owner, "WAITER");
        inviteAndAccept(owner, "KITCHEN");

        TestApi.Response page = api.get("/api/v1/staff?page=0&size=2", owner.accessToken());

        assertThat(page.body().get("items").size()).isEqualTo(2);
        assertThat(page.body().get("totalItems").asLong()).isEqualTo(3);
        assertThat(page.body().get("totalPages").asInt()).isEqualTo(2);
        assertThat(page.body().get("items").get(0).get("role").asString()).isEqualTo("OWNER");
    }
}
