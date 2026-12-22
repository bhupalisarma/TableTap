package com.tabletap.it.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.Concurrently;
import com.tabletap.it.support.TestApi;

/** Races that must not break the rules: every case fires many identical requests at the same instant. */
class IdentityConcurrencyTest extends ApiTestBase {

    private static final int THREADS = 12;

    @Test
    void parallelSignUpsWithOneEmailCreateExactlyOneAccount() throws Exception {
        String email = uniqueEmail("race");
        Map<String, String> body = Map.of("email", email, "password", PASSWORD, "displayName", "R",
                "restaurantName", "Race Cafe");

        List<Integer> statuses = Concurrently.run(THREADS, () -> api.post("/api/v1/auth/signup", body, null).status());

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(THREADS - 1);
        assertThat(jdbc.queryForObject("select count(*) from identity.staff_users where email = ?", Integer.class, email))
                .isEqualTo(1);
    }

    @Test
    void parallelRefreshesOfOneTokenRotateItOnceThenTreatTheRestAsTheft() throws Exception {
        Staff owner = signUpOwner();
        Map<String, String> body = Map.of("refreshToken", owner.refreshToken());

        List<TestApi.Response> responses = Concurrently.run(THREADS, () -> api.post("/api/v1/auth/refresh", body, null));

        List<TestApi.Response> succeeded = responses.stream().filter(r -> r.status() == 200).toList();
        assertThat(succeeded).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 401).hasSize(THREADS - 1);
        // The losers presented an already-used token, so the family (including the winner's new token) is revoked.
        String successor = succeeded.getFirst().text("refreshToken");
        assertThat(api.post("/api/v1/auth/refresh", Map.of("refreshToken", successor), null).status()).isEqualTo(401);
    }

    @Test
    void parallelWrongGuessesCannotExceedTheAttemptLimit() throws Exception {
        String tableToken = tables.addTable(RestaurantId.of(UUID.randomUUID()), "T1");
        String email = uniqueEmail("diner");
        api.post("/api/v1/diner/otp", Map.of("tableToken", tableToken, "email", email), null);
        String code = emails.awaitOtpCode(email, 1);
        String wrong = code.equals("000000") ? "111111" : "000000";

        List<String> errors = Concurrently.run(20, () -> api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", tableToken, "email", email, "code", wrong), null).error());

        assertThat(errors).filteredOn("OTP_INVALID"::equals).hasSize(4);
        assertThat(errors).filteredOn("OTP_LOCKED"::equals).hasSize(16);
        assertThat(jdbc.queryForObject("select attempts from identity.diner_otps where email = ?", Integer.class, email))
                .isEqualTo(5);
        assertThat(api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", tableToken, "email", email, "code", code), null).error()).isEqualTo("OTP_LOCKED");
    }

    @Test
    void parallelAcceptsOfOneInvitationCreateOneAccount() throws Exception {
        Staff owner = signUpOwner();
        String email = uniqueEmail("waiter");
        api.post("/api/v1/staff/invitations", Map.of("email", email, "role", "WAITER"), owner.accessToken());
        String token = emails.awaitInvitationToken(email, 1);
        Map<String, String> body = Map.of("token", token, "password", PASSWORD, "displayName", "W");

        List<Integer> statuses = Concurrently.run(THREADS, () -> api.post("/api/v1/auth/invitations/accept", body, null).status());

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from identity.staff_users where email = ?", Integer.class, email))
                .isEqualTo(1);
    }
}
