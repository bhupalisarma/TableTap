package com.tabletap.notification.internal;

/**
 * Sends an email. Pluggable: SMTP in deployed environments ({@link SmtpEmailSender}); in local
 * development only, {@link ConsoleEmailSender} prints emails to the log instead.
 */
public interface EmailSender {

    /** @throws RuntimeException if the email could not be handed over; the event is then retried */
    void send(EmailMessage message);
}
