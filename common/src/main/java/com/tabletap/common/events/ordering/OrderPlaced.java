package com.tabletap.common.events.ordering;

import java.util.List;
import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A diner placed an order; the kitchen should see it. Carries everything a kitchen display needs, so
 * consumers never query ordering. The restaurant ID is in the envelope.
 */
@EventType(name = "OrderPlaced", version = 1)
public record OrderPlaced(UUID orderId, UUID tableSessionId, UUID tableId, String tableLabel, List<Line> lines,
        long totalPaise) implements DomainEvent {

    public OrderPlaced {
        lines = List.copyOf(lines);
    }

    public record Line(UUID itemId, String name, int quantity, long unitPricePaise, String note) {
    }
}
