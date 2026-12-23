package com.tabletap.catalog.internal.restaurant;

import java.sql.Timestamp;
import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.tabletap.catalog.CatalogModule;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.catalog.RestaurantNamed;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.common.persistence.ProcessedEvents;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.tenant.RestaurantId;

/** Creates the restaurant record when identity announces an owner sign-up. Idempotent. */
@Component
class RestaurantRegisteredHandler implements EventHandler<RestaurantRegistered> {

    private static final Logger log = LoggerFactory.getLogger(RestaurantRegisteredHandler.class);

    private final ProcessedEvents processed;
    private final JdbcTemplate jdbc;
    private final ModuleOutbox outbox;
    private final Clock clock;

    RestaurantRegisteredHandler(ProcessedEvents processed, JdbcTemplate jdbc,
            @Qualifier("catalogOutbox") ModuleOutbox catalogOutbox, Clock clock) {
        this.processed = processed;
        this.jdbc = jdbc;
        this.outbox = catalogOutbox;
        this.clock = clock;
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
            int inserted = jdbc.update("""
                    insert into catalog.restaurants (id, name, owner_user_id, created_at, updated_at)
                    values (?, ?, ?, ?, ?) on conflict (id) do nothing""",
                    event.restaurantId(), event.payload().restaurantName(), event.payload().ownerUserId(), at, at);
            if (inserted == 1) {
                // Version 0, the new restaurant's menu version (DR-036).
                outbox.append(EventEnvelope.of(RestaurantId.of(event.restaurantId()),
                        new RestaurantNamed(event.payload().restaurantName(), 0), clock));
            }
        });
        log.info("Restaurant {} {}", event.restaurantId(), created ? "created" : "already created");
    }
}
