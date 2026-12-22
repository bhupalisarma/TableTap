package com.tabletap.catalog.internal.restaurant;

import java.time.Clock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.internal.CatalogErrors;
import com.tabletap.common.tenant.RestaurantId;

@Service
public class RestaurantService {

    private final RestaurantRepository restaurants;
    private final MenuVersions menuVersions;
    private final Clock clock;

    RestaurantService(RestaurantRepository restaurants, MenuVersions menuVersions, Clock clock) {
        this.restaurants = restaurants;
        this.menuVersions = menuVersions;
        this.clock = clock;
    }

    /**
     * The caller's restaurant. Throws RESTAURANT_NOT_READY in the short window between sign-up and the
     * catalog processing RestaurantRegistered: clients retry.
     */
    @Transactional(readOnly = true)
    public Restaurant get(RestaurantId restaurantId) {
        return restaurants.findById(restaurantId.value()).orElseThrow(CatalogErrors::restaurantNotReady);
    }

    /** Fails with RESTAURANT_NOT_READY unless the restaurant exists; call before creating its rows. */
    public void requireExists(RestaurantId restaurantId) {
        if (!restaurants.existsById(restaurantId.value())) {
            throw CatalogErrors.restaurantNotReady();
        }
    }

    @Transactional
    public Restaurant rename(RestaurantId restaurantId, String name) {
        Restaurant restaurant = restaurants.findById(restaurantId.value()).orElseThrow(CatalogErrors::restaurantNotReady);
        restaurant.rename(name.strip(), clock.instant());
        menuVersions.increment(restaurantId); // the menu shows the restaurant's name
        return restaurant;
    }
}
