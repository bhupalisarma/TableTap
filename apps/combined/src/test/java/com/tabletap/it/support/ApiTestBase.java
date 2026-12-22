package com.tabletap.it.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

/** Base for HTTP integration tests, with helpers that create owners, staff and diners through the API. */
@AppIntegrationTest
public abstract class ApiTestBase {

    protected static final String PASSWORD = "correct-horse-battery";

    @LocalServerPort
    protected int port;

    @Autowired
    protected JsonMapper json;

    @Autowired
    protected RecordingEmailSender emails;

    @Autowired
    protected StubTableDirectory tables;

    @Autowired
    protected JdbcTemplate jdbc;

    protected TestApi api;

    /** A signed-in staff member. */
    public record Staff(String email, UUID userId, RestaurantId restaurantId, String accessToken, String refreshToken) {
    }

    @BeforeEach
    void setUpApi() {
        api = new TestApi(port, json);
    }

    protected static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    protected Staff signUpOwner() {
        String email = uniqueEmail("owner");
        TestApi.Response response = api.post("/api/v1/auth/signup", Map.of("email", email, "password", PASSWORD,
                "displayName", "Asha Owner", "restaurantName", "Spice Route"), null);
        assertThat(response.status()).as(response.body().toString()).isEqualTo(201);
        return toStaff(email, response);
    }

    /** Invites, reads the emailed link, accepts: the full path a real staff member takes. */
    protected Staff inviteAndAccept(Staff owner, String role) {
        String email = uniqueEmail(role.toLowerCase());
        TestApi.Response invited = api.post("/api/v1/staff/invitations", Map.of("email", email, "role", role),
                owner.accessToken());
        assertThat(invited.status()).as(invited.body().toString()).isEqualTo(201);
        String token = emails.awaitInvitationToken(email, 1);
        TestApi.Response accepted = api.post("/api/v1/auth/invitations/accept",
                Map.of("token", token, "password", PASSWORD, "displayName", "Ravi " + role), null);
        assertThat(accepted.status()).as(accepted.body().toString()).isEqualTo(201);
        return toStaff(email, accepted);
    }

    /** Requests and verifies a code; returns the diner access token. */
    protected String signInDiner(String tableToken, String email) {
        int before = emails.to(email).size();
        assertThat(api.post("/api/v1/diner/otp", Map.of("tableToken", tableToken, "email", email), null).status())
                .isEqualTo(202);
        String code = emails.awaitOtpCode(email, before + 1);
        TestApi.Response verified = api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", tableToken, "email", email, "code", code), null);
        assertThat(verified.status()).as(verified.body().toString()).isEqualTo(200);
        return verified.text("accessToken");
    }

    protected Staff toStaff(String email, TestApi.Response session) {
        var user = session.body().get("user");
        return new Staff(email, UUID.fromString(user.get("id").asString()),
                RestaurantId.of(UUID.fromString(user.get("restaurantId").asString())),
                session.text("accessToken"), session.text("refreshToken"));
    }
}
