package com.tabletap.common.events.catalog;

import java.util.Objects;
import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A table's QR token stopped being valid: the owner rotated it, or removed the table. Diners who signed in
 * with an older token generation lose access to the table once the event is processed. Ordering and realtime
 * keep a local copy of each table's latest generation from these events, so they can check a diner's access
 * without calling catalog. The restaurant ID is in the envelope.
 *
 * @param tokenGeneration the table's token generation after the change (generations only increase)
 */
@EventType(name = "TableTokenRotated", version = 1)
public record TableTokenRotated(UUID tableId, long tokenGeneration, Reason reason) implements DomainEvent {

    public enum Reason {
        /** The owner rotated the QR token: the new token has {@code tokenGeneration}. */
        ROTATED,
        /** The table was removed: no token is valid any more. */
        TABLE_REMOVED
    }

    public TableTokenRotated {
        Objects.requireNonNull(tableId, "tableId");
        Objects.requireNonNull(reason, "reason");
        if (tokenGeneration < 1) {
            throw new IllegalArgumentException("tokenGeneration must be >= 1");
        }
    }
}
