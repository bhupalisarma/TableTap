package com.tabletap.realtime.internal;

import java.time.Clock;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.common.config.TabletapProperties;
import com.tabletap.common.security.PublicEndpoints;

/**
 * STOMP over WebSocket at {@code /ws}, with an in-process broker for {@code /topic}. Each instance's broker
 * serves its own connections; in microservices mode the broadcaster fans messages out to every instance.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
class WebSocketConfiguration implements WebSocketMessageBrokerConfigurer {

    static final String ENDPOINT = "/ws";

    private final TabletapProperties properties;
    private final StompSecurity security;

    WebSocketConfiguration(TabletapProperties properties, JwtDecoder jwtDecoder, TableDirectory tables, Clock clock) {
        this.properties = properties;
        this.security = new StompSecurity(jwtDecoder, tables, clock);
    }

    @Bean
    PublicEndpoints realtimePublicEndpoints() {
        // The handshake is open; the token is checked on the STOMP CONNECT frame.
        return () -> List.of(ENDPOINT);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint(ENDPOINT).setAllowedOrigins(properties.web().allowedOrigins().toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        ThreadPoolTaskScheduler heartbeats = new ThreadPoolTaskScheduler();
        heartbeats.setPoolSize(1);
        heartbeats.setThreadNamePrefix("ws-heartbeat-");
        heartbeats.initialize();
        registry.enableSimpleBroker("/topic").setHeartbeatValue(new long[] {10_000, 10_000}).setTaskScheduler(heartbeats);
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.setMessageSizeLimit(16 * 1024); // clients only send CONNECT and SUBSCRIBE frames
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(security.inbound());
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(security.outbound());
    }

    @EventListener
    void onDisconnect(SessionDisconnectEvent event) {
        security.forget(event.getSessionId());
    }
}
