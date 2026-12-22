package com.tabletap.notification.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Development only: writes emails, including one-time codes, to the log. {@link NotificationConfiguration}
 * refuses to create it unless the {@code local} or {@code test} profile is active, and the {@code prod}
 * profile cannot be combined with those, so it can never run in production.
 */
class ConsoleEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(ConsoleEmailSender.class);

    @Override
    public void send(EmailMessage message) {
        log.info("""
                [DEV EMAIL, not sent]
                To: {}
                Subject: {}

                {}""", message.to(), message.subject(), message.body());
    }
}
