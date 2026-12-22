package com.tabletap.platform.inmemory;

import java.util.List;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.tabletap.common.realtime.LocalRealtimeDelivery;
import com.tabletap.common.realtime.RealtimeBroadcaster;
import com.tabletap.common.realtime.RealtimeMessage;

/**
 * Combined mode runs a single instance, so broadcasting is handing the message to this instance's own
 * deliveries. A failing delivery is logged and does not stop the others.
 * <p>
 * Deliveries are looked up on first use, not at construction: the WebSocket delivery depends on the
 * messaging infrastructure, which may be created after this broadcaster.
 */
public class InMemoryRealtimeBroadcaster implements RealtimeBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(InMemoryRealtimeBroadcaster.class);

    private final Supplier<List<LocalRealtimeDelivery>> lookup;
    private volatile List<LocalRealtimeDelivery> deliveries;

    public InMemoryRealtimeBroadcaster(List<LocalRealtimeDelivery> deliveries) {
        this.deliveries = List.copyOf(deliveries);
        this.lookup = () -> this.deliveries;
    }

    public InMemoryRealtimeBroadcaster(Supplier<List<LocalRealtimeDelivery>> deliveries) {
        this.lookup = deliveries;
    }

    private List<LocalRealtimeDelivery> deliveries() {
        List<LocalRealtimeDelivery> resolved = deliveries;
        if (resolved == null) {
            synchronized (this) {
                if (deliveries == null) {
                    deliveries = List.copyOf(lookup.get());
                }
                resolved = deliveries;
            }
        }
        return resolved;
    }

    @Override
    public void broadcast(RealtimeMessage message) {
        for (LocalRealtimeDelivery delivery : deliveries()) {
            try {
                delivery.deliver(message);
            } catch (RuntimeException e) {
                log.warn("Realtime delivery {} failed for {}: {}", delivery.getClass().getSimpleName(),
                        message.topic().destination(), e.toString());
            }
        }
    }
}
