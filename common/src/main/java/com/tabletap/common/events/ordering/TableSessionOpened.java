package com.tabletap.common.events.ordering;

import java.util.Objects;
import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A table session opened: the first diner joined a table with no open session. Catalog keeps a local copy of
 * which tables have an open session, so it can refuse to remove one, without reading ordering's data. The restaurant ID is in the envelope.
 */
@EventType(name = "TableSessionOpened", version = 1)
public record TableSessionOpened(UUID sessionId, UUID tableId) implements DomainEvent {

    public TableSessionOpened {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(tableId, "tableId");
    }
}
