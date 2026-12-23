package com.tabletap.common.events.ordering;

import java.util.Objects;
import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A table session closed: its bill was paid, or staff closed it with nothing to pay. Catalog then allows the
 * table to be removed again. The restaurant ID is in the envelope.
 */
@EventType(name = "TableSessionClosed", version = 1)
public record TableSessionClosed(UUID sessionId, UUID tableId) implements DomainEvent {

    public TableSessionClosed {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(tableId, "tableId");
    }
}
