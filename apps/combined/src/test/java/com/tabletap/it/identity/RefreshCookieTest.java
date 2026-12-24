package com.tabletap.it.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

/** The staff refresh token lives only in an HttpOnly cookie; refresh and logout need a CSRF header (DR-051). */
class RefreshCookieTest extends ApiTestBase {

    @Test
    void signUpLoginAndInvitationAcceptSetTheCookieWithStrictFlagsAndNeverReturnTheTokenInTheBody() {
        String email = uniqueEmail("owner");
        TestApi.Response signup = api.post("/api/v1/auth/signup", Map.of("email", email, "password", PASSWORD,
                "displayName", "Asha", "restaurantName", "Cookie Cafe"), null);
        TestApi.Response login = api.post("/api/v1/auth/login", Map.of("email", email, "password", PASSWORD), null);
        Staff owner = toStaff(email, login);
        awaitRestaurantReady(owner);
        Staff waiter = inviteAndAccept(owner, "WAITER");

        for (TestApi.Response response : new TestApi.Response[] { signup, login }) {
            assertThat(response.status()).isIn(200, 201);
            assertThat(response.body().has("refreshToken")).as("refresh token in the body").isFalse();
            assertThat(response.text("accessToken")).isNotBlank();
            assertCookieFlags(refreshSetCookie(response));
        }
        assertThat(waiter.refreshToken()).as("invitation accept sets the cookie").isNotBlank();
    }

    @Test
    void refreshWorksWithTheCookieAndHeaderAndRotatesTheCookie() {
        Staff owner = signUpOwner();

        TestApi.Response refreshed = refresh(owner.refreshToken());

        assertThat(refreshed.status()).isEqualTo(200);
        assertThat(refreshed.body().has("refreshToken")).isFalse();
        assertCookieFlags(refreshSetCookie(refreshed));
        assertThat(refreshCookie(refreshed)).isNotBlank().isNotEqualTo(owner.refreshToken());
        assertThat(api.get("/api/v1/staff/me", refreshed.text("accessToken")).status()).isEqualTo(200);
    }

    @Test
    void refreshWithoutTheCookieFailsEvenWithTheOldBodyField() {
        Staff owner = signUpOwner();

        TestApi.Response noCookie = api.post("/api/v1/auth/refresh", Map.of("refreshToken", owner.refreshToken()),
                null, CSRF_HEADER);

        assertThat(noCookie.status()).isEqualTo(401);
        assertThat(noCookie.error()).isEqualTo("REFRESH_TOKEN_INVALID");
        assertThat(refresh(owner.refreshToken()).status()).as("the token was not used").isEqualTo(200);
    }

    @Test
    void refreshAndLogoutWithoutTheCsrfHeaderAreRefusedAndTouchNothing() {
        Staff owner = signUpOwner();
        Map<String, String> cookieOnly = Map.of("Cookie", REFRESH_COOKIE + "=" + owner.refreshToken());

        TestApi.Response refresh = api.post("/api/v1/auth/refresh", Map.of(), null, cookieOnly);
        TestApi.Response logout = api.post("/api/v1/auth/logout", Map.of(), null, cookieOnly);

        assertThat(refresh.status()).isEqualTo(403);
        assertThat(refresh.error()).isEqualTo("CSRF_HEADER_REQUIRED");
        assertThat(logout.status()).isEqualTo(403);
        assertThat(logout.error()).isEqualTo("CSRF_HEADER_REQUIRED");
        assertThat(refreshSetCookie(logout)).as("cookie untouched").isNull();
        assertThat(refresh(owner.refreshToken()).status()).as("still signed in").isEqualTo(200);
    }

    @Test
    void logoutRevokesTheTokenAndClearsTheCookie() {
        Staff owner = signUpOwner();

        TestApi.Response logout = logout(owner.refreshToken());

        assertThat(logout.status()).isEqualTo(204);
        String cleared = refreshSetCookie(logout);
        assertThat(cleared).startsWith(REFRESH_COOKIE + "=;").contains("Max-Age=0").contains("Path=/api/v1/auth");
        assertThat(refresh(owner.refreshToken()).status()).isEqualTo(401);
    }

    @Test
    void aRefusedRefreshClearsTheCookie() {
        Staff owner = signUpOwner();
        assertThat(refresh(owner.refreshToken()).status()).isEqualTo(200);

        TestApi.Response replay = refresh(owner.refreshToken());

        assertThat(replay.status()).isEqualTo(401);
        assertThat(refreshSetCookie(replay)).contains("Max-Age=0");
    }

    private static void assertCookieFlags(String setCookie) {
        assertThat(setCookie).as("Set-Cookie for the refresh token").isNotNull()
                .contains("; Path=/api/v1/auth")
                .contains("; HttpOnly")
                .contains("; Secure")
                .contains("; SameSite=Strict")
                .contains("; Max-Age=1209600");   // 14 days, the refresh token's lifetime
    }
}
