package com.tabletap.common.config;

/**
 * How the application is deployed. Business code must never branch on this: only the platform
 * implementations of {@code EventPublisher}, {@code CacheStore} and {@code RealtimeBroadcaster} do.
 */
public enum RunMode {
    /** One process with every module; in-memory events, Caffeine cache, in-memory realtime fan-out. */
    COMBINED,
    /** One process per module; RabbitMQ, Redis and a gateway. Implemented in Phase 6. */
    MICROSERVICES
}
