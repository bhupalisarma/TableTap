package com.tabletap.catalog.internal.config;

import java.net.URI;
import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import com.tabletap.common.ratelimit.RateLimitPolicy;

/**
 * Catalog settings ({@code tabletap.catalog.*}).
 *
 * @param frontendBaseUrl            web app URL; a table's QR code encodes {@code <frontendBaseUrl>/t/<token>}
 * @param tableLookupsPerIpPerMinute limit on the public table lookup behind a scanned QR code
 * @param menuImport                 limits on the CSV menu import
 */
@Validated
@ConfigurationProperties("tabletap.catalog")
public record CatalogProperties(@NotBlank String frontendBaseUrl,
        @DefaultValue("60") @Min(1) int tableLookupsPerIpPerMinute,
        @DefaultValue @NotNull @Valid MenuImport menuImport) {

    /**
     * Chosen defaults, not measurements.
     *
     * @param maxBytes            largest CSV file accepted
     * @param maxRows             most dishes (rows after the header) in one file
     * @param requestsPerHour     previews and imports per restaurant per hour
     */
    public record MenuImport(@DefaultValue("262144") @Min(1) @Max(4_194_304) int maxBytes,
            @DefaultValue("500") @Min(1) @Max(5_000) int maxRows,
            @DefaultValue("30") @Min(1) int requestsPerHour) {
    }

    /** For tests and code that do not configure the import: the defaults. */
    public CatalogProperties(String frontendBaseUrl, int tableLookupsPerIpPerMinute) {
        this(frontendBaseUrl, tableLookupsPerIpPerMinute, new MenuImport(262_144, 500, 30));
    }

    @ConstructorBinding
    public CatalogProperties {
        menuImport = menuImport == null ? new MenuImport(262_144, 500, 30) : menuImport;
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

    /** Menu previews and imports, per restaurant: parsing and validating a file is the costly part. */
    public RateLimitPolicy menuImportPolicy() {
        return new RateLimitPolicy("menu-import-per-restaurant", menuImport.requestsPerHour(), Duration.ofHours(1));
    }

    /** The URL a table's QR code points at. */
    public String tableUrl(String qrToken) {
        return frontendBaseUrl + "/t/" + qrToken;
    }
}
