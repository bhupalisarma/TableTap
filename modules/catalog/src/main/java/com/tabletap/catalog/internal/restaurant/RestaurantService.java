package com.tabletap.catalog.internal.restaurant;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.internal.CatalogErrors;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.catalog.RestaurantNamed;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.tenant.RestaurantId;

@Service
public class RestaurantService {

    private final RestaurantRepository restaurants;
    private final MenuVersions menuVersions;
    private final ModuleOutbox outbox;
    private final Clock clock;

    RestaurantService(RestaurantRepository restaurants, MenuVersions menuVersions,
            @Qualifier("catalogOutbox") ModuleOutbox catalogOutbox, Clock clock) {
        this.restaurants = restaurants;
        this.menuVersions = menuVersions;
        this.outbox = catalogOutbox;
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
        // Same transaction (outbox); the version is read under the row lock the increment took (DR-036).
        outbox.append(EventEnvelope.of(restaurantId,
                new RestaurantNamed(name.strip(), menuVersions.current(restaurantId)), clock));
        return restaurant;
    }
}
