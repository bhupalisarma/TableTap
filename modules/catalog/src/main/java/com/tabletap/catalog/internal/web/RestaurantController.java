package com.tabletap.catalog.internal.web;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.catalog.internal.restaurant.RestaurantService;
import com.tabletap.catalog.internal.web.CatalogDtos.RenameRestaurantRequest;
import com.tabletap.catalog.internal.web.CatalogDtos.RestaurantView;
import com.tabletap.common.security.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** The caller's own restaurant: there is no way to name another one. */
@RestController
@RequestMapping("/api/v1/restaurant")
@Tag(name = "Restaurant")
class RestaurantController {

    private final RestaurantService restaurants;
    private final CurrentUser currentUser;

    RestaurantController(RestaurantService restaurants, CurrentUser currentUser) {
        this.restaurants = restaurants;
        this.currentUser = currentUser;
    }

    @Operation(summary = "The signed-in staff member's restaurant (409 RESTAURANT_NOT_READY just after sign-up)")
    @GetMapping
    @PreAuthorize("hasAnyRole('OWNER', 'KITCHEN', 'WAITER')")
    RestaurantView get() {
        return RestaurantView.of(restaurants.get(currentUser.requireRestaurantId()));
    }

    @Operation(summary = "Rename the restaurant")
    @PutMapping
    @PreAuthorize("hasRole('OWNER')")
    RestaurantView rename(@Valid @RequestBody RenameRestaurantRequest request) {
        return RestaurantView.of(restaurants.rename(currentUser.requireRestaurantId(), request.name()));
    }
}
