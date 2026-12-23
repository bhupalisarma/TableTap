package com.tabletap.realtime.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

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
 * <li>A diner connection is checked again on every message it is sent, against realtime's local copy of the
 * table's token generation: once the table's QR code is rotated or the table removed, it gets an ERROR frame
 * instead of the message and is closed. {@link #closeRevokedDiners} closes such connections as soon as the
 * {@code TableTokenRotated} event is processed, without waiting for a message.</li>
 * </ul>
 * A refusal throws, which Spring turns into a STOMP ERROR frame and closes the connection.
 */
@Component
class StompSecurity {

    private static final Logger log = LoggerFactory.getLogger(StompSecurity.class);

    private final JwtDecoder jwtDecoder;
    private final TableTokenGenerations generations;
    private final Clock clock;
    private final BeanFactory beans;
    private final Map<String, Instant> expiryBySession = new ConcurrentHashMap<>();
    /** This instance's diner connections, by STOMP session ID. Staff connections are not listed. */
    private final Map<String, AuthenticatedUser> dinersBySession = new ConcurrentHashMap<>();

    /** @param beans gives the client outbound channel lazily: it is created by the broker configuration */
    StompSecurity(JwtDecoder jwtDecoder, TableTokenGenerations generations, Clock clock, BeanFactory beans) {
        this.jwtDecoder = jwtDecoder;
        this.generations = generations;
        this.clock = clock;
        this.beans = beans;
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

    /**
     * Drops messages to connections whose token has expired, and closes diner connections whose table access
     * was revoked (checked at delivery, so nothing reaches them between the event and the close).
     */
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
                AuthenticatedUser diner = sessionId == null ? null : dinersBySession.get(sessionId);
                if (diner != null && !generations.stillValid(diner)) {
                    close(sessionId);
                    return null;
                }
                return message;
            }
        };
    }

    /**
     * Closes this instance's diner connections at the table whose access was revoked (QR rotated past their
     * generation, or the table removed). Safe to repeat: a connection is closed once.
     */
    void closeRevokedDiners(UUID restaurantId, UUID tableId) {
        dinersBySession.forEach((sessionId, diner) -> {
            if (diner.restaurantId().value().equals(restaurantId) && diner.tableId().map(tableId::equals).orElse(false)
                    && !generations.stillValid(diner)) {
                close(sessionId);
            }
        });
    }

    /** Sends an ERROR frame; Spring closes the connection after it. */
    private void close(String sessionId) {
        if (dinersBySession.remove(sessionId) == null) {
            return; // already closed
        }
        log.info("Closing diner connection {}: table access revoked", sessionId);
        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setMessage("TABLE_ACCESS_REVOKED: this table's QR code has changed or the table was removed; "
                + "scan the code on the table again");
        error.setSessionId(sessionId);
        error.setLeaveMutable(true);
        beans.getBean("clientOutboundChannel", MessageChannel.class)
                .send(MessageBuilder.createMessage(new byte[0], error.getMessageHeaders()));
    }

    void forget(String sessionId) {
        if (sessionId != null) {
            expiryBySession.remove(sessionId);
            dinersBySession.remove(sessionId);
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
        if (user.role() == Role.DINER && stomp.getSessionId() != null) {
            dinersBySession.put(stomp.getSessionId(), user);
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

    /** Checked against the local copy kept from TableTokenRotated events, not by calling catalog. */
    private boolean tableStillTheirs(AuthenticatedUser diner) {
        return generations.stillValid(diner);
    }
}
