package com.tabletap.common.events.ordering;

import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/** A diner asked for a waiter. Waiter screens alert. The restaurant ID is in the envelope. */
@EventType(name = "WaiterCalled", version = 1)
public record WaiterCalled(UUID callId, UUID tableSessionId, UUID tableId, String tableLabel, String note)
        implements DomainEvent {
}
