package com.tabletap.platform.inmemory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventType;
import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

class InMemoryEventBusTest {

    @EventType(name = "ThingDone")
    record ThingDone(UUID thingId, List<String> items, Instant at) implements DomainEvent {
    }

    @EventType(name = "ThingDone", version = 2)
    record ThingDoneV2(UUID thingId) implements DomainEvent {
    }

    @EventType(name = "OtherThing")
    record OtherThing(String x) implements DomainEvent {
    }

    record NotAnEvent() implements DomainEvent {
    }

    static class Recorder<T extends DomainEvent> implements EventHandler<T> {
        final Class<T> type;
        final List<EventEnvelope<T>> received = new CopyOnWriteArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final int failuresBeforeSuccess;

        Recorder(Class<T> type, int failuresBeforeSuccess) {
            this.type = type;
            this.failuresBeforeSuccess = failuresBeforeSuccess;
        }

        @Override
        public Class<T> eventClass() {
            return type;
        }

        @Override
        public void handle(EventEnvelope<T> event) {
            if (calls.incrementAndGet() <= failuresBeforeSuccess) {
                throw new IllegalStateException("simulated failure " + calls.get());
            }
            received.add(event);
        }
    }

    private static final InMemoryProperties.Events FAST = new InMemoryProperties.Events(3, Duration.ofMillis(10), 2.0, 2);
    private final JsonMapper json = JsonMapper.builder().build();
    private final RestaurantId restaurant = RestaurantId.of(UUID.randomUUID());
    private InMemoryEventBus bus;

    @AfterEach
    void stop() throws InterruptedException {
        if (bus != null) {
            bus.destroy();
        }
    }

    private EventEnvelope<ThingDone> thingDone() {
        return EventEnvelope.of(restaurant,
                new ThingDone(UUID.randomUUID(), List.of("a", "b"), Instant.parse("2026-01-01T00:00:00Z")),
                Clock.systemUTC());
    }

    @Test
    void deliversAJsonRoundTrippedCopyToEveryMatchingHandler() {
        var first = new Recorder<>(ThingDone.class, 0);
        var second = new Recorder<>(ThingDone.class, 0);
        bus = new InMemoryEventBus(List.of(first, second), json, FAST);
        EventEnvelope<ThingDone> event = thingDone();

        bus.publish(event);

        await().atMost(Duration.ofSeconds(5)).until(() -> first.received.size() == 1 && second.received.size() == 1);
        EventEnvelope<ThingDone> got = first.received.getFirst();
        assertThat(got).isEqualTo(event);
        assertThat(got).isNotSameAs(event);
        assertThat(got.payload()).isNotSameAs(event.payload());
        assertThat(got.payload()).isNotSameAs(second.received.getFirst().payload());
    }

    @Test
    void onlyHandlersForTheSameTypeAndVersionReceiveTheEvent() throws InterruptedException {
        var v1 = new Recorder<>(ThingDone.class, 0);
        var v2 = new Recorder<>(ThingDoneV2.class, 0);
        var other = new Recorder<>(OtherThing.class, 0);
        bus = new InMemoryEventBus(List.of(v1, v2, other), json, FAST);

        bus.publish(thingDone());

        await().atMost(Duration.ofSeconds(5)).until(() -> v1.received.size() == 1);
        Thread.sleep(100);
        assertThat(v2.calls).hasValue(0);
        assertThat(other.calls).hasValue(0);
    }

    @Test
    void retriesWithBackoffUntilTheHandlerSucceeds() {
        var flaky = new Recorder<>(ThingDone.class, 2);
        bus = new InMemoryEventBus(List.of(flaky), json, FAST);

        bus.publish(thingDone());

        await().atMost(Duration.ofSeconds(5)).until(() -> flaky.received.size() == 1);
        assertThat(flaky.calls).hasValue(3);
        assertThat(bus.deadLetters()).isEmpty();
    }

    @Test
    void deadLettersAfterTheLastAttemptWithoutAffectingOtherHandlers() throws InterruptedException {
        var broken = new Recorder<>(ThingDone.class, Integer.MAX_VALUE);
        var healthy = new Recorder<>(ThingDone.class, 0);
        bus = new InMemoryEventBus(List.of(broken, healthy), json, FAST);
        EventEnvelope<ThingDone> event = thingDone();

        bus.publish(event);

        await().atMost(Duration.ofSeconds(5)).until(() -> bus.deadLetters().size() == 1);
        assertThat(healthy.received).hasSize(1);
        Thread.sleep(100);
        assertThat(broken.calls).hasValue(FAST.maxAttempts());
        InMemoryEventBus.DeadLetter dead = bus.deadLetters().getFirst();
        assertThat(dead.consumer()).isEqualTo("Recorder");
        assertThat(dead.eventJson()).contains(event.eventId().toString());
    }

    @Test
    void refusesHandlersForEventsWithoutEventType() {
        var bad = new Recorder<>(NotAnEvent.class, 0);
        assertThatThrownBy(() -> new InMemoryEventBus(List.of(bad), json, FAST))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
