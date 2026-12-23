package com.tabletap.catalog.internal.web;

import java.io.IOException;
import java.io.InputStream;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.catalog.internal.config.CatalogProperties;
import com.tabletap.catalog.internal.menu.MenuImport;
import com.tabletap.common.error.ApiException;
import com.tabletap.common.error.ErrorCodes;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.security.CurrentUser;
import com.tabletap.common.tenant.RestaurantId;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Bulk menu import from a CSV file (owner only). The file is the request body (any content type, e.g.
 * {@code text/csv}), UTF-8. Preview first: it lists every error with its row number and saves nothing. Then
 * send the same file to import it: it is validated again and saved in one transaction, or not at all.
 * Both count against one rate limit per restaurant.
 */
@RestController
@RequestMapping("/api/v1/menu/import")
@Tag(name = "Menu")
class MenuImportController {

    private final MenuImport menuImport;
    private final CatalogProperties properties;
    private final RateLimiter rateLimiter;
    private final CurrentUser currentUser;

    MenuImportController(MenuImport menuImport, CatalogProperties properties, RateLimiter rateLimiter,
            CurrentUser currentUser) {
        this.menuImport = menuImport;
        this.properties = properties;
        this.rateLimiter = rateLimiter;
        this.currentUser = currentUser;
    }

    @Operation(summary = "Check a CSV menu file: every error with its row number, and what importing would do; "
            + "saves nothing")
    @PostMapping("/preview")
    @PreAuthorize("hasRole('OWNER')")
    MenuImport.Preview preview(HttpServletRequest request, InputStream body) throws IOException {
        RestaurantId restaurantId = limited();
        return menuImport.preview(restaurantId, read(request, body), properties.menuImport().maxRows());
    }

    @Operation(summary = "Import a CSV menu file: all of it in one transaction, or nothing if any row has an error "
            + "(400 MENU_IMPORT_INVALID, with every error in details.errors). Dishes are matched by section and "
            + "name, so importing the same file again creates no duplicates")
    @PostMapping
    @PreAuthorize("hasRole('OWNER')")
    MenuImport.Summary importMenu(HttpServletRequest request, InputStream body) throws IOException {
        RestaurantId restaurantId = limited();
        return menuImport.importMenu(restaurantId, read(request, body), properties.menuImport().maxRows());
    }

    private RestaurantId limited() {
        RestaurantId restaurantId = currentUser.requireRestaurantId();
        rateLimiter.enforce(properties.menuImportPolicy(), restaurantId.value().toString());
        return restaurantId;
    }

    /** Reads at most maxBytes; a larger file is refused without reading the rest. */
    private byte[] read(HttpServletRequest request, InputStream body) throws IOException {
        int max = properties.menuImport().maxBytes();
        if (request.getContentLengthLong() > max) {
            throw tooLarge(max);
        }
        byte[] bytes = body.readNBytes(max + 1);
        if (bytes.length > max) {
            throw tooLarge(max);
        }
        return bytes;
    }

    private static ApiException tooLarge(int max) {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, ErrorCodes.PAYLOAD_TOO_LARGE,
                "The file is larger than " + max / 1024 + " KiB; split it into smaller files");
    }
}
