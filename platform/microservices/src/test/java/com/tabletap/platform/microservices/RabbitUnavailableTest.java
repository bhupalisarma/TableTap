package com.tabletap.platform.microservices;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import com.tabletap.common.events.EventBusUnavailableException;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

/** An unreachable broker is reported as the bus being unavailable, so the outbox waits instead of parking. */
class RabbitUnavailableTest {

    @Test
    void anUnreachableBrokerIsReportedAsTheBusBeingUnavailable() {
        CachingConnectionFactory factory = new CachingConnectionFactory("127.0.0.1", 1);
        factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.SIMPLE);
        factory.setConnectionTimeout(500);
        try {
            RabbitEventBus bus = new RabbitEventBus(new RabbitTemplate(factory), JsonMapper.builder().build(),
                    new MicroservicesProperties.Events("tabletap.events", 4, Duration.ofMillis(500), 2.0,
                            Duration.ofSeconds(10), 2, Duration.ofSeconds(1)), () -> { });
            var event = EventEnvelope.of(RestaurantId.of(UUID.randomUUID()),
                    new RestaurantRegistered("Spice Route", UUID.randomUUID()), Clock.systemUTC());

            assertThatThrownBy(() -> bus.publish(event)).isInstanceOf(EventBusUnavailableException.class);
        } finally {
            factory.destroy();
        }
    }
}
