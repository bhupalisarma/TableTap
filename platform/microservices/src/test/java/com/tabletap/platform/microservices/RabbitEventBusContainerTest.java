package com.tabletap.platform.microservices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

/** The RabbitMQ event bus against a real broker: delivery, fan-out to consumers, retry and dead-lettering. */
@Tag("containers")
class RabbitEventBusContainerTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final MicroservicesProperties.Events settings = new MicroservicesProperties.Events(
            "tabletap.test." + run, 3, Duration.ofMillis(50), 2.0, Duration.ofMillis(200), 1, Duration.ofSeconds(5));
    private CachingConnectionFactory connectionFactory;
    private RabbitAdmin admin;
    private RabbitEventConsumers consumers;
    private RabbitEventBus bus;

    class Recording implements EventHandler<RestaurantRegistered> {
        final String name;
        final Consumer<EventEnvelope<RestaurantRegistered>> action;
        final List<EventEnvelope<RestaurantRegistered>> received = new CopyOnWriteArrayList<>();
        final AtomicInteger calls = new AtomicInteger();

        Recording(String name, Consumer<EventEnvelope<RestaurantRegistered>> action) {
            this.name = name + "-" + run;
            this.action = action;
        }

        @Override
        public Class<RestaurantRegistered> eventClass() {
            return RestaurantRegistered.class;
        }

        @Override
        public void handle(EventEnvelope<RestaurantRegistered> event) {
            calls.incrementAndGet();
            action.accept(event);
            received.add(event);
        }

        @Override
        public String consumerName() {
            return name;
        }
    }

    @BeforeEach
    void connect() {
        connectionFactory = TestBrokers.rabbitConnectionFactory();
        admin = new RabbitAdmin(connectionFactory);
        bus = new RabbitEventBus(new RabbitTemplate(connectionFactory), json, settings, () -> { });
    }

    @AfterEach
    void cleanUp() {
        if (consumers != null) {
            consumers.stop();
        }
        for (String suffix : List.of("first", "second", "failing")) {
            admin.deleteQueue(RabbitTopology.queue(suffix + "-" + run));
            admin.deleteQueue(RabbitTopology.deadLetterQueue(suffix + "-" + run));
        }
        admin.deleteExchange(settings.exchange());
        admin.deleteExchange(RabbitTopology.deadLetterExchange(settings.exchange()));
        connectionFactory.destroy();
    }

    private void start(Recording... handlers) {
        RabbitTopology.declareNow(admin, RabbitTopology.declarablesFor(List.of(handlers), settings.exchange()));
        consumers = new RabbitEventConsumers(() -> List.of(handlers), connectionFactory, json, settings);
        consumers.start();
    }

    private EventEnvelope<RestaurantRegistered> event(String name) {
        return EventEnvelope.of(RestaurantId.of(UUID.randomUUID()), new RestaurantRegistered(name, UUID.randomUUID()),
                Clock.systemUTC());
    }

    @Test
    void everyConsumerGetsEachEventOnceAsPublished() {
        Recording first = new Recording("first", e -> { });
        Recording second = new Recording("second", e -> { });
        start(first, second);
        var a = event("a");
        var b = event("b");

        bus.publish(a);
        bus.publish(b);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(first.received).containsExactly(a, b);
            assertThat(second.received).containsExactly(a, b);
        });
    }

    @Test
    void eventsPublishedWhileAConsumerIsDownWaitInItsQueue() {
        Recording first = new Recording("first", e -> { });
        start(first);
        consumers.stop();
        var waiting = event("while down");

        bus.publish(waiting);
        start(first);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(first.received).containsExactly(waiting));
    }

    @Test
    void aFailingConsumerIsRetriedThenItsMessageIsDeadLetteredWithoutBlockingOthers() {
        Recording failing = new Recording("failing", e -> {
            if (e.payload().restaurantName().equals("poison")) {
                throw new IllegalStateException("cannot handle");
            }
        });
        Recording healthy = new Recording("first", e -> { });
        start(failing, healthy);
        var poison = event("poison");
        var fine = event("fine");

        bus.publish(poison);
        bus.publish(fine);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(failing.received).containsExactly(fine);
            assertThat(healthy.received).containsExactly(poison, fine);
        });
        RabbitTemplate reader = new RabbitTemplate(connectionFactory);
        Message deadLettered = await().atMost(Duration.ofSeconds(10))
                .until(() -> reader.receive(RabbitTopology.deadLetterQueue(failing.name)), m -> m != null);
        assertThat(deadLettered.getMessageProperties().getMessageId()).isEqualTo(poison.eventId().toString());
        assertThat(failing.calls).as("tried maxAttempts times, then one success for the next event")
                .hasValue(settings.maxAttempts() + 1);
    }
}
