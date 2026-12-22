package com.tabletap.common.config;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Settings shared by every module. Bound from {@code tabletap.*}; the app fails to start when they
 * are missing or invalid.
 *
 * @param mode run mode, set by the {@code combined} or {@code microservices} Spring profile
 * @param web  browser-facing settings
 */
@Validated
@ConfigurationProperties("tabletap")
public record TabletapProperties(@NotNull RunMode mode, @NotNull @Valid Web web) {

    /** @param allowedOrigins exact origins allowed by CORS (the frontend); no wildcards */
    public record Web(@NotEmpty List<String> allowedOrigins) {
    }
}
