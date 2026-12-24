package com.tabletap.common.events;

/**
 * Thrown by an {@link EventPublisher} when the broker accepted an event but had no queue to route it to, so
 * it would otherwise have been dropped. Every service declares every consumer's queue (DR-036), so this means
 * the broker's topology is missing (for example a queue was deleted by hand), not that the event is bad: like
 * any bus outage, the outbox keeps the event waiting, without counting attempts, until the topology is back.
 */
public class EventUnroutableException extends EventBusUnavailableException {

    public EventUnroutableException(String message) {
        super(message, null);
    }
}
