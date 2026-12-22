package com.tabletap.catalog.internal.restaurant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.common.tenant.RestaurantId;

/**
 * The version of each restaurant's diner-facing menu. Every change a diner could see increments it in
 * the same transaction as the change; the menu cache is keyed by it (see {@code MenuQueries}).
 */
@Component
public class MenuVersions {

    private final JdbcTemplate jdbc;

    MenuVersions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void increment(RestaurantId restaurantId) {
        jdbc.update("update catalog.restaurants set menu_version = menu_version + 1 where id = ?", restaurantId.value());
    }

    /** @return the current version, or -1 if the restaurant does not exist (yet) */
    public long current(RestaurantId restaurantId) {
        return jdbc.query("select menu_version from catalog.restaurants where id = ?",
                rs -> rs.next() ? rs.getLong(1) : -1L, restaurantId.value());
    }
}
