package com.tabletap.identity.internal.config;

import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.tabletap.common.security.PublicEndpoints;
import com.tabletap.identity.internal.diner.OtpCodes;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdentityProperties.class)
public class IdentityConfiguration {

    /** BCrypt is built into Spring Security (Argon2 would need an extra library). */
    @Bean
    PasswordEncoder passwordEncoder(IdentityProperties properties) {
        return new BCryptPasswordEncoder(properties.bcryptStrength());
    }

    @Bean
    OtpCodes otpCodes(IdentityProperties properties) {
        return new OtpCodes(IdentitySecrets.otpHmacSecret(properties));
    }

    @Bean
    PublicEndpoints identityPublicEndpoints() {
        return () -> List.of("/api/v1/auth/**", "/api/v1/diner/otp", "/api/v1/diner/otp/verify",
                "/.well-known/jwks.json");
    }
}
