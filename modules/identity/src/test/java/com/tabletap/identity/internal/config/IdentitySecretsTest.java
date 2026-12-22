package com.tabletap.identity.internal.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;

class IdentitySecretsTest {

    private static IdentityProperties props(String privateKey, String hmacSecret, boolean devSecrets) {
        return new IdentityProperties(
                new IdentityProperties.Jwt("tabletap", privateKey, Duration.ofMinutes(15), Duration.ofHours(3)),
                new IdentityProperties.Otp(Duration.ofMinutes(5), 5, Duration.ofSeconds(60), hmacSecret),
                Duration.ofDays(14), Duration.ofHours(72), 12, devSecrets, Map.of());
    }

    private static String pem(int bits) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(bits);
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + base64 + "\n-----END PRIVATE KEY-----\n";
    }

    @Test
    void missingSecretsFailStartupOutsideDevelopment() {
        assertThatThrownBy(() -> IdentitySecrets.signingKey(props(null, null, false)))
                .hasMessageContaining("JWT_PRIVATE_KEY");
        assertThatThrownBy(() -> IdentitySecrets.otpHmacSecret(props(null, null, false)))
                .hasMessageContaining("OTP_HMAC_SECRET");
    }

    @Test
    void developmentGetsThrowawaySecrets() {
        assertThat(IdentitySecrets.signingKey(props(null, null, true)).publicKey().getModulus().bitLength()).isEqualTo(2048);
        assertThat(IdentitySecrets.otpHmacSecret(props(null, null, true))).hasSize(32);
    }

    @Test
    void loadsAPkcs8PemIncludingSingleLineEnvironmentVariables() throws Exception {
        String pem = pem(2048);
        var key = IdentitySecrets.signingKey(props(pem, null, false));
        var fromOneLine = IdentitySecrets.signingKey(props(pem.replace("\n", "\\n"), null, false));

        assertThat(fromOneLine.publicKey()).isEqualTo(key.publicKey());
        assertThat(key.publicKey().getModulus()).isEqualTo(key.privateKey().getModulus());
    }

    @Test
    void rejectsWeakOrInvalidKeysAndShortSecrets() throws Exception {
        String weak = pem(1024);
        assertThatThrownBy(() -> IdentitySecrets.signingKey(props(weak, null, false))).hasMessageContaining("2048");
        assertThatThrownBy(() -> IdentitySecrets.signingKey(props("not a key", null, false)))
                .hasMessageContaining("not a valid");
        assertThatThrownBy(() -> IdentitySecrets.otpHmacSecret(props(null, "short", false)))
                .hasMessageContaining("at least 32");
    }
}
