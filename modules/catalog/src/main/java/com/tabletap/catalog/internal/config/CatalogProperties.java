package com.tabletap.catalog.internal.config;

import java.net.URI;
import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import com.tabletap.common.ratelimit.RateLimitPolicy;

/**
 * Catalog settings ({@code tabletap.catalog.*}).
 *
 * @param frontendBaseUrl            web app URL; a table's QR code encodes {@code <frontendBaseUrl>/t/<token>}
 * @param tableLookupsPerIpPerMinute limit on the public table lookup behind a scanned QR code
 */
@Validated
@ConfigurationProperties("tabletap.catalog")
public record CatalogProperties(@NotBlank String frontendBaseUrl,
        @DefaultValue("60") @Min(1) int tableLookupsPerIpPerMinute) {

    public CatalogProperties {
        if (frontendBaseUrl != null && !frontendBaseUrl.isBlank()) {
            URI uri = URI.create(frontendBaseUrl.trim());
            if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme()) || uri.getHost() == null) {
                throw new IllegalArgumentException("tabletap.catalog.frontend-base-url (FRONTEND_BASE_URL) must be an "
                        + "http(s) URL, got: " + frontendBaseUrl);
            }
            frontendBaseUrl = frontendBaseUrl.trim().replaceAll("/+$", "");
        }
    }

    /**
     * The landing page of a scanned QR code looks the table up before anyone signs in. Tokens carry 128
     * random bits, so guessing is hopeless anyway; the limit keeps scanners away from the database.
     */
    public RateLimitPolicy tableLookupPolicy() {
        return new RateLimitPolicy("table-lookup-per-ip", tableLookupsPerIpPerMinute, Duration.ofMinutes(1));
    }

    /** The URL a table's QR code points at. */
    public String tableUrl(String qrToken) {
        return frontendBaseUrl + "/t/" + qrToken;
    }
}
