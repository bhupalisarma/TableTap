package com.tabletap.it.support;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;

/** Records every delivered event of one type. */
public class RecordingEventHandler<T extends DomainEvent> implements EventHandler<T> {

    private final Class<T> type;
    private final List<EventEnvelope<T>> received = new CopyOnWriteArrayList<>();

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
        received.add(event);
    }

    public List<EventEnvelope<T>> received() {
        return List.copyOf(received);
    }
}
