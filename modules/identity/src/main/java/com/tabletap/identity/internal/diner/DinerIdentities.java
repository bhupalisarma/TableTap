package com.tabletap.identity.internal.diner;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** A diner's verified email, per restaurant (one restaurant never sees another's diners). */
@Component
class DinerIdentities {

    private final JdbcTemplate jdbc;

    DinerIdentities(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Creates or refreshes the identity in one statement, safe under concurrent verifications. */
    UUID recordVerified(UUID restaurantId, String email, Instant now) {
        return jdbc.queryForObject("""
                insert into identity.diner_identities (id, restaurant_id, email, created_at, last_verified_at)
                values (?, ?, ?, ?, ?)
                on conflict (restaurant_id, email) do update set last_verified_at = excluded.last_verified_at
                returning id
                """, UUID.class, UUID.randomUUID(), restaurantId, email, Timestamp.from(now), Timestamp.from(now));
    }
}
