package com.tabletap.common.events.ordering;

import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A diner asked for the bill. Waiter screens alert. {@code totalPaise} is the total when it was asked for;
 * the final amount is in {@link BillPaid}. The restaurant ID is in the envelope.
 */
@EventType(name = "BillRequested", version = 1)
public record BillRequested(UUID billId, UUID tableSessionId, UUID tableId, String tableLabel, long totalPaise)
        implements DomainEvent {
}
