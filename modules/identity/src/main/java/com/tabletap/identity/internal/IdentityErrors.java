package com.tabletap.identity.internal;

import org.springframework.http.HttpStatus;

import com.tabletap.common.error.ApiException;

/** Error codes of the identity endpoints. Messages are shown to clients. */
public final class IdentityErrors {

    private IdentityErrors() {
    }

    public static ApiException emailTaken() {
        return new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN", "An account with this email already exists");
    }

    public static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email or password is incorrect");
    }

    public static ApiException refreshTokenInvalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_INVALID", "Refresh token is invalid or expired");
    }

    public static ApiException staffNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "STAFF_NOT_FOUND", "Staff member not found");
    }

    public static ApiException cannotDeactivate(String why) {
        return new ApiException(HttpStatus.CONFLICT, "CANNOT_DEACTIVATE", why);
    }

    public static ApiException cannotReactivate(String why) {
        return new ApiException(HttpStatus.CONFLICT, "CANNOT_REACTIVATE", why);
    }

    public static ApiException staffAlreadyActive() {
        return new ApiException(HttpStatus.CONFLICT, "STAFF_ALREADY_ACTIVE", "This staff member is already active");
    }

    /** Invite time: the email belongs to a deactivated member of this restaurant, whose account still exists. */
    public static ApiException staffDeactivated() {
        return new ApiException(HttpStatus.CONFLICT, "STAFF_DEACTIVATED",
                "This person is a deactivated member of your staff; reactivate them instead of inviting them again");
    }

    public static ApiException alreadyStaff() {
        return new ApiException(HttpStatus.CONFLICT, "ALREADY_STAFF", "This person is already on your staff");
    }

    public static ApiException invitationNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND", "Invitation not found");
    }

    public static ApiException invitationInvalid() {
        return new ApiException(HttpStatus.NOT_FOUND, "INVITATION_INVALID", "This invitation link is not valid");
    }

    public static ApiException invitationExpired() {
        return new ApiException(HttpStatus.GONE, "INVITATION_EXPIRED", "This invitation has expired; ask for a new one");
    }

    public static ApiException invitationNotPending() {
        return new ApiException(HttpStatus.CONFLICT, "INVITATION_NOT_PENDING", "Only pending invitations can be revoked");
    }

    public static ApiException tableNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "TABLE_NOT_FOUND", "This table code is not valid; scan the QR code again");
    }

    public static ApiException dinerSignInUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DINER_SIGNIN_UNAVAILABLE",
                "Diner sign-in is not available yet");
    }
}
