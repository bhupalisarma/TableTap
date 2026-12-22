package com.tabletap.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tabletap.common.tenant.RestaurantId;

class RealtimeTopicTest {

    private final UUID restaurant = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final RestaurantId id = RestaurantId.of(restaurant);

    @Test
    void destinationsAreScopedToTheRestaurant() {
        UUID table = UUID.fromString("22222222-2222-2222-2222-222222222222");

        assertThat(RealtimeTopic.kitchen(id).destination()).isEqualTo("/topic/restaurants/" + restaurant + "/kitchen");
        assertThat(RealtimeTopic.waiters(id).destination()).isEqualTo("/topic/restaurants/" + restaurant + "/waiters");
        assertThat(RealtimeTopic.table(id, table).destination())
                .isEqualTo("/topic/restaurants/" + restaurant + "/tables/" + table);
    }

    @Test
    void differentRestaurantsNeverShareADestination() {
        RestaurantId other = RestaurantId.of(UUID.randomUUID());
        assertThat(RealtimeTopic.kitchen(id).destination()).isNotEqualTo(RealtimeTopic.kitchen(other).destination());
    }
}
