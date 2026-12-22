package com.tabletap.notification.internal;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.identity.OtpRequested;
import com.tabletap.common.events.identity.StaffInvited;
import com.tabletap.common.persistence.ProcessedEvents;
import com.tabletap.common.pii.Emails;
import com.tabletap.notification.NotificationModule;

/**
 * Turns identity events into emails. Each handler records the event ID before sending, in one
 * transaction, so a redelivered event does not send a second email.
 */
@Configuration(proxyBeanMethods = false)
class EmailEventHandlers {

    private static final Logger log = LoggerFactory.getLogger(EmailEventHandlers.class);

    @Bean
    EventHandler<OtpRequested> otpEmailHandler(ProcessedEvents processed, EmailSender sender, EmailTemplates templates,
            Clock clock) {
        return new EventHandler<>() {
            @Override
            public Class<OtpRequested> eventClass() {
                return OtpRequested.class;
            }

            @Override
            public String consumerName() {
                return "notification.otp-email";
            }

            @Override
            public void handle(EventEnvelope<OtpRequested> event) {
                if (!event.payload().expiresAt().isAfter(clock.instant())) {
                    log.info("Skipping OTP email for event {}: code already expired", event.eventId());
                    return;
                }
                boolean sent = processed.runOnce(NotificationModule.SCHEMA_REF, consumerName(), event.eventId(),
                        () -> sender.send(templates.otp(event.payload(), clock.instant())));
                log.info("OTP email for {} {}", Emails.mask(event.payload().email()), sent ? "sent" : "already sent");
            }
        };
    }

    @Bean
    EventHandler<StaffInvited> invitationEmailHandler(ProcessedEvents processed, EmailSender sender,
            EmailTemplates templates) {
        return new EventHandler<>() {
            @Override
            public Class<StaffInvited> eventClass() {
                return StaffInvited.class;
            }

            @Override
            public String consumerName() {
                return "notification.invitation-email";
            }

            @Override
            public void handle(EventEnvelope<StaffInvited> event) {
                boolean sent = processed.runOnce(NotificationModule.SCHEMA_REF, consumerName(), event.eventId(),
                        () -> sender.send(templates.invitation(event.payload())));
                log.info("Invitation email for {} {}", Emails.mask(event.payload().email()), sent ? "sent" : "already sent");
            }
        };
    }
}
