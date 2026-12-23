package com.tabletap.identity.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.pii.Emails;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.web.ClientIp;
import com.tabletap.identity.internal.config.IdentityRateLimits;
import com.tabletap.identity.internal.invitation.InvitationService;
import com.tabletap.identity.internal.staff.StaffService;
import com.tabletap.identity.internal.web.IdentityDtos.AcceptInvitationRequest;
import com.tabletap.identity.internal.web.IdentityDtos.InvitationPreview;
import com.tabletap.identity.internal.web.IdentityDtos.InvitationTokenRequest;
import com.tabletap.identity.internal.web.IdentityDtos.LoginRequest;
import com.tabletap.identity.internal.web.IdentityDtos.RefreshRequest;
import com.tabletap.identity.internal.web.IdentityDtos.SessionResponse;
import com.tabletap.identity.internal.web.IdentityDtos.SignupRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Public staff authentication endpoints. All are rate-limited. */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Staff authentication")
class AuthController {

    private final StaffService staff;
    private final InvitationService invitations;
    private final RateLimiter rateLimiter;
    private final IdentityRateLimits limits;

    AuthController(StaffService staff, InvitationService invitations, RateLimiter rateLimiter, IdentityRateLimits limits) {
        this.staff = staff;
        this.invitations = invitations;
        this.rateLimiter = rateLimiter;
        this.limits = limits;
    }

    @Operation(summary = "Sign up as a restaurant owner")
    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    SessionResponse signup(@Valid @RequestBody SignupRequest request, HttpServletRequest http) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.SIGNUP_PER_IP), ClientIp.of(http));
        return SessionResponse.of(staff.signUpOwner(request.email(), request.password(), request.displayName(),
                request.restaurantName()));
    }

    @Operation(summary = "Log in with email and password")
    @PostMapping("/login")
    SessionResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.LOGIN_PER_IP), ClientIp.of(http));
        rateLimiter.enforce(limits.get(IdentityRateLimits.LOGIN_PER_EMAIL), Emails.normalize(request.email()));
        return SessionResponse.of(staff.login(request.email(), request.password()));
    }

    @Operation(summary = "Exchange a refresh token for new tokens (the old refresh token stops working)")
    @PostMapping("/refresh")
    SessionResponse refresh(@Valid @RequestBody RefreshRequest request, HttpServletRequest http) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.REFRESH_PER_IP), ClientIp.of(http));
        return SessionResponse.of(staff.refresh(request.refreshToken()));
    }

    @Operation(summary = "Log out: revokes the refresh token and every token rotated from the same login")
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@Valid @RequestBody RefreshRequest request, HttpServletRequest http) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.REFRESH_PER_IP), ClientIp.of(http));
        staff.logout(request.refreshToken());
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
    SessionResponse acceptInvitation(@Valid @RequestBody AcceptInvitationRequest request, HttpServletRequest http) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.INVITATION_PER_IP), ClientIp.of(http));
        return SessionResponse.of(invitations.accept(request.token(), request.password(), request.displayName()));
    }
}
