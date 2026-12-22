package com.tabletap.catalog.internal.web;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.api.TableRef;
import com.tabletap.catalog.internal.CatalogErrors;
import com.tabletap.catalog.internal.config.CatalogProperties;
import com.tabletap.catalog.internal.restaurant.RestaurantService;
import com.tabletap.catalog.internal.web.CatalogDtos.PublicTableView;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.web.ClientIp;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Unauthenticated: the page a scanned QR code opens greets the diner before they sign in. */
@RestController
@Tag(name = "Tables")
class PublicTableController {

    private final TableDirectory directory;
    private final RestaurantService restaurants;
    private final RateLimiter rateLimiter;
    private final CatalogProperties properties;

    PublicTableController(TableDirectory directory, RestaurantService restaurants, RateLimiter rateLimiter,
            CatalogProperties properties) {
        this.directory = directory;
        this.restaurants = restaurants;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
    }

    @Operation(summary = "Restaurant name and table label for a QR token (no sign-in needed)")
    @GetMapping("/api/v1/public/tables/{tableToken}")
    PublicTableView lookup(@PathVariable String tableToken, HttpServletRequest http) {
        rateLimiter.enforce(properties.tableLookupPolicy(), ClientIp.of(http));
        TableRef table = directory.findByToken(tableToken).orElseThrow(CatalogErrors::tableNotFound);
        return new PublicTableView(restaurants.get(table.restaurantId()).name(), table.label());
    }
}
