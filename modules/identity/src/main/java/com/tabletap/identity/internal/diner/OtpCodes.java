package com.tabletap.identity.internal.diner;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Generates and hashes one-time codes. A 6-digit code has only a million values, so a plain hash could
 * be reversed by trying them all; an HMAC with a server-side secret cannot without the secret. The OTP's
 * own ID is part of the input, so a hash is only valid for the row it was created for.
 */
public class OtpCodes {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    public OtpCodes(byte[] secret) {
        this.key = new SecretKeySpec(secret.clone(), "HmacSHA256");
    }

    /** Uniformly random, 000000 to 999999. */
    public String generate() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    public String hash(UUID otpId, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal((otpId + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Constant-time comparison, so response timing reveals nothing about how much of a guess matched. */
    public static boolean matches(String expectedHash, String actualHash) {
        return MessageDigest.isEqual(expectedHash.getBytes(StandardCharsets.US_ASCII),
                actualHash.getBytes(StandardCharsets.US_ASCII));
    }
}
