package com.tabletap.common.events.ordering;

import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A waiter marked the bill paid at the counter; the table session is closed. There is no payment
 * integration: this records that staff took the payment. The restaurant ID is in the envelope.
 */
@EventType(name = "BillPaid", version = 1)
public record BillPaid(UUID billId, UUID tableSessionId, UUID tableId, String tableLabel, long totalPaise,
        UUID paidBy) implements DomainEvent {
}
