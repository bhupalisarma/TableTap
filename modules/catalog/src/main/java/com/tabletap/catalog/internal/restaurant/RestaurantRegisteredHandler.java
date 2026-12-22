package com.tabletap.catalog.internal.restaurant;

import java.sql.Timestamp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.tabletap.catalog.CatalogModule;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.common.persistence.ProcessedEvents;

/** Creates the restaurant record when identity announces an owner sign-up. Idempotent. */
@Component
class RestaurantRegisteredHandler implements EventHandler<RestaurantRegistered> {

    private static final Logger log = LoggerFactory.getLogger(RestaurantRegisteredHandler.class);

    private final ProcessedEvents processed;
    private final JdbcTemplate jdbc;

    RestaurantRegisteredHandler(ProcessedEvents processed, JdbcTemplate jdbc) {
        this.processed = processed;
        this.jdbc = jdbc;
    }

    @Override
    public Class<RestaurantRegistered> eventClass() {
        return RestaurantRegistered.class;
    }

    @Override
    public String consumerName() {
        return "catalog.restaurant-registered";
    }

    @Override
    public void handle(EventEnvelope<RestaurantRegistered> event) {
        boolean created = processed.runOnce(CatalogModule.SCHEMA_REF, consumerName(), event.eventId(), () -> {
            Timestamp at = Timestamp.from(event.occurredAt());
            // "on conflict do nothing" as a second guard: the restaurant ID is the natural key.
            jdbc.update("""
                    insert into catalog.restaurants (id, name, owner_user_id, created_at, updated_at)
                    values (?, ?, ?, ?, ?) on conflict (id) do nothing""",
                    event.restaurantId(), event.payload().restaurantName(), event.payload().ownerUserId(), at, at);
        });
        log.info("Restaurant {} {}", event.restaurantId(), created ? "created" : "already created");
    }
}
