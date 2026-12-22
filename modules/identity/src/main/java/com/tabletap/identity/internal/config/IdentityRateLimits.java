package com.tabletap.identity.internal.config;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.tabletap.common.ratelimit.RateLimitPolicy;

/** The rate-limit policies of the identity endpoints, with defaults that configuration can override. */
@Component
public class IdentityRateLimits {

    public static final String SIGNUP_PER_IP = "signup-per-ip";
    public static final String LOGIN_PER_IP = "login-per-ip";
    public static final String LOGIN_PER_EMAIL = "login-per-email";
    public static final String REFRESH_PER_IP = "refresh-per-ip";
    public static final String INVITATION_PER_IP = "invitation-per-ip";
    public static final String OTP_REQUEST_PER_IP = "otp-request-per-ip";
    public static final String OTP_REQUEST_PER_EMAIL = "otp-request-per-email";
    public static final String OTP_VERIFY_PER_IP = "otp-verify-per-ip";

    static final Map<String, IdentityProperties.RateLimitSpec> DEFAULTS = Map.of(
            SIGNUP_PER_IP, spec(5, Duration.ofHours(1)),
            LOGIN_PER_IP, spec(30, Duration.ofMinutes(10)),
            LOGIN_PER_EMAIL, spec(10, Duration.ofMinutes(10)),
            REFRESH_PER_IP, spec(60, Duration.ofMinutes(1)),
            INVITATION_PER_IP, spec(20, Duration.ofMinutes(10)),
            OTP_REQUEST_PER_IP, spec(20, Duration.ofHours(1)),
            OTP_REQUEST_PER_EMAIL, spec(5, Duration.ofHours(1)),
            OTP_VERIFY_PER_IP, spec(30, Duration.ofMinutes(10)));

    private final Map<String, RateLimitPolicy> policies = new HashMap<>();

    public IdentityRateLimits(IdentityProperties properties) {
        DEFAULTS.forEach((name, defaults) -> {
            IdentityProperties.RateLimitSpec spec = properties.rateLimits().getOrDefault(name, defaults);
            policies.put(name, new RateLimitPolicy("identity." + name, spec.capacity(), spec.period()));
        });
        properties.rateLimits().keySet().stream().filter(k -> !DEFAULTS.containsKey(k)).findAny().ifPresent(k -> {
            throw new IllegalArgumentException("Unknown identity rate limit '" + k + "'; known: " + DEFAULTS.keySet());
        });
    }

    public RateLimitPolicy get(String name) {
        RateLimitPolicy policy = policies.get(name);
        if (policy == null) {
            throw new IllegalArgumentException("Unknown rate limit " + name);
        }
        return policy;
    }

    private static IdentityProperties.RateLimitSpec spec(int capacity, Duration period) {
        return new IdentityProperties.RateLimitSpec(capacity, period);
    }
}
