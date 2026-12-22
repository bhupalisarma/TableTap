package com.tabletap.common.events;

/**
 * Publishes events to every interested module. One implementation per run mode.
 *
 * <p>Delivery is asynchronous and at-least-once: a handler may see the same event more than once, so
 * every {@link EventHandler} must be idempotent (keyed on {@link EventEnvelope#eventId()}). Modules
 * that change data and emit events in one step write to their outbox in the same transaction; the
 * outbox relay is what calls this.
 */
public interface EventPublisher {

    void publish(EventEnvelope<? extends DomainEvent> event);
}
