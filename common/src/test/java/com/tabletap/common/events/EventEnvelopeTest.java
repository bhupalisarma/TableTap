package com.tabletap.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tabletap.common.tenant.RestaurantId;

class EventEnvelopeTest {

    @EventType(name = "SomethingHappened", version = 2)
    record SomethingHappened(String detail) implements DomainEvent {
    }

    record Unannotated() implements DomainEvent {
    }

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);
    private final RestaurantId restaurant = RestaurantId.of(UUID.randomUUID());

    @Test
    void takesTypeAndVersionFromAnnotationAndTimeFromClock() {
        EventEnvelope<SomethingHappened> envelope = EventEnvelope.of(restaurant, new SomethingHappened("x"), clock);

        assertThat(envelope.type()).isEqualTo("SomethingHappened");
        assertThat(envelope.version()).isEqualTo(2);
        assertThat(envelope.restaurantId()).isEqualTo(restaurant.value());
        assertThat(envelope.occurredAt()).isEqualTo(clock.instant());
        assertThat(envelope.eventId()).isNotNull();
    }

    @Test
    void everyEnvelopeGetsItsOwnId() {
        var a = EventEnvelope.of(restaurant, new SomethingHappened("x"), clock);
        var b = EventEnvelope.of(restaurant, new SomethingHappened("x"), clock);
        assertThat(a.eventId()).isNotEqualTo(b.eventId());
    }

    @Test
    void rejectsPayloadWithoutEventType() {
        assertThatThrownBy(() -> EventEnvelope.of(restaurant, new Unannotated(), clock))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("@EventType");
    }

    @Test
    void rejectsMissingFieldsAndBadVersion() {
        assertThatThrownBy(() -> new EventEnvelope<>(UUID.randomUUID(), "T", 1, null, Instant.now(), new SomethingHappened("x")))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new EventEnvelope<>(UUID.randomUUID(), "T", 0, UUID.randomUUID(), Instant.now(), new SomethingHappened("x")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
