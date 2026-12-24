package com.tabletap.platform.microservices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import org.junit.jupiter.api.Test;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventSubscriptions;
import com.tabletap.common.events.KnownEvents;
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

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static ObjectProvider<EventHandler<?>> handlers(StaticListableBeanFactory beans) {
        return (ObjectProvider) beans.getBeanProvider(EventHandler.class);
    }

    @Test
    void everyServiceDeclaresEveryConsumersQueueNotOnlyItsOwn() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("own", new Handler("catalog.restaurant-registered"));
        MicroservicesProperties properties = new MicroservicesProperties(null, null, null);

        Declarables topology = new MicroservicesModeConfiguration().eventTopology(handlers(beans), properties);

        assertThat(topology.getDeclarablesByType(Queue.class)).extracting(Queue::getName)
                .contains("tabletap.notification.otp-email", "tabletap.realtime.order-placed",
                        "tabletap.identity.restaurant-named", "tabletap.notification.otp-email.dlq")
                .hasSize(EventSubscriptions.ALL.size() * 2);
        assertThat(topology.getDeclarablesByType(Binding.class))
                .anySatisfy(b -> {
                    assertThat(b.getDestination()).isEqualTo("tabletap.realtime.order-placed");
                    assertThat(b.getRoutingKey()).isEqualTo("OrderPlaced.v1");
                    assertThat(b.getExchange()).isEqualTo("tabletap.events");
                });
    }

    @Test
    void aServiceWhoseConsumerIsNotListedRefusesToStart() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("unlisted", new Handler("catalog.something-new"));

        assertThatThrownBy(() -> new MicroservicesModeConfiguration().eventTopology(handlers(beans),
                new MicroservicesProperties(null, null, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("catalog.something-new");
    }

    @Test
    void everyEventTypeHasAConsumerSoNoneIsUnroutableByDesign() {
        assertThat(EventSubscriptions.consumedEvents()).containsExactlyInAnyOrderElementsOf(KnownEvents.ALL);
    }
}
