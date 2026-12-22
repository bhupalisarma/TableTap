package com.tabletap.it.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

class RateLimitTest extends ApiTestBase {

    @Test
    void loginIsLimitedPerEmailWithRetryAfter() {
        Staff owner = signUpOwner();
        Map<String, String> wrong = Map.of("email", owner.email(), "password", "wrong-password-1");

        for (int i = 0; i < 10; i++) {
            assertThat(api.post("/api/v1/auth/login", wrong, null).status()).as("attempt %d", i + 1).isEqualTo(401);
        }
        TestApi.Response limited = api.post("/api/v1/auth/login", wrong, null);

        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.error()).isEqualTo("RATE_LIMITED");
        assertThat(limited.headers().firstValue("Retry-After")).hasValueSatisfying(v ->
                assertThat(Long.parseLong(v)).isBetween(1L, 600L));
        // Even the right password is refused while limited: guessing gains nothing.
        assertThat(api.post("/api/v1/auth/login", Map.of("email", owner.email(), "password", PASSWORD), null).status())
                .isEqualTo(429);
    }

    @Test
    void otpRequestsAreLimitedPerEmail() {
        String email = uniqueEmail("diner");
        Staff owner = signUpOwner();
        int accepted = 0;
        TestApi.Response last = null;
        for (int i = 0; i < 6; i++) {
            // A fresh restaurant each time sidesteps the per-restaurant resend cooldown; the per-email limit
            // (5 an hour) applies across restaurants.
            String tableToken = createTable(i == 0 ? owner : signUpOwner(), "T").token();
            last = api.post("/api/v1/diner/otp", Map.of("tableToken", tableToken, "email", email), null);
            if (last.status() == 202) {
                accepted++;
            }
        }
        assertThat(accepted).isEqualTo(5);
        assertThat(last.status()).isEqualTo(429);
        assertThat(last.error()).isEqualTo("RATE_LIMITED");
    }
}
