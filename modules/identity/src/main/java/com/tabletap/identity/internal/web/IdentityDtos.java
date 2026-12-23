package com.tabletap.identity.internal.web;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.tabletap.common.security.Role;
import com.tabletap.identity.internal.invitation.StaffInvitation;
import com.tabletap.identity.internal.staff.Password;
import com.tabletap.identity.internal.staff.StaffService;
import com.tabletap.identity.internal.staff.StaffUser;

/** Request and response bodies of the identity endpoints. */
final class IdentityDtos {

    private IdentityDtos() {
    }

    record SignupRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @Password String password,
            @NotBlank @Size(max = 80) String displayName,
            @NotBlank @Size(max = 120) String restaurantName) {

        @Override
        public String toString() {
            return "SignupRequest[displayName=" + displayName + ", restaurantName=" + restaurantName + "]";
        }
    }

    record LoginRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 128) String password) {

        @Override
        public String toString() {
            return "LoginRequest[redacted]";
        }
    }

    record RefreshRequest(@NotBlank @Size(max = 128) String refreshToken) {

        @Override
        public String toString() {
            return "RefreshRequest[redacted]";
        }
    }

    record InviteRequest(@NotBlank @Email @Size(max = 254) String email, @NotNull Role role) {
    }

    record InvitationTokenRequest(@NotBlank @Size(max = 128) String token) {

        @Override
        public String toString() {
            return "InvitationTokenRequest[redacted]";
        }
    }

    record AcceptInvitationRequest(
            @NotBlank @Size(max = 128) String token,
            @Password String password,
            @NotBlank @Size(max = 80) String displayName) {

        @Override
        public String toString() {
            return "AcceptInvitationRequest[displayName=" + displayName + "]";
        }
    }

    record OtpRequest(@NotBlank @Size(max = 128) String tableToken, @NotBlank @Email @Size(max = 254) String email) {
    }

    record OtpVerifyRequest(
            @NotBlank @Size(max = 128) String tableToken,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Pattern(regexp = "\\d{6}", message = "must be 6 digits") String code) {

        @Override
        public String toString() {
            return "OtpVerifyRequest[redacted]";
        }
    }

    record StaffView(UUID id, String email, String displayName, Role role, boolean active, UUID restaurantId,
            Instant createdAt) {

        static StaffView of(StaffUser user) {
            return new StaffView(user.id(), user.email(), user.displayName(), user.role(), user.active(),
                    user.restaurantId().value(), user.createdAt());
        }
    }

    /** Returned on sign-up, login, refresh and invitation acceptance. */
    record SessionResponse(String accessToken, String tokenType, long expiresIn, String refreshToken, StaffView user) {

        static SessionResponse of(StaffService.Session session) {
            return new SessionResponse(session.accessToken().value(), "Bearer", session.accessToken().expiresIn(),
                    session.refreshToken(), StaffView.of(session.user()));
        }

        @Override
        public String toString() {
            return "SessionResponse[user=" + user.id() + "]";
        }
    }

    record InvitationView(UUID id, String email, Role role, StaffInvitation.DisplayStatus status, Instant createdAt,
            Instant expiresAt) {

        static InvitationView of(StaffInvitation invitation, Instant now) {
            return new InvitationView(invitation.id(), invitation.email(), invitation.role(),
                    invitation.displayStatus(now), invitation.createdAt(), invitation.expiresAt());
        }
    }

    /** @param restaurantName the inviting restaurant (null only in the moment before it is known) */
    record InvitationPreview(String email, Role role, Instant expiresAt, String restaurantName) {
    }

    record OtpSentResponse(long expiresInSeconds, long resendAfterSeconds) {
    }

    record DinerSessionResponse(String accessToken, String tokenType, long expiresIn, UUID restaurantId, UUID tableId,
            String tableLabel) {
    }
}
