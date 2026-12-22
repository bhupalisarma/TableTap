package com.tabletap.identity.internal.config;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads the JWT signing key and the OTP hashing secret, or (development only) generates throwaway ones.
 * Fails startup when a secret is missing outside development, so production can never run on a
 * generated key.
 */
public final class IdentitySecrets {

    private static final Logger log = LoggerFactory.getLogger(IdentitySecrets.class);
    private static final int MIN_HMAC_SECRET_LENGTH = 32;

    /** The signing key pair. */
    public record SigningKey(RSAPublicKey publicKey, RSAPrivateCrtKey privateKey) {
    }

    private IdentitySecrets() {
    }

    public static SigningKey signingKey(IdentityProperties properties) {
        String pem = properties.jwt().privateKey();
        if (pem != null && !pem.isBlank()) {
            return parsePkcs8(pem);
        }
        requireDev(properties, "JWT signing key (JWT_PRIVATE_KEY)");
        log.warn("No JWT_PRIVATE_KEY configured: using a throwaway signing key (development only). "
                + "Tokens become invalid when the app restarts.");
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var pair = generator.generateKeyPair();
            return new SigningKey((RSAPublicKey) pair.getPublic(), (RSAPrivateCrtKey) pair.getPrivate());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] otpHmacSecret(IdentityProperties properties) {
        String secret = properties.otp().hmacSecret();
        if (secret != null && !secret.isBlank()) {
            if (secret.length() < MIN_HMAC_SECRET_LENGTH) {
                throw new IllegalStateException("OTP_HMAC_SECRET must be at least " + MIN_HMAC_SECRET_LENGTH + " characters");
            }
            return secret.getBytes(StandardCharsets.UTF_8);
        }
        requireDev(properties, "OTP hashing secret (OTP_HMAC_SECRET)");
        log.warn("No OTP_HMAC_SECRET configured: using a throwaway secret (development only).");
        byte[] generated = new byte[32];
        new SecureRandom().nextBytes(generated);
        return generated;
    }

    static SigningKey parsePkcs8(String pem) {
        String base64 = pem.replace("\\n", "\n")
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        try {
            KeyFactory rsa = KeyFactory.getInstance("RSA");
            var privateKey = (RSAPrivateCrtKey) rsa.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
            var publicKey = (RSAPublicKey) rsa.generatePublic(
                    new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
            if (publicKey.getModulus().bitLength() < 2048) {
                throw new IllegalStateException("JWT_PRIVATE_KEY must be an RSA key of at least 2048 bits");
            }
            return new SigningKey(publicKey, privateKey);
        } catch (NoSuchAlgorithmException | InvalidKeySpecException | IllegalArgumentException | ClassCastException e) {
            throw new IllegalStateException("JWT_PRIVATE_KEY is not a valid PKCS#8 PEM RSA private key", e);
        }
    }

    private static void requireDev(IdentityProperties properties, String what) {
        if (!properties.devSecrets()) {
            throw new IllegalStateException("Missing " + what + ". Set it in the environment "
                    + "(throwaway secrets are only generated with tabletap.identity.dev-secrets=true, for development).");
        }
    }
}
