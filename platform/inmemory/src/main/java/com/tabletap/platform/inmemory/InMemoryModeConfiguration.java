package com.tabletap.platform.inmemory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.cache.CacheStore;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventTracing;
import com.tabletap.common.realtime.LocalRealtimeDelivery;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.realtime.RealtimeBroadcaster;

import tools.jackson.databind.json.JsonMapper;

/** Wires the combined-mode implementations. Inactive unless {@code tabletap.mode=combined}. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "tabletap.mode", havingValue = "combined")
@EnableConfigurationProperties(InMemoryProperties.class)
public class InMemoryModeConfiguration {

    @Bean
    InMemoryEventBus eventPublisher(ObjectProvider<EventHandler<?>> handlers, JsonMapper jsonMapper,
            InMemoryProperties properties, ObjectProvider<EventTracing> tracing) {
        return new InMemoryEventBus(() -> handlers.orderedStream().toList(), jsonMapper, properties.events(),
                tracing.getIfAvailable(() -> EventTracing.NONE));
    }

    @Bean
    CacheStore cacheStore(InMemoryProperties properties, JsonMapper jsonMapper) {
        return new CaffeineCacheStore(properties.caches(), jsonMapper);
    }

    @Bean
    RateLimiter rateLimiter() {
        return new InMemoryRateLimiter(100_000);
    }

    @Bean
    RealtimeBroadcaster realtimeBroadcaster(ObjectProvider<LocalRealtimeDelivery> deliveries) {
        return new InMemoryRealtimeBroadcaster(() -> deliveries.orderedStream().toList());
    }
}
