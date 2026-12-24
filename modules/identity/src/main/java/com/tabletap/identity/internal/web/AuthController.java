package com.tabletap.identity.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.pii.Emails;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.error.ApiException;
import com.tabletap.common.web.ClientIp;
import com.tabletap.identity.internal.IdentityErrors;
import com.tabletap.identity.internal.config.IdentityProperties;
import com.tabletap.identity.internal.config.IdentityRateLimits;
import com.tabletap.identity.internal.invitation.InvitationService;
import com.tabletap.identity.internal.staff.StaffService;
import com.tabletap.identity.internal.staff.StaffService.Session;
import com.tabletap.identity.internal.web.IdentityDtos.AcceptInvitationRequest;
import com.tabletap.identity.internal.web.IdentityDtos.InvitationPreview;
import com.tabletap.identity.internal.web.IdentityDtos.InvitationTokenRequest;
import com.tabletap.identity.internal.web.IdentityDtos.LoginRequest;
import com.tabletap.identity.internal.web.IdentityDtos.SessionResponse;
import com.tabletap.identity.internal.web.IdentityDtos.SignupRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Public staff authentication endpoints. All are rate-limited. Every endpoint that signs in sets the refresh
 * token as an HttpOnly cookie and returns only the access token in the body (DR-051).
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Staff authentication")
class AuthController {

    private final StaffService staff;
    private final InvitationService invitations;
    private final RateLimiter rateLimiter;
    private final IdentityRateLimits limits;
    private final IdentityProperties properties;

    AuthController(StaffService staff, InvitationService invitations, RateLimiter rateLimiter, IdentityRateLimits limits,
            IdentityProperties properties) {
        this.staff = staff;
        this.invitations = invitations;
        this.rateLimiter = rateLimiter;
        this.limits = limits;
        this.properties = properties;
    }

    private SessionResponse signedIn(Session session, HttpServletResponse response) {
        RefreshCookie.set(response, session.refreshToken(), properties.refreshTokenTtl());
        return SessionResponse.of(session);
    }

    private static void requireCsrfHeader(String header) {
        if (header == null || header.isBlank()) {
            throw IdentityErrors.csrfHeaderRequired();
        }
    }

    @Operation(summary = "Sign up as a restaurant owner")
    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    SessionResponse signup(@Valid @RequestBody SignupRequest request, HttpServletRequest http,
            HttpServletResponse response) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.SIGNUP_PER_IP), ClientIp.of(http));
        return signedIn(staff.signUpOwner(request.email(), request.password(), request.displayName(),
                request.restaurantName()), response);
    }

    @Operation(summary = "Log in with email and password")
    @PostMapping("/login")
    SessionResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http,
            HttpServletResponse response) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.LOGIN_PER_IP), ClientIp.of(http));
        rateLimiter.enforce(limits.get(IdentityRateLimits.LOGIN_PER_EMAIL), Emails.normalize(request.email()));
        return signedIn(staff.login(request.email(), request.password()), response);
    }

    @Operation(summary = "Exchange the refresh-token cookie for a new access token and a new cookie "
            + "(the old refresh token stops working). Requires the X-Requested-With header.")
    @PostMapping("/refresh")
    SessionResponse refresh(@CookieValue(name = RefreshCookie.NAME, required = false) String refreshToken,
            @RequestHeader(name = RefreshCookie.CSRF_HEADER, required = false) String csrfHeader,
            HttpServletRequest http, HttpServletResponse response) {
        requireCsrfHeader(csrfHeader);
        rateLimiter.enforce(limits.get(IdentityRateLimits.REFRESH_PER_IP), ClientIp.of(http));
        if (refreshToken == null || refreshToken.isBlank()) {
            throw IdentityErrors.refreshTokenInvalid();
        }
        try {
            return signedIn(staff.refresh(refreshToken), response);
        } catch (ApiException rejected) {
            RefreshCookie.clear(response);   // a refused token is useless to keep
            throw rejected;
        }
    }

    @Operation(summary = "Log out: revokes the refresh-token cookie and every token rotated from the same login, "
            + "and clears the cookie. Requires the X-Requested-With header.")
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@CookieValue(name = RefreshCookie.NAME, required = false) String refreshToken,
            @RequestHeader(name = RefreshCookie.CSRF_HEADER, required = false) String csrfHeader,
            HttpServletRequest http, HttpServletResponse response) {
        requireCsrfHeader(csrfHeader);
        rateLimiter.enforce(limits.get(IdentityRateLimits.REFRESH_PER_IP), ClientIp.of(http));
        if (refreshToken != null && !refreshToken.isBlank()) {
            staff.logout(refreshToken);
        }
        RefreshCookie.clear(response);
    }

    @Operation(summary = "Show who an invitation is for, before accepting it")
    @PostMapping("/invitations/preview")
    InvitationPreview previewInvitation(@Valid @RequestBody InvitationTokenRequest request, HttpServletRequest http) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.INVITATION_PER_IP), ClientIp.of(http));
        var invitation = invitations.preview(request.token());
        return new InvitationPreview(invitation.email(), invitation.role(), invitation.expiresAt(),
                invitations.restaurantName(invitation));
    }

    @Operation(summary = "Accept a staff invitation: creates the account and signs in")
    @PostMapping("/invitations/accept")
    @ResponseStatus(HttpStatus.CREATED)
    SessionResponse acceptInvitation(@Valid @RequestBody AcceptInvitationRequest request, HttpServletRequest http,
            HttpServletResponse response) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.INVITATION_PER_IP), ClientIp.of(http));
        return signedIn(invitations.accept(request.token(), request.password(), request.displayName()), response);
    }
}
