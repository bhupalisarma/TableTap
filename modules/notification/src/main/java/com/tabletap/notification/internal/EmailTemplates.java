package com.tabletap.notification.internal;

import java.time.Duration;
import java.time.Instant;

import com.tabletap.common.events.identity.OtpRequested;
import com.tabletap.common.events.identity.StaffInvited;

/** Plain-text bodies of the emails TableTap sends. */
class EmailTemplates {

    private final String frontendBaseUrl;

    EmailTemplates(String frontendBaseUrl) {
        this.frontendBaseUrl = frontendBaseUrl.endsWith("/")
                ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1)
                : frontendBaseUrl;
    }

    EmailMessage otp(OtpRequested event, Instant now) {
        long minutes = Math.max(1, Duration.between(now, event.expiresAt()).toMinutes());
        // The code stays out of the subject: subjects show on lock screens and in mail-server logs.
        return new EmailMessage(event.email(), "Your TableTap sign-in code", """
                Your TableTap sign-in code is %s

                It expires in %d minutes. If you did not ask for it, ignore this email.
                """.formatted(event.code(), minutes));
    }

    EmailMessage invitation(StaffInvited event) {
        String role = event.role().charAt(0) + event.role().substring(1).toLowerCase();
        return new EmailMessage(event.email(), "You're invited to join a restaurant on TableTap", """
                %s invited you to join their restaurant's team on TableTap as %s.

                Accept the invitation and choose your password:
                %s/invite#%s

                The link expires on %s (UTC). If you were not expecting this, ignore this email.
                """.formatted(event.invitedByName(), role, frontendBaseUrl, event.acceptToken(), event.expiresAt()));
    }
}
