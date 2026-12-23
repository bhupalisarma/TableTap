package com.tabletap.it.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.nimbusds.jwt.SignedJWT;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

class DinerSignInTest extends ApiTestBase {

    @org.springframework.beans.factory.annotation.Autowired
    com.tabletap.it.support.MutableClock clock;

    private Staff owner;

    @BeforeEach
    void setUpRestaurant() {
        owner = signUpOwner();
    }

    private String table(String label) {
        return createTable(owner, label).token();
    }

    @Test
    void dinerGetsATokenForTheirRestaurantAndTable() throws Exception {
        Table table = createTable(owner, "T4");
        String tableToken = table.token();
        String email = uniqueEmail("diner");

        TestApi.Response sent = api.post("/api/v1/diner/otp", Map.of("tableToken", tableToken, "email", email), null);
        assertThat(sent.status()).isEqualTo(202);
        assertThat(sent.body().get("expiresInSeconds").asLong()).isEqualTo(300);
        String code = emails.awaitOtpCode(email, 1);

        TestApi.Response verified = api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", tableToken, "email", email, "code", code), null);

        assertThat(verified.status()).isEqualTo(200);
        assertThat(verified.text("tableLabel")).isEqualTo("T4");
        var claims = SignedJWT.parse(verified.text("accessToken")).getJWTClaimsSet();
        assertThat(claims.getStringClaim("rid")).isEqualTo(owner.restaurantId().toString());
        assertThat(claims.getStringClaim("tid")).isEqualTo(table.id().toString());
        assertThat(claims.getStringListClaim("roles")).containsExactly("DINER");
        assertThat(claims.getLongClaim("tgen")).as("QR token generation, revoked by rotation").isEqualTo(1L);
        assertThat(claims.getJWTID()).isNotBlank();
    }

    @Test
    void codesAreStoredOnlyAsHashes() {
        String tableToken = table("T1");
        String email = uniqueEmail("diner");
        api.post("/api/v1/diner/otp", Map.of("tableToken", tableToken, "email", email), null);
        String code = emails.awaitOtpCode(email, 1);

        String stored = jdbc.queryForObject("select code_hash from identity.diner_otps where email = ?", String.class, email);
        assertThat(stored).doesNotContain(code).hasSize(64);
    }

    @Test
    void aCodeIsSingleUse() {
        String tableToken = table("T1");
        String email = uniqueEmail("diner");
        api.post("/api/v1/diner/otp", Map.of("tableToken", tableToken, "email", email), null);
        String code = emails.awaitOtpCode(email, 1);
        Map<String, String> verify = Map.of("tableToken", tableToken, "email", email, "code", code);

        assertThat(api.post("/api/v1/diner/otp/verify", verify, null).status()).isEqualTo(200);
        TestApi.Response again = api.post("/api/v1/diner/otp/verify", verify, null);
        assertThat(again.status()).isEqualTo(400);
        assertThat(again.error()).isEqualTo("OTP_INVALID");
    }

    @Test
    void fiveWrongGuessesLockTheCodeEvenForTheRightOne() {
        String tableToken = table("T2");
        String email = uniqueEmail("diner");
        api.post("/api/v1/diner/otp", Map.of("tableToken", tableToken, "email", email), null);
        String code = emails.awaitOtpCode(email, 1);
        String wrong = code.equals("000000") ? "111111" : "000000";

        for (int i = 1; i <= 4; i++) {
            TestApi.Response response = api.post("/api/v1/diner/otp/verify",
                    Map.of("tableToken", tableToken, "email", email, "code", wrong), null);
            assertThat(response.error()).as("attempt %d", i).isEqualTo("OTP_INVALID");
        }
        TestApi.Response fifth = api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", tableToken, "email", email, "code", wrong), null);
        assertThat(fifth.error()).isEqualTo("OTP_LOCKED");

        TestApi.Response right = api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", tableToken, "email", email, "code", code), null);
        assertThat(right.status()).isEqualTo(400);
        assertThat(right.error()).isEqualTo("OTP_LOCKED");
    }

    @Test
    void resendIsBlockedDuringTheCooldownAndANewCodeReplacesTheOld() {
        String tableToken = table("T3");
        String email = uniqueEmail("diner");
        Map<String, String> request = Map.of("tableToken", tableToken, "email", email);
        api.post("/api/v1/diner/otp", request, null);
        String oldCode = emails.awaitOtpCode(email, 1);

        TestApi.Response tooSoon = api.post("/api/v1/diner/otp", request, null);
        assertThat(tooSoon.status()).isEqualTo(429);
        assertThat(tooSoon.error()).isEqualTo("OTP_COOLDOWN");
        assertThat(tooSoon.headers().firstValue("Retry-After")).isPresent();

        // Move past the cooldown (2 s in the test profile) instead of waiting for it.
        clock.advance(Duration.ofSeconds(3));
        try {
            assertThat(api.post("/api/v1/diner/otp", request, null).status()).isEqualTo(202);
            String newCode = emails.awaitOtpCode(email, 2);

            if (!oldCode.equals(newCode)) {
                assertThat(api.post("/api/v1/diner/otp/verify",
                        Map.of("tableToken", tableToken, "email", email, "code", oldCode), null).error())
                        .isEqualTo("OTP_INVALID");
            }
            assertThat(api.post("/api/v1/diner/otp/verify",
                    Map.of("tableToken", tableToken, "email", email, "code", newCode), null).status()).isEqualTo(200);
        } finally {
            clock.reset();
        }
    }

    @Test
    void aCodeOnlyWorksAtTheTableItWasRequestedFor() {
        String table1 = table("T1");
        String table2 = table("T2");
        String email = uniqueEmail("diner");
        api.post("/api/v1/diner/otp", Map.of("tableToken", table1, "email", email), null);
        String code = emails.awaitOtpCode(email, 1);

        TestApi.Response elsewhere = api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", table2, "email", email, "code", code), null);

        assertThat(elsewhere.error()).isEqualTo("OTP_INVALID");
    }

    @Test
    void unknownTableTokensAreRejected() {
        TestApi.Response response = api.post("/api/v1/diner/otp",
                Map.of("tableToken", "t_AAAAAAAAAAAAAAAAAAAAAA", "email", uniqueEmail("diner")), null);

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.error()).isEqualTo("TABLE_NOT_FOUND");
    }

    @Test
    void codesMustBeSixDigits() {
        TestApi.Response response = api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", "x", "email", uniqueEmail("diner"), "code", "12ab"), null);

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.error()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void rotatingTheTokenStopsOldQrCodesWorking() {
        Table table = createTable(owner, "T7");
        String email = uniqueEmail("diner");

        TestApi.Response rotated = api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), owner.accessToken());
        assertThat(rotated.status()).isEqualTo(200);

        assertThat(api.post("/api/v1/diner/otp", Map.of("tableToken", table.token(), "email", email), null).error())
                .isEqualTo("TABLE_NOT_FOUND");
        assertThat(signInDiner(rotated.text("qrToken"), email)).isNotBlank();
    }

    @Test
    void removedTablesCannotBeJoined() {
        Table table = createTable(owner, "T8");

        assertThat(api.delete("/api/v1/tables/" + table.id(), owner.accessToken()).status()).isEqualTo(204);

        assertThat(api.post("/api/v1/diner/otp", Map.of("tableToken", table.token(), "email", uniqueEmail("d")), null)
                .error()).isEqualTo("TABLE_NOT_FOUND");
    }

    @Test
    void dinerTokensCannotUseStaffEndpoints() {
        String tableToken = table("T9");
        String dinerToken = signInDiner(tableToken, uniqueEmail("diner"));

        assertThat(api.get("/api/v1/staff/me", dinerToken).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/staff", dinerToken).status()).isEqualTo(403);
    }
}
