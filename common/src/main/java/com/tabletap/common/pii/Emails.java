package com.tabletap.common.pii;

import java.util.Locale;

/** Email handling shared by every module. */
public final class Emails {

    private Emails() {
    }

    /** Canonical form used for storage and lookups: trimmed and lower-cased. */
    public static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    /** For logs: keeps the first character and the domain, e.g. {@code a***@example.com}. */
    public static String mask(String email) {
        if (email == null) {
            return "<none>";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
