package com.tabletap.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tabletap.common.events.identity.OtpRequested;
import com.tabletap.common.events.identity.StaffInvited;

class EmailTemplatesTest {

    private final EmailTemplates templates = new EmailTemplates("https://app.example/");

    @Test
    void otpEmailContainsTheCodeAndItsLifetime() {
        Instant now = Instant.parse("2026-01-01T10:00:00Z");
        var mail = templates.otp(new OtpRequested(UUID.randomUUID(), "d@example.com", "042917", UUID.randomUUID(),
                now.plusSeconds(300)), now);

        assertThat(mail.to()).isEqualTo("d@example.com");
        assertThat(mail.body()).contains("042917").contains("5 minutes");
        assertThat(mail.toString()).doesNotContain("042917").doesNotContain("d@example.com");
    }

    @Test
    void invitationLinkKeepsTheTokenInTheFragment() {
        var mail = templates.invitation(new StaffInvited(UUID.randomUUID(), "w@example.com", "WAITER", "Asha", "tok_123",
                Instant.parse("2026-01-04T10:00:00Z")));

        assertThat(mail.body()).contains("https://app.example/invite#tok_123").contains("as Waiter").contains("Asha");
    }
}
