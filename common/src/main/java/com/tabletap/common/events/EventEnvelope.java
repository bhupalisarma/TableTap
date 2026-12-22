package com.tabletap.common.events;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.tabletap.common.tenant.RestaurantId;

/**
 * What is actually published: the payload plus the metadata every consumer needs. Serialised as JSON.
 *
 * @param eventId      unique per event; consumers record it to ignore duplicate deliveries
 * @param type         wire name from {@link EventType#name()}
 * @param version      schema version from {@link EventType#version()}
 * @param restaurantId tenant the event belongs to
 * @param occurredAt   when the business change happened
 * @param payload      the event itself
 */
public record EventEnvelope<T extends DomainEvent>(
        UUID eventId, String type, int version, UUID restaurantId, Instant occurredAt, T payload) {

    public EventEnvelope {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(restaurantId, "restaurantId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(payload, "payload");
        if (version < 1) {
            throw new IllegalArgumentException("version must be >= 1");
        }
    }

    public static <T extends DomainEvent> EventEnvelope<T> of(RestaurantId restaurantId, T payload, Clock clock) {
        EventType meta = typeOf(payload.getClass());
        return new EventEnvelope<>(UUID.randomUUID(), meta.name(), meta.version(), restaurantId.value(),
                clock.instant(), payload);
    }

    /** The {@link EventType} of a payload class; fails fast if the annotation is missing. */
    public static EventType typeOf(Class<? extends DomainEvent> payloadClass) {
        EventType meta = payloadClass.getAnnotation(EventType.class);
        if (meta == null) {
            throw new IllegalArgumentException(payloadClass.getName() + " is not annotated with @EventType");
        }
        return meta;
    }
}
