package com.tabletap.common.config;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Stops startup immediately, with an actionable message, when no run mode is configured (without it,
 * a forgotten {@code SPRING_PROFILES_ACTIVE} surfaces later as an obscure datasource error), or when the
 * {@code prod} profile is combined with a development profile, which could enable development-only
 * behaviour such as logging one-time codes.
 */
public class RunModeCheck implements EnvironmentPostProcessor {

    static final String PROPERTY = "tabletap.mode";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        List<String> active = Arrays.asList(environment.getActiveProfiles());
        if (active.contains("prod") && (active.contains("local") || active.contains("test"))) {
            throw new IllegalStateException("The prod profile cannot be combined with local or test. Active profiles: "
                    + active);
        }
        String mode = environment.getProperty(PROPERTY);
        if (mode == null || mode.isBlank()) {
            throw new IllegalStateException("No run mode configured (" + PROPERTY + " is not set). Activate a mode "
                    + "profile, e.g. SPRING_PROFILES_ACTIVE=combined,local for development or combined,prod when "
                    + "hosted. Active profiles: " + Arrays.toString(environment.getActiveProfiles()));
        }
        try {
            RunMode.valueOf(mode.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Unknown run mode '" + mode + "'; expected one of "
                    + Arrays.toString(RunMode.values()).toLowerCase(Locale.ROOT), e);
        }
    }
}
