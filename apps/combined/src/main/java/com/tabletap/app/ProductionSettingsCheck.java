package com.tabletap.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * With the {@code prod} profile, stops the app before it starts anything if a required setting is missing or
 * unsafe, and names every problem at once by its environment variable (DR-053). Runs after the configuration
 * files are loaded, so it sees the values exactly as the app would.
 */
public class ProductionSettingsCheck implements EnvironmentPostProcessor, Ordered {

    static final String PROFILE = "prod";
    private static final Pattern SSL_MODE = Pattern.compile("[?&]sslmode=(require|verify-ca|verify-full)(&|$)");
    private static final int MIN_METRICS_TOKEN = 32;

    /** A setting: its property, and the environment variable that sets it. */
    record Setting(String property, String variable) {
    }

    static final List<Setting> REQUIRED = List.of(
            new Setting("spring.datasource.url", "DB_URL"),
            new Setting("spring.datasource.username", "DB_USERNAME"),
            new Setting("spring.datasource.password", "DB_PASSWORD"),
            new Setting("tabletap.identity.jwt.private-key", "JWT_PRIVATE_KEY"),
            new Setting("tabletap.identity.otp.hmac-secret", "OTP_HMAC_SECRET"),
            new Setting("spring.mail.host", "SPRING_MAIL_HOST"),
            new Setting("spring.mail.port", "SPRING_MAIL_PORT"),
            new Setting("spring.mail.username", "SPRING_MAIL_USERNAME"),
            new Setting("spring.mail.password", "SPRING_MAIL_PASSWORD"),
            new Setting("tabletap.notification.from", "EMAIL_FROM"),
            new Setting("tabletap.metrics.token", "METRICS_TOKEN"),
            new Setting("tabletap.web.allowed-origins", "FRONTEND_ORIGIN"),
            new Setting("tabletap.catalog.frontend-base-url", "FRONTEND_BASE_URL"),
            new Setting("tabletap.notification.frontend-base-url", "FRONTEND_BASE_URL"));

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!Arrays.asList(environment.getActiveProfiles()).contains(PROFILE)) {
            return;
        }
        List<String> problems = problems(environment);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("The production configuration is incomplete or unsafe; the app will not "
                    + "start (docs/DEPLOY.md lists every variable):\n  - " + String.join("\n  - ", problems));
        }
    }

    static List<String> problems(ConfigurableEnvironment environment) {
        Settings env = new Settings(Binder.get(environment));
        List<String> problems = new ArrayList<>();
        List<String> missing = REQUIRED.stream()
                .filter(s -> blank(env.getProperty(s.property())))
                .map(Setting::variable).distinct().toList();
        if (!missing.isEmpty()) {
            problems.add("missing: " + String.join(", ", missing));
        }

        String url = env.getProperty("spring.datasource.url");
        if (!blank(url)) {
            if (!url.startsWith("jdbc:postgresql://")) {
                problems.add("DB_URL must be a jdbc:postgresql:// URL");
            } else if (!SSL_MODE.matcher(url).find()) {
                problems.add("DB_URL must require SSL (sslmode=require, verify-ca or verify-full)");
            }
        }
        String token = env.getProperty("tabletap.metrics.token");
        if (!blank(token) && token.length() < MIN_METRICS_TOKEN) {
            problems.add("METRICS_TOKEN must be at least " + MIN_METRICS_TOKEN + " characters");
        }
        String origins = env.getProperty("tabletap.web.allowed-origins");
        if (!blank(origins)) {
            for (String origin : origins.split(",")) {
                String o = origin.trim();
                if (!o.startsWith("https://") || o.contains("*") || o.endsWith("/")) {
                    problems.add("FRONTEND_ORIGIN must be exact https:// origins without a path or wildcard, not '"
                            + o + "'");
                }
            }
        }
        for (String property : List.of("tabletap.catalog.frontend-base-url", "tabletap.notification.frontend-base-url")) {
            String base = env.getProperty(property);
            if (!blank(base) && !base.startsWith("https://")) {
                problems.add("FRONTEND_BASE_URL must start with https://");
                break;
            }
        }

        String proxySecret = env.getProperty("tabletap.web.trusted-proxy.secret");
        if (!blank(proxySecret) && (proxySecret.length() < 32 || proxySecret.startsWith("$"))) {
            problems.add("TRUSTED_PROXY_SECRET, when set, must be at least 32 characters and must not start with '$'");
        }

        // Development conveniences that must be impossible in production
        if (env.flag("tabletap.identity.dev-secrets")) {
            problems.add("tabletap.identity.dev-secrets must be off (it generates throwaway keys)");
        }
        String sender = env.getProperty("tabletap.notification.sender");
        if (sender == null || !"smtp".equals(sender.trim().toLowerCase(Locale.ROOT))) {
            problems.add("tabletap.notification.sender must be smtp (the console sender logs sign-in codes)");
        }
        if (env.flag("management.tracing.export.otlp.enabled")) {
            problems.add("trace export must stay off in production (TRACING_EXPORT_ENABLED)");
        }
        if (env.flag("springdoc.api-docs.enabled") || env.flag("springdoc.swagger-ui.enabled")) {
            problems.add("API docs (springdoc) must stay off in production");
        }
        return problems;
    }

    /**
     * Values as the app binds them: relaxed names (TABLETAP_IDENTITY_DEVSECRETS sets dev-secrets) and resolved
     * placeholders. A placeholder whose variable is unset (DB_URL in ${DB_URL}) counts as missing.
     */
    private record Settings(Binder binder) {

        String getProperty(String name) {
            String value = binder.bind(name, String.class).orElse(null);
            return value == null || value.contains("${") ? null : value;
        }

        boolean flag(String name) {
            return "true".equalsIgnoreCase(String.valueOf(getProperty(name)).trim());
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** After the configuration files are loaded and after the run-mode check. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
