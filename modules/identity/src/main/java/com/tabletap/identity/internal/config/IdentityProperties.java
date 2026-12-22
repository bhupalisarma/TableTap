package com.tabletap.identity.internal.config;

import java.time.Duration;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Identity settings ({@code tabletap.identity.*}). Secrets come from environment variables
 * ({@code JWT_PRIVATE_KEY}, {@code OTP_HMAC_SECRET}).
 *
 * @param devSecrets     generate a throwaway signing key and OTP secret when none is configured. For the
 *                       {@code local} and {@code test} profiles only; tokens die with the process
 * @param rateLimits     overrides of {@link IdentityRateLimits#DEFAULTS}, by policy name
 */
@Validated
@ConfigurationProperties("tabletap.identity")
public record IdentityProperties(
        @DefaultValue @Valid Jwt jwt,
        @DefaultValue @Valid Otp otp,
        @DefaultValue("14d") @NotNull Duration refreshTokenTtl,
        @DefaultValue("72h") @NotNull Duration invitationTtl,
        @DefaultValue("12") @Min(4) @Max(31) int bcryptStrength,
        @DefaultValue("false") boolean devSecrets,
        Map<String, RateLimitSpec> rateLimits) {

    public IdentityProperties {
        rateLimits = rateLimits == null ? Map.of() : Map.copyOf(rateLimits);
    }

    /**
     * @param privateKey RSA private key, PKCS#8 PEM. Literal {@code \n} sequences are accepted for
     *                   single-line environment variables
     */
    public record Jwt(
            @DefaultValue("tabletap") @NotBlank String issuer,
            String privateKey,
            @DefaultValue("15m") @NotNull Duration accessTokenTtl,
            @DefaultValue("3h") @NotNull Duration dinerTokenTtl) {
    }

    /** @param hmacSecret key for hashing codes; at least 32 characters */
    public record Otp(
            @DefaultValue("5m") @NotNull Duration ttl,
            @DefaultValue("5") @Min(1) int maxAttempts,
            @DefaultValue("60s") @NotNull Duration resendCooldown,
            String hmacSecret) {
    }

    public record RateLimitSpec(@Min(1) int capacity, @NotNull Duration period) {
    }
}
