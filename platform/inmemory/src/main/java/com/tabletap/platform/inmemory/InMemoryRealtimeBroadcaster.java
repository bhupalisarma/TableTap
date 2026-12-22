package com.tabletap.platform.inmemory;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.tabletap.common.realtime.LocalRealtimeDelivery;
import com.tabletap.common.realtime.RealtimeBroadcaster;
import com.tabletap.common.realtime.RealtimeMessage;

/**
 * Combined mode runs a single instance, so broadcasting is handing the message to this instance's own
 * deliveries. A failing delivery is logged and does not stop the others.
 */
public class InMemoryRealtimeBroadcaster implements RealtimeBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(InMemoryRealtimeBroadcaster.class);

    private final List<LocalRealtimeDelivery> deliveries;

    public InMemoryRealtimeBroadcaster(List<LocalRealtimeDelivery> deliveries) {
        this.deliveries = List.copyOf(deliveries);
    }

    @Override
    public void broadcast(RealtimeMessage message) {
        for (LocalRealtimeDelivery delivery : deliveries) {
            try {
                delivery.deliver(message);
            } catch (RuntimeException e) {
                log.warn("Realtime delivery {} failed for {}: {}", delivery.getClass().getSimpleName(),
                        message.topic().destination(), e.toString());
            }
        }
    }
}
