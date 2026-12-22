package com.tabletap.notification.internal;

import java.util.Objects;

/** A plain-text email. {@link #toString()} shows only the subject, which never holds secrets; the recipient and body (codes, links) are hidden. */
public record EmailMessage(String to, String subject, String body) {

    public EmailMessage {
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(body, "body");
    }

    @Override
    public String toString() {
        return "EmailMessage[subject=" + subject + "]";
    }
}
