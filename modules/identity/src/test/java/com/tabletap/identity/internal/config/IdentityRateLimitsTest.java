package com.tabletap.identity.internal.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

class IdentityRateLimitsTest {

    private static IdentityProperties withLimits(Map<String, IdentityProperties.RateLimitSpec> limits) {
        return new IdentityProperties(null, null, Duration.ofDays(14), Duration.ofHours(72), 12, false, limits);
    }

    @Test
    void defaultsApplyAndCanBeOverridden() {
        var limits = new IdentityRateLimits(withLimits(Map.of(IdentityRateLimits.LOGIN_PER_IP,
                new IdentityProperties.RateLimitSpec(3, Duration.ofMinutes(1)))));

        assertThat(limits.get(IdentityRateLimits.LOGIN_PER_IP).capacity()).isEqualTo(3);
        assertThat(limits.get(IdentityRateLimits.LOGIN_PER_EMAIL).capacity()).isEqualTo(10);
        assertThat(limits.get(IdentityRateLimits.OTP_REQUEST_PER_EMAIL).period()).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void aMistypedPolicyNameFailsStartup() {
        assertThatThrownBy(() -> new IdentityRateLimits(withLimits(Map.of("login-per-ipp",
                new IdentityProperties.RateLimitSpec(3, Duration.ofMinutes(1))))))
                .hasMessageContaining("login-per-ipp");
    }
}
