package com.tabletap.platform.microservices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.identity.RestaurantRegistered;

class RabbitTopologyTest {

    record Handler(String consumerName) implements EventHandler<RestaurantRegistered> {
        @Override
        public Class<RestaurantRegistered> eventClass() {
            return RestaurantRegistered.class;
        }

        @Override
        public void handle(EventEnvelope<RestaurantRegistered> event) {
        }
    }

    @Test
    void namesQueuesAndRoutingKeys() {
        Handler handler = new Handler("catalog.restaurant-registered");

        assertThat(RabbitTopology.routingKey(handler)).isEqualTo("RestaurantRegistered.v1");
        assertThat(RabbitTopology.queue(handler.consumerName())).isEqualTo("tabletap.catalog.restaurant-registered");
        assertThat(RabbitTopology.deadLetterQueue(handler.consumerName()))
                .isEqualTo("tabletap.catalog.restaurant-registered.dlq");
        assertThat(RabbitTopology.deadLetterExchange("tabletap.events")).isEqualTo("tabletap.events.dlx");
    }

    @Test
    void refusesTwoConsumersSharingAQueue() {
        assertThatThrownBy(() -> RabbitTopology.requireUniqueConsumerNames(List.of(new Handler("a"), new Handler("a"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("share the consumerName 'a'");
        RabbitTopology.requireUniqueConsumerNames(List.of(new Handler("a"), new Handler("b")));
    }

    @Test
    void refusesNamesThatAreNotSafeQueueNames() {
        assertThatThrownBy(() -> RabbitTopology.requireUniqueConsumerNames(List.of(new Handler("a b"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("invalid consumerName");
    }
}
