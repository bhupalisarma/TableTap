package com.tabletap.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** The prod profile refuses to start with a missing or unsafe setting (DR-053). */
class ProductionSettingsCheckTest {

    private static final String KEY = "-----BEGIN PRIVATE KEY-----\\nMIIE...\\n-----END PRIVATE KEY-----";

    /** Every variable a Render deployment sets (docs/DEPLOY.md), with example values. */
    private static Map<String, Object> completeEnvironment() {
        return Map.ofEntries(
                Map.entry("DB_URL", "jdbc:postgresql://ep-example.eu-central-1.aws.neon.tech/tabletap?sslmode=verify-full"),
                Map.entry("DB_USERNAME", "tabletap_owner"),
                Map.entry("DB_PASSWORD", "example-password"),
                Map.entry("JWT_PRIVATE_KEY", KEY),
                Map.entry("OTP_HMAC_SECRET", "x".repeat(40)),
                Map.entry("SPRING_MAIL_HOST", "smtp.example.com"),
                Map.entry("SPRING_MAIL_PORT", "587"),
                Map.entry("SPRING_MAIL_USERNAME", "apikey"),
                Map.entry("SPRING_MAIL_PASSWORD", "example-smtp-password"),
                Map.entry("EMAIL_FROM", "TableTap <no-reply@example.com>"),
                Map.entry("METRICS_TOKEN", "m".repeat(40)),
                Map.entry("FRONTEND_ORIGIN", "https://tabletap.example.app"),
                Map.entry("FRONTEND_BASE_URL", "https://tabletap.example.app"));
    }

    /** Loads the app's real configuration files for combined,prod over the given variables, then checks. */
    private static StandardEnvironment prodEnvironment(Map<String, Object> variables) {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new org.springframework.core.env.SystemEnvironmentPropertySource(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        env.setActiveProfiles("combined", "prod");
        ConfigDataEnvironmentPostProcessor.applyTo(env);
        return env;
    }

    private static void check(Map<String, Object> variables) {
        new ProductionSettingsCheck().postProcessEnvironment(prodEnvironment(variables), new SpringApplication());
    }

    @Test
    void aCompleteProductionEnvironmentPasses() {
        check(completeEnvironment());
    }

    @Test
    void nothingSetNamesEveryMissingVariableAtOnce() {
        assertThatThrownBy(() -> check(Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB_URL, DB_USERNAME, DB_PASSWORD, JWT_PRIVATE_KEY, OTP_HMAC_SECRET, "
                        + "SPRING_MAIL_HOST, SPRING_MAIL_PORT, SPRING_MAIL_USERNAME, SPRING_MAIL_PASSWORD, EMAIL_FROM, "
                        + "METRICS_TOKEN, FRONTEND_ORIGIN, FRONTEND_BASE_URL");
    }

    @Test
    void theDatabaseConnectionMustRequireSsl() {
        var env = new java.util.HashMap<>(completeEnvironment());
        env.put("DB_URL", "jdbc:postgresql://ep-example.aws.neon.tech/tabletap");
        assertThatThrownBy(() -> check(env)).hasMessageContaining("DB_URL must require SSL");
        env.put("DB_URL", "jdbc:postgresql://ep-example.aws.neon.tech/tabletap?sslmode=prefer");
        assertThatThrownBy(() -> check(env)).hasMessageContaining("DB_URL must require SSL");
        env.put("DB_URL", "jdbc:postgresql://ep-example.aws.neon.tech/tabletap?sslmode=require&channelBinding=require");
        check(env);
    }

    @Test
    void originsMustBeExactHttpsAndTheMetricsTokenLong() {
        var env = new java.util.HashMap<>(completeEnvironment());
        env.put("FRONTEND_ORIGIN", "https://*.vercel.app");
        env.put("FRONTEND_BASE_URL", "http://tabletap.example.app");
        env.put("METRICS_TOKEN", "short");
        assertThatThrownBy(() -> check(env))
                .hasMessageContaining("FRONTEND_ORIGIN must be exact https://")
                .hasMessageContaining("FRONTEND_BASE_URL must start with https://")
                .hasMessageContaining("METRICS_TOKEN must be at least 32");
    }

    @Test
    void developmentConveniencesCannotBeSwitchedOn() {
        var env = new java.util.HashMap<>(completeEnvironment());
        env.put("TABLETAP_IDENTITY_DEVSECRETS", "true");
        env.put("TABLETAP_NOTIFICATION_SENDER", "console");
        env.put("MANAGEMENT_TRACING_EXPORT_OTLP_ENABLED", "true");
        env.put("SPRINGDOC_SWAGGERUI_ENABLED", "true");
        assertThatThrownBy(() -> check(env))
                .hasMessageContaining("dev-secrets must be off")
                .hasMessageContaining("sender must be smtp")
                .hasMessageContaining("trace export must stay off")
                .hasMessageContaining("API docs");
    }

    @Test
    void theProductionProfileUsesASmallPoolAndExportsNoTraces() {
        StandardEnvironment env = prodEnvironment(completeEnvironment());
        assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size")).isEqualTo("5");
        assertThat(env.getProperty("management.tracing.export.otlp.enabled")).isEqualTo("false");
        assertThat(env.getProperty("server.port")).isEqualTo("8080");
        StandardEnvironment onRender = prodEnvironment(Map.of("PORT", "10000"));
        assertThat(onRender.getProperty("server.port")).isEqualTo("10000");
    }

    @Test
    void otherProfilesAreNotChecked() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("empty", Map.of()));
        env.setActiveProfiles("combined", "local");
        new ProductionSettingsCheck().postProcessEnvironment(env, new SpringApplication());
    }

    @Test
    void theTrustedProxySecretIsOptionalButMustBeStrongWhenSet() {
        var env = new java.util.HashMap<>(completeEnvironment());
        check(env);
        env.put("TRUSTED_PROXY_SECRET", "too-short");
        assertThatThrownBy(() -> check(env)).hasMessageContaining("TRUSTED_PROXY_SECRET");
        env.put("TRUSTED_PROXY_SECRET", "$TRUSTED_PROXY_SECRET-was-never-expanded-by-vercel");
        assertThatThrownBy(() -> check(env)).hasMessageContaining("must not start with '$'");
        env.put("TRUSTED_PROXY_SECRET", "p".repeat(48));
        check(env);
    }
}
