package com.tabletap.common.events.ordering;

import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * An order moved to a new state. The catalog releases the order's stock on REJECTED and CANCELLED; the
 * realtime module pushes every change to the waiter and the table's diners. The restaurant ID is in the
 * envelope.
 *
 * @param actorRole OWNER, KITCHEN, WAITER or DINER
 * @param reason    optional, for rejections and cancellations
 */
@EventType(name = "OrderStatusChanged", version = 1)
public record OrderStatusChanged(UUID orderId, UUID tableSessionId, UUID tableId, String tableLabel, OrderStatus from,
        OrderStatus to, String actorRole, String reason) implements DomainEvent {
}
