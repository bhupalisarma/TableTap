package com.tabletap.realtime.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.security.Role;
import com.tabletap.common.tenant.RestaurantId;

class TopicAccessTest {

    private static final UUID R = UUID.randomUUID();
    private static final UUID TABLE = UUID.randomUUID();

    @Test
    void parsesOnlyKnownTopics() {
        assertThat(TopicAccess.parse("/topic/restaurants/" + R + "/kitchen")).get()
                .extracting(TopicAccess.Topic::kind).isEqualTo(TopicAccess.Kind.KITCHEN);
        assertThat(TopicAccess.parse("/topic/restaurants/" + R + "/tables/" + TABLE)).get()
                .extracting(TopicAccess.Topic::tableId).isEqualTo(TABLE);
        assertThat(TopicAccess.parse(null)).isEmpty();
        assertThat(TopicAccess.parse("/topic/restaurants/" + R + "/kitchen/extra")).isEmpty();
        assertThat(TopicAccess.parse("/topic/restaurants/" + R + "/*")).isEmpty();
        assertThat(TopicAccess.parse("/topic/restaurants/**")).isEmpty();
        assertThat(TopicAccess.parse("/topic/restaurants/not-a-uuid-not-a-uuid-not-a-uuid-xxxx/kitchen")).isEmpty();
        assertThat(TopicAccess.parse("/user/queue/x")).isEmpty();
    }

    @Test
    void rolesMapToTopics() {
        assertThat(allowed(Role.KITCHEN, "kitchen")).isTrue();
        assertThat(allowed(Role.OWNER, "kitchen")).isTrue();
        assertThat(allowed(Role.WAITER, "kitchen")).isFalse();
        assertThat(allowed(Role.DINER, "kitchen")).isFalse();

        assertThat(allowed(Role.WAITER, "waiters")).isTrue();
        assertThat(allowed(Role.OWNER, "waiters")).isTrue();
        assertThat(allowed(Role.KITCHEN, "waiters")).isFalse();
        assertThat(allowed(Role.DINER, "waiters")).isFalse();

        for (Role role : Role.values()) {
            assertThat(allowed(role, "menu")).as(role.name()).isTrue();
        }

        assertThat(allowed(Role.WAITER, "tables/" + TABLE)).isTrue();
        assertThat(allowed(Role.OWNER, "tables/" + TABLE)).isTrue();
        assertThat(allowed(Role.KITCHEN, "tables/" + TABLE)).isFalse();
        assertThat(allowed(Role.DINER, "tables/" + TABLE)).as("own table").isTrue();
        assertThat(allowed(Role.DINER, "tables/" + UUID.randomUUID())).as("other table").isFalse();
    }

    @Test
    void neverAnotherRestaurant() {
        for (Role role : Role.values()) {
            AuthenticatedUser user = user(role, RestaurantId.of(UUID.randomUUID()));
            for (String suffix : new String[] {"kitchen", "waiters", "menu", "tables/" + TABLE}) {
                assertThat(TopicAccess.allowed(user, topic(suffix))).as(role + " " + suffix).isFalse();
            }
        }
    }

    private static boolean allowed(Role role, String suffix) {
        return TopicAccess.allowed(user(role, RestaurantId.of(R)), topic(suffix));
    }

    private static TopicAccess.Topic topic(String suffix) {
        return TopicAccess.parse("/topic/restaurants/" + R + "/" + suffix).orElseThrow();
    }

    private static AuthenticatedUser user(Role role, RestaurantId restaurant) {
        boolean diner = role == Role.DINER;
        return new AuthenticatedUser(UUID.randomUUID(), restaurant, role,
                diner ? Optional.of(TABLE) : Optional.empty(), diner ? Optional.of(1L) : Optional.empty(), "jti");
    }
}
