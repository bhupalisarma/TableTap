package com.tabletap.common.events;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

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
 * @param traceparent  W3C trace context of the request that caused the event, so its handlers continue that
 *                     trace (DR-050); {@code null} when there was none. Optional on the wire: an envelope
 *                     without it is still valid
 */
public record EventEnvelope<T extends DomainEvent>(
        UUID eventId, String type, int version, UUID restaurantId, Instant occurredAt, T payload,
        @JsonInclude(JsonInclude.Include.NON_NULL) String traceparent) {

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

    /** An envelope without trace context. */
    public EventEnvelope(UUID eventId, String type, int version, UUID restaurantId, Instant occurredAt, T payload) {
        this(eventId, type, version, restaurantId, occurredAt, payload, null);
    }

    /** The same event carrying the given trace context. */
    public EventEnvelope<T> withTraceparent(String traceparent) {
        return new EventEnvelope<>(eventId, type, version, restaurantId, occurredAt, payload, traceparent);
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
