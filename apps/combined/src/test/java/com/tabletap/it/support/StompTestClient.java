package com.tabletap.it.support;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import org.awaitility.Awaitility;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A real STOMP-over-WebSocket client for tests: connects like a browser would, with the JWT on CONNECT. */
public final class StompTestClient implements AutoCloseable {

    /** What the server said when it refused something (STOMP ERROR frame or a dropped connection). */
    private final CompletableFuture<String> refusal = new CompletableFuture<>();
    private final JsonMapper json;
    private final WebSocketStompClient client;
    private StompSession session;

    private StompTestClient(JsonMapper json) {
        this.json = json;
        this.client = new WebSocketStompClient(new StandardWebSocketClient());
        this.client.setMessageConverter(new RawBytes());
    }

    /** Connects; the future fails (or {@link #refusal} completes) if the server refuses the token. */
    public static StompTestClient connect(int port, String accessToken, JsonMapper json) {
        StompTestClient c = new StompTestClient(json);
        StompHeaders connect = new StompHeaders();
        if (accessToken != null) {
            connect.add("Authorization", "Bearer " + accessToken);
        }
        try {
            c.session = c.client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), connect,
                    c.new Handler()).get(5, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            c.refusal.complete("connection failed: " + e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return c;
    }

    public boolean connected() {
        return session != null && session.isConnected() && !refusal.isDone();
    }

    /** Subscribes; messages arrive in the returned queue as parsed JSON. */
    public BlockingQueue<JsonNode> subscribe(String destination) {
        BlockingQueue<JsonNode> received = new LinkedBlockingQueue<>();
        session.subscribe(destination, new StompSessionHandlerAdapter() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add(json.readTree((byte[]) payload));
            }
        });
        return received;
    }

    /**
     * Subscribes and waits until the server's broker has registered the subscription, so events sent
     * afterwards are certain to reach it (no fixed sleep).
     */
    public BlockingQueue<JsonNode> subscribeAndAwait(String destination, SimpleBrokerMessageHandler broker) {
        int before = subscriberCount(broker, destination);
        BlockingQueue<JsonNode> queue = subscribe(destination);
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> subscriberCount(broker, destination) > before || refusal.isDone());
        if (refusal.isDone()) {
            throw new AssertionError("Subscription to " + destination + " refused: " + refusal.join());
        }
        return queue;
    }

    /** How many subscriptions the broker holds for a destination. */
    public static int subscriberCount(SimpleBrokerMessageHandler broker, String destination) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setDestination(destination);
        Message<byte[]> probe = MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
        return broker.getSubscriptionRegistry().findSubscriptions(probe).values().stream().mapToInt(List::size).sum();
    }

    /** Asserts, with Awaitility, that nothing matching arrives on the queue for the given time. */
    public static void assertNothingArrives(BlockingQueue<JsonNode> queue, java.util.function.Predicate<JsonNode> match,
            Duration during) {
        Awaitility.await().during(during).atMost(during.plusSeconds(2))
                .until(() -> queue.stream().noneMatch(match));
    }

    /** The server's refusal, if one arrives within the wait. */
    public String awaitRefusal(long millis) {
        try {
            return refusal.get(millis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Polls until a message of the given type arrives (others are skipped), or null after the wait. */
    public static JsonNode next(BlockingQueue<JsonNode> queue, String type, long millis) {
        long deadline = System.currentTimeMillis() + millis;
        try {
            while (true) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return null;
                }
                JsonNode message = queue.poll(left, TimeUnit.MILLISECONDS);
                if (message == null) {
                    return null;
                }
                if (type.equals(message.get("type").asString())) {
                    return message;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        if (session != null && session.isConnected()) {
            try {
                session.disconnect();
            } catch (MessageDeliveryException e) {
                // The server closed the connection between the check and the DISCONNECT (it refuses and closes
                // after an ERROR frame): it is closed either way.
            }
        }
        client.stop();
    }

    private final class Handler extends StompSessionHandlerAdapter {

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            refusal.complete("ERROR " + headers.getFirst("message"));
        }

        @Override
        public void handleException(StompSession s, StompCommand command, StompHeaders headers, byte[] payload,
                Throwable exception) {
            refusal.complete("exception " + exception);
        }

        @Override
        public void handleTransportError(StompSession s, Throwable exception) {
            refusal.complete("transport " + exception);
        }
    }

    /** Hands frames over as raw bytes whatever their content type (the server sends application/json). */
    private static final class RawBytes implements MessageConverter {

        @Override
        public Object fromMessage(Message<?> message, Class<?> targetClass) {
            return message.getPayload();
        }

        @Override
        public Message<?> toMessage(Object payload, MessageHeaders headers) {
            return MessageBuilder.createMessage(payload, headers);
        }
    }
}
