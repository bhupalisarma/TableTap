package com.tabletap.catalog.internal.table;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

/** QR tokens: "t_" followed by 128 random bits in URL-safe base64 (22 characters). */
final class TableTokens {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern FORMAT = Pattern.compile("t_[A-Za-z0-9_-]{22}");

    private TableTokens() {
    }

    static String generate() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return "t_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Cheap check before touching the database: anything else cannot be a token. */
    static boolean wellFormed(String token) {
        return token != null && FORMAT.matcher(token).matches();
    }
}
