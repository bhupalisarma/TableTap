package com.tabletap.identity.internal.web;

import java.time.Duration;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

/**
 * The staff refresh token travels only in this cookie (DR-051): HttpOnly (no script can read it), Secure,
 * SameSite=Strict, and sent only to the auth endpoints. The frontend reaches those through its own domain
 * (Vercel rewrites {@code /api/*} to the backend), so the cookie is first-party.
 */
final class RefreshCookie {

    static final String NAME = "tabletap_refresh";
    static final String PATH = "/api/v1/auth";

    /**
     * Required on refresh and logout, on top of SameSite (DR-051). A page on another site cannot add a custom
     * header to a request without a CORS preflight, which the backend does not allow for this header.
     */
    static final String CSRF_HEADER = "X-Requested-With";

    private RefreshCookie() {
    }

    static void set(HttpServletResponse response, String refreshToken, Duration lifetime) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(refreshToken, lifetime).toString());
    }

    static void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
    }

    private static ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path(PATH)
                .maxAge(maxAge)
                .build();
    }
}
