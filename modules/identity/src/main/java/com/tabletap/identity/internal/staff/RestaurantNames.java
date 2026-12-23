package com.tabletap.identity.internal.staff;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.catalog.RestaurantNamed;
import com.tabletap.common.persistence.ProcessedEvents;
import com.tabletap.identity.IdentityModule;

/**
 * Identity's copy of restaurant names (DR-036): recorded at sign-up, then kept from catalog's RestaurantNamed
 * events, which win over the sign-up value and over older names.
 */
@Component
public class RestaurantNames implements EventHandler<RestaurantNamed> {

    /** Below any catalog version: catalog's first event (version 0 or more) replaces the sign-up value. */
    private static final long SIGN_UP_VERSION = -1;

    private final JdbcTemplate jdbc;
    private final ProcessedEvents processed;
    private final Clock clock;

    RestaurantNames(JdbcTemplate jdbc, ProcessedEvents processed, Clock clock) {
        this.jdbc = jdbc;
        this.processed = processed;
        this.clock = clock;
    }

    /** The name of this restaurant, if known. Never looks at any other restaurant. */
    public Optional<String> find(UUID restaurantId) {
        List<String> names = jdbc.queryForList("select name from identity.restaurant_names where restaurant_id = ?",
                String.class, restaurantId);
        return names.stream().findFirst();
    }

    /** At sign-up, in its transaction: the name the owner typed, until catalog's event arrives. */
    void recordAtSignUp(UUID restaurantId, String name) {
        upsert(restaurantId, name, SIGN_UP_VERSION);
    }

    @Override
    public Class<RestaurantNamed> eventClass() {
        return RestaurantNamed.class;
    }

    @Override
    public String consumerName() {
        return "identity.restaurant-named";
    }

    @Override
    public void handle(EventEnvelope<RestaurantNamed> event) {
        processed.runOnce(IdentityModule.SCHEMA_REF, consumerName(), event.eventId(),
                () -> upsert(event.restaurantId(), event.payload().name(), event.payload().version()));
    }

    private void upsert(UUID restaurantId, String name, long version) {
        jdbc.update("""
                insert into identity.restaurant_names (restaurant_id, name, version, updated_at)
                values (?, ?, ?, ?)
                on conflict (restaurant_id) do update set name = excluded.name, version = excluded.version,
                    updated_at = excluded.updated_at
                where excluded.version > restaurant_names.version""",
                restaurantId, name, version, Timestamp.from(clock.instant()));
    }
}
