package com.tabletap.it.support;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.MDC;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.web.TraceIds;

/** Records every delivered event of one type. */
public class RecordingEventHandler<T extends DomainEvent> implements EventHandler<T> {

    private final Class<T> type;
    private final List<EventEnvelope<T>> received = new CopyOnWriteArrayList<>();
    private final Map<UUID, String> traceIds = new ConcurrentHashMap<>();

    public RecordingEventHandler(Class<T> type) {
        this.type = type;
    }

    @Override
    public Class<T> eventClass() {
        return type;
    }

    @Override
    public String consumerName() {
        return "test-recorder-" + type.getSimpleName();
    }

    @Override
    public void handle(EventEnvelope<T> event) {
        String traceId = MDC.get(TraceIds.MDC_KEY);   // as the handler's log lines carry it
        if (traceId != null) {
            traceIds.put(event.eventId(), traceId);
        }
        received.add(event);
    }

    /** The trace ID current while the event was handled, if any. */
    public String traceIdWhenHandled(UUID eventId) {
        return traceIds.get(eventId);
    }

    public List<EventEnvelope<T>> received() {
        return List.copyOf(received);
    }
}
