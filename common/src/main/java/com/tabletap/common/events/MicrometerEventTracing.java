package com.tabletap.common.events;

import java.util.HashMap;
import java.util.Map;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;

/** {@link EventTracing} with Micrometer Tracing (the OpenTelemetry bridge in every app). */
public class MicrometerEventTracing implements EventTracing {

    static final String TRACEPARENT = "traceparent";

    private final Tracer tracer;
    private final Propagator propagator;

    public MicrometerEventTracing(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    @Override
    public String currentTraceparent() {
        TraceContext context = tracer.currentTraceContext().context();
        if (context == null) {
            return null;
        }
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(context, carrier, Map::put);
        return carrier.get(TRACEPARENT);
    }

    @Override
    public void handleInTrace(EventEnvelope<?> event, String consumer, Runnable handler) {
        Span.Builder builder = event.traceparent() == null
                ? tracer.spanBuilder()
                : propagator.extract(Map.of(TRACEPARENT, event.traceparent()), Map::get);
        Span span = builder.name("event " + event.type() + " " + consumer)
                .kind(Span.Kind.CONSUMER)
                .tag("event.id", event.eventId().toString())
                .tag("event.consumer", consumer)
                .start();
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            handler.run();
        } catch (RuntimeException | Error e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }
}
