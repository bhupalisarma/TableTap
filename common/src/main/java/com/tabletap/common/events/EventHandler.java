package com.tabletap.common.events;

/**
 * Consumes one event type. Declare implementations as Spring beans; the active {@link EventPublisher}
 * finds them. Handlers must be idempotent: see {@link EventPublisher}.
 */
public interface EventHandler<T extends DomainEvent> {

    Class<T> eventClass();

    void handle(EventEnvelope<T> event);

    /** Stable consumer name: used to record processed event IDs and, in microservices mode, as the queue name. */
    default String consumerName() {
        return getClass().getSimpleName();
    }
}
