package com.tabletap.common.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Service-to-service calls ({@code /internal/**}) carry this shared token in the {@value InternalApi#HEADER}
 * header. Unset means no internal API: every {@code /internal/**} request is refused. Set it from the
 * environment ({@code INTERNAL_API_TOKEN}), at least 32 characters, the same value in every service.
 */
@ConfigurationProperties("tabletap.internal-api")
public record InternalApiProperties(String token) {

    public static final int MIN_TOKEN_LENGTH = 32;

    public InternalApiProperties {
        if (token != null && token.isBlank()) {
            token = null;
        }
        if (token != null && token.length() < MIN_TOKEN_LENGTH) {
            throw new IllegalArgumentException("tabletap.internal-api.token must be at least " + MIN_TOKEN_LENGTH
                    + " characters");
        }
    }

    public boolean enabled() {
        return token != null;
    }
}
