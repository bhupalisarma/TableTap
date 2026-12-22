package com.tabletap.it.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.RecordingEventHandler;
import com.tabletap.it.support.TestApi;

class StaffAuthFlowTest extends ApiTestBase {

    @Autowired
    RecordingEventHandler<RestaurantRegistered> restaurantRegistered;

    @Test
    void ownerSignsUpAndGetsATenantScopedSession() {
        Staff owner = signUpOwner();

        TestApi.Response me = api.get("/api/v1/staff/me", owner.accessToken());

        assertThat(me.status()).isEqualTo(200);
        assertThat(me.text("email")).isEqualTo(owner.email());
        assertThat(me.text("role")).isEqualTo("OWNER");
        assertThat(me.text("restaurantId")).isEqualTo(owner.restaurantId().toString());
    }

    @Test
    void signUpAnnouncesTheRestaurantThroughTheOutbox() {
        Staff owner = signUpOwner();

        await().atMost(Duration.ofSeconds(10)).until(() -> restaurantRegistered.received().stream()
                .anyMatch(e -> e.restaurantId().equals(owner.restaurantId().value())));
        var event = restaurantRegistered.received().stream()
                .filter(e -> e.restaurantId().equals(owner.restaurantId().value())).findFirst().orElseThrow();
        assertThat(event.payload().restaurantName()).isEqualTo("Spice Route");
        assertThat(event.payload().ownerUserId()).isEqualTo(owner.userId());
        assertThat(jdbc.queryForObject("select published_at is not null from identity.outbox_events where event_id = ?",
                Boolean.class, event.eventId())).isTrue();
    }

    @Test
    void emailsAreCaseInsensitiveAndUnique() {
        Staff owner = signUpOwner();

        TestApi.Response again = api.post("/api/v1/auth/signup", Map.of("email", owner.email().toUpperCase(),
                "password", PASSWORD, "displayName", "X", "restaurantName", "Y"), null);
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.error()).isEqualTo("EMAIL_TAKEN");

        TestApi.Response login = api.post("/api/v1/auth/login",
                Map.of("email", owner.email().toUpperCase(), "password", PASSWORD), null);
        assertThat(login.status()).isEqualTo(200);
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSameAnswer() {
        Staff owner = signUpOwner();

        TestApi.Response wrongPassword = api.post("/api/v1/auth/login",
                Map.of("email", owner.email(), "password", "not-the-password"), null);
        TestApi.Response unknownEmail = api.post("/api/v1/auth/login",
                Map.of("email", uniqueEmail("nobody"), "password", PASSWORD), null);

        assertThat(wrongPassword.status()).isEqualTo(401);
        assertThat(unknownEmail.status()).isEqualTo(401);
        assertThat(wrongPassword.body().get("message")).isEqualTo(unknownEmail.body().get("message"));
        assertThat(wrongPassword.error()).isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void weakPasswordsAndBadEmailsAreRejected() {
        TestApi.Response response = api.post("/api/v1/auth/signup", Map.of("email", "not-an-email",
                "password", "short", "displayName", "A", "restaurantName", "B"), null);

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.error()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.text("message")).contains("email:").contains("password:");
    }

    @Test
    void refreshRotatesAndTheOldTokenStopsWorking() {
        Staff owner = signUpOwner();

        TestApi.Response first = api.post("/api/v1/auth/refresh", Map.of("refreshToken", owner.refreshToken()), null);
        assertThat(first.status()).isEqualTo(200);
        String rotated = first.text("refreshToken");
        assertThat(rotated).isNotEqualTo(owner.refreshToken());
        assertThat(api.get("/api/v1/staff/me", first.text("accessToken")).status()).isEqualTo(200);

        TestApi.Response replay = api.post("/api/v1/auth/refresh", Map.of("refreshToken", owner.refreshToken()), null);
        assertThat(replay.status()).isEqualTo(401);
        assertThat(replay.error()).isEqualTo("REFRESH_TOKEN_INVALID");
    }

    @Test
    void reusingARotatedTokenRevokesTheWholeFamily() {
        Staff owner = signUpOwner();
        String rotated = api.post("/api/v1/auth/refresh", Map.of("refreshToken", owner.refreshToken()), null)
                .text("refreshToken");

        // An attacker replays the stolen original...
        assertThat(api.post("/api/v1/auth/refresh", Map.of("refreshToken", owner.refreshToken()), null).status())
                .isEqualTo(401);

        // ...so the legitimate, newer token is revoked too.
        assertThat(api.post("/api/v1/auth/refresh", Map.of("refreshToken", rotated), null).status()).isEqualTo(401);
    }

    @Test
    void logoutRevokesTheRefreshToken() {
        Staff owner = signUpOwner();

        assertThat(api.post("/api/v1/auth/logout", Map.of("refreshToken", owner.refreshToken()), null).status())
                .isEqualTo(204);
        assertThat(api.post("/api/v1/auth/refresh", Map.of("refreshToken", owner.refreshToken()), null).status())
                .isEqualTo(401);
    }

    @Test
    void accessTokensAreRs256SignedAndVerifiableWithThePublishedJwks() throws Exception {
        Staff owner = signUpOwner();

        TestApi.Response jwks = api.get("/.well-known/jwks.json", null);
        assertThat(jwks.status()).isEqualTo(200);
        JWKSet keys = JWKSet.parse(jwks.body().toString());
        RSAKey key = (RSAKey) keys.getKeys().getFirst();
        assertThat(key.isPrivate()).as("JWKS must never expose the private key").isFalse();

        SignedJWT jwt = SignedJWT.parse(owner.accessToken());
        assertThat(jwt.getHeader().getAlgorithm().getName()).isEqualTo("RS256");
        assertThat(jwt.getHeader().getKeyID()).isEqualTo(key.getKeyID());
        assertThat(jwt.verify(new RSASSAVerifier(key))).isTrue();
        var claims = jwt.getJWTClaimsSet();
        assertThat(claims.getAudience()).containsExactly("tabletap-api");
        assertThat(claims.getStringClaim("rid")).isEqualTo(owner.restaurantId().toString());
        assertThat(claims.getStringListClaim("roles")).containsExactly("OWNER");
        assertThat(claims.getExpirationTime().getTime() - claims.getIssueTime().getTime())
                .isEqualTo(Duration.ofMinutes(15).toMillis());
    }

    @Test
    void tamperedOrForeignTokensAreRejected() {
        Staff owner = signUpOwner();
        Staff other = signUpOwner();
        String[] parts = owner.accessToken().split("\\.");
        String otherPayload = other.accessToken().split("\\.")[1];

        // Swap in another restaurant's claims while keeping the original signature.
        String forged = parts[0] + "." + otherPayload + "." + parts[2];
        TestApi.Response response = api.get("/api/v1/staff/me", forged);
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.error()).isEqualTo("UNAUTHENTICATED");

        String unsigned = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes())
                + "." + parts[1] + ".";
        assertThat(api.get("/api/v1/staff/me", unsigned).status()).isEqualTo(401);
        assertThat(api.get("/api/v1/staff/me", "garbage").status()).isEqualTo(401);
    }
}
