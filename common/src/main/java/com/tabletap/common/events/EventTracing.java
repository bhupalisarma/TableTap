package com.tabletap.common.events;

/**
 * Carries the trace of the request that caused an event to the services that handle it (DR-050). The trace
 * context (W3C {@code traceparent}) is taken when the event is written to the outbox and stored in the
 * envelope; each event bus runs a handler inside a span that continues that trace. Both run modes use it,
 * so one order placement is one trace from the gateway to every consumer.
 */
public interface EventTracing {

    /** Tracing off (unit tests, or an app without a tracer): no context is carried, handlers run as they are. */
    EventTracing NONE = new EventTracing() {
        @Override
        public String currentTraceparent() {
            return null;
        }

        @Override
        public void handleInTrace(EventEnvelope<?> event, String consumer, Runnable handler) {
            handler.run();
        }
    };

    /** The current trace context as a W3C {@code traceparent} value, or {@code null} if there is no trace. */
    String currentTraceparent();

    /**
     * Runs a handler in a span named after the event and the consumer. The span continues the event's trace,
     * or starts a new trace if the event carries none (events written before this existed).
     */
    void handleInTrace(EventEnvelope<?> event, String consumer, Runnable handler);
}
