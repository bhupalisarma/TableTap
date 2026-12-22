package com.tabletap.common.realtime;

/**
 * Sends a message to every application instance, each of which hands it to its own connected clients
 * through {@link LocalRealtimeDelivery}. One implementation per run mode: in combined mode there is one
 * instance, so this is a direct in-memory call; in microservices mode it fans out through Redis.
 */
public interface RealtimeBroadcaster {

    void broadcast(RealtimeMessage message);
}
