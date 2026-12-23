package com.tabletap.ordering.internal.order;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.common.tenant.RestaurantId;

/**
 * Hands out order numbers per restaurant (DR-037). The increment locks the restaurant's counter row until the
 * order's transaction ends, so concurrent placements get distinct, consecutive numbers; a rolled-back placement
 * gives its number back, so no order is ever left without one and no two orders share one.
 */
@Component
class OrderNumbers {

    private final JdbcTemplate jdbc;

    OrderNumbers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    long next(RestaurantId restaurantId) {
        Long number = jdbc.queryForObject("""
                insert into ordering.order_numbers (restaurant_id, last_number) values (?, 1)
                on conflict (restaurant_id) do update set last_number = order_numbers.last_number + 1
                returning last_number""", Long.class, restaurantId.value());
        return number == null ? 0 : number;
    }
}
