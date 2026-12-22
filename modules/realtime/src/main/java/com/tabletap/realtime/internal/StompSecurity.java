package com.tabletap.realtime.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.security.CurrentUser;
import com.tabletap.common.security.Role;

/**
 * Authenticates STOMP connections with the same JWT as the REST API, and authorises every subscription.
 *
 * <ul>
 * <li>CONNECT must carry {@code Authorization: Bearer <access token>} (browsers cannot set headers on the
 * WebSocket handshake itself, so the handshake is open and the check happens here).</li>
 * <li>SUBSCRIBE is checked against {@link TopicAccess}; a diner must also still hold their table (its QR
 * token not rotated since they signed in).</li>
 * <li>SEND is refused: clients act through the REST API and only listen here.</li>
 * <li>Messages stop once the connection's token has expired ({@link #outbound()}); clients reconnect with
 * a fresh token.</li>
 * </ul>
 * A refusal throws, which Spring turns into a STOMP ERROR frame and closes the connection.
 */
class StompSecurity {

    private static final Logger log = LoggerFactory.getLogger(StompSecurity.class);

    private final JwtDecoder jwtDecoder;
    private final TableDirectory tables;
    private final Clock clock;
    private final Map<String, Instant> expiryBySession = new ConcurrentHashMap<>();

    StompSecurity(JwtDecoder jwtDecoder, TableDirectory tables, Clock clock) {
        this.jwtDecoder = jwtDecoder;
        this.tables = tables;
        this.clock = clock;
    }

    ChannelInterceptor inbound() {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor stomp = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (stomp == null || stomp.getCommand() == null) {
                    return message;
                }
                switch (stomp.getCommand()) {
                    case CONNECT, STOMP -> connect(stomp);
                    case SUBSCRIBE -> subscribe(stomp);
                    case SEND -> throw new MessageDeliveryException("FORBIDDEN: clients may not send messages");
                    case DISCONNECT -> forget(stomp.getSessionId());
                    default -> {
                        // UNSUBSCRIBE, ACK, NACK need no check
                    }
                }
                return message;
            }
        };
    }

    /** Drops messages to connections whose token has expired. */
    ChannelInterceptor outbound() {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.MESSAGE) {
                    return message;
                }
                String sessionId = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
                Instant expiresAt = sessionId == null ? null : expiryBySession.get(sessionId);
                if (expiresAt != null && !clock.instant().isBefore(expiresAt)) {
                    return null;
                }
                return message;
            }
        };
    }

    void forget(String sessionId) {
        if (sessionId != null) {
            expiryBySession.remove(sessionId);
        }
    }

    private void connect(StompHeaderAccessor stomp) {
        String header = stomp.getFirstNativeHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new MessageDeliveryException("UNAUTHENTICATED: send Authorization: Bearer <access token> on CONNECT");
        }
        AuthenticatedUser user;
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(header.substring(7).trim());
            user = CurrentUser.fromJwt(jwt);
        } catch (JwtException | com.tabletap.common.error.ApiException e) {
            throw new MessageDeliveryException("UNAUTHENTICATED: access token is not valid");
        }
        Instant expiresAt = jwt.getExpiresAt();
        stomp.setUser(new StompPrincipal(user, expiresAt));
        if (expiresAt != null && stomp.getSessionId() != null) {
            expiryBySession.put(stomp.getSessionId(), expiresAt);
        }
    }

    private void subscribe(StompHeaderAccessor stomp) {
        if (!(stomp.getUser() instanceof StompPrincipal principal)) {
            throw new MessageDeliveryException("UNAUTHENTICATED: connect first");
        }
        if (principal.expiresAt() != null && !clock.instant().isBefore(principal.expiresAt())) {
            throw new MessageDeliveryException("UNAUTHENTICATED: access token expired; reconnect with a new one");
        }
        AuthenticatedUser user = principal.user();
        TopicAccess.Topic topic = TopicAccess.parse(stomp.getDestination())
                .orElseThrow(() -> new MessageDeliveryException("FORBIDDEN: unknown topic"));
        if (!TopicAccess.allowed(user, topic)) {
            log.info("Refused subscription of {} {} to {}", user.role(), user.subjectId(), stomp.getDestination());
            throw new MessageDeliveryException("FORBIDDEN: not allowed to subscribe to this topic");
        }
        if (user.role() == Role.DINER && !tableStillTheirs(user)) {
            throw new MessageDeliveryException("FORBIDDEN: this table's QR code has changed; scan it again");
        }
    }

    private boolean tableStillTheirs(AuthenticatedUser diner) {
        return diner.tableId()
                .flatMap(id -> tables.findById(diner.restaurantId(), id))
                .map(t -> diner.tableGeneration().map(g -> g == t.tokenGeneration()).orElse(false))
                .orElse(false);
    }
}
