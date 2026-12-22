package com.tabletap.common.realtime;

/**
 * Pushes a message to the clients connected to this instance (WebSocket/STOMP, Phase 4).
 * Called by the {@link RealtimeBroadcaster}; never called by business code directly.
 */
public interface LocalRealtimeDelivery {

    void deliver(RealtimeMessage message);
}
