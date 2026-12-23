package com.tabletap.common.events;

/**
 * Thrown by an {@link EventPublisher} when the event bus itself cannot take events right now (the broker is
 * unreachable or did not confirm), as opposed to a problem with one event. The outbox keeps such events
 * waiting without counting attempts, so an outage of any length never parks them.
 */
public class EventBusUnavailableException extends RuntimeException {

    public EventBusUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
