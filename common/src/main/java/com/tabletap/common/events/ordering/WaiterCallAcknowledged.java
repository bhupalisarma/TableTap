package com.tabletap.common.events.ordering;

import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A waiter acknowledged a call: other waiters' alerts clear and the table sees that someone is coming.
 * The restaurant ID is in the envelope.
 */
@EventType(name = "WaiterCallAcknowledged", version = 1)
public record WaiterCallAcknowledged(UUID callId, UUID tableSessionId, UUID tableId, String tableLabel,
        UUID acknowledgedBy) implements DomainEvent {
}
