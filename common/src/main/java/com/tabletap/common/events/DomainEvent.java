package com.tabletap.common.events;

/**
 * Marker for event payloads. Every implementation must be a record annotated with {@link EventType},
 * and must serialise to JSON, because events cross process boundaries in microservices mode.
 */
public interface DomainEvent {
}
