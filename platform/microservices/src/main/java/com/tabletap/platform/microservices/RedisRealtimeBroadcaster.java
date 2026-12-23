package com.tabletap.platform.microservices;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import com.tabletap.common.realtime.LocalRealtimeDelivery;
import com.tabletap.common.realtime.RealtimeBroadcaster;
import com.tabletap.common.realtime.RealtimeMessage;
import com.tabletap.common.realtime.RealtimeTopic;
import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Realtime fan-out across instances. An event reaches only one instance of the realtime service (instances
 * share a queue), but the kitchen screen may be connected to another: so every broadcast is published on a
 * Redis channel, and every instance that has local WebSocket deliveries subscribes and pushes it to its own
 * connections.
 * <p>
 * Pub/sub is fire-and-forget: a screen that misses a message (an instance restarting, Redis down) catches up
 * by re-fetching after it reconnects, as the frontend does after every reconnect. If publishing fails, the
 * message is still delivered to this instance's own connections.
 */
public class RedisRealtimeBroadcaster implements RealtimeBroadcaster, SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RedisRealtimeBroadcaster.class);

    /** What travels on the channel. */
    record Wire(UUID restaurantId, String destination, String type, JsonNode payload) {
    }

    private final StringRedisTemplate redis;
    private final RedisConnectionFactory connectionFactory;
    private final Supplier<List<LocalRealtimeDelivery>> lookup;
    private final JsonMapper jsonMapper;
    private final String channel;
    private volatile List<LocalRealtimeDelivery> deliveries;
    private volatile RedisMessageListenerContainer subscription;
    private Thread subscriber;
    private volatile boolean running;

    public RedisRealtimeBroadcaster(StringRedisTemplate redis, RedisConnectionFactory connectionFactory,
            Supplier<List<LocalRealtimeDelivery>> deliveries, JsonMapper jsonMapper, String keyPrefix) {
        this.redis = redis;
        this.connectionFactory = connectionFactory;
        this.lookup = deliveries;
        this.jsonMapper = jsonMapper;
        this.channel = keyPrefix + "realtime";
    }

    @Override
    public void broadcast(RealtimeMessage message) {
        String json = encode(message);
        try {
            redis.convertAndSend(channel, json);
        } catch (RuntimeException e) {
            log.warn("Realtime fan-out unavailable; delivering {} to this instance only: {}",
                    message.topic().destination(), e.toString());
            deliverLocally(message);
        }
    }

    String encode(RealtimeMessage message) {
        return jsonMapper.writeValueAsString(new Wire(message.topic().restaurantId().value(),
                message.topic().destination(), message.type(), jsonMapper.valueToTree(message.payload())));
    }

    RealtimeMessage decode(String json) {
        Wire wire = jsonMapper.readValue(json, Wire.class);
        return new RealtimeMessage(new RealtimeTopic(RestaurantId.of(wire.restaurantId()), wire.destination()),
                wire.type(), wire.payload());
    }

    private void onMessage(Message message) {
        RealtimeMessage decoded;
        try {
            decoded = decode(new String(message.getBody(), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            log.warn("Ignoring an unreadable realtime message: {}", e.toString());
            return;
        }
        deliverLocally(decoded);
    }

    private void deliverLocally(RealtimeMessage message) {
        for (LocalRealtimeDelivery delivery : deliveries()) {
            try {
                delivery.deliver(message);
            } catch (RuntimeException e) {
                log.warn("Realtime delivery {} failed for {}: {}", delivery.getClass().getSimpleName(),
                        message.topic().destination(), e.toString());
            }
        }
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

    /**
     * Subscribes only in services that hold WebSocket connections. If Redis is down at startup the service
     * still starts; the subscription is retried in the background until it succeeds.
     */
    @Override
    public synchronized void start() {
        running = true;
        if (!deliveries().isEmpty() && subscriber == null) {
            subscriber = Thread.ofVirtual().name("realtime-subscribe").start(this::subscribeUntilConnected);
        }
    }

    private void subscribeUntilConnected() {
        long waitMillis = 500;
        while (running) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connectionFactory);
            container.addMessageListener((message, pattern) -> onMessage(message), new ChannelTopic(channel));
            try {
                container.afterPropertiesSet();
                container.start();
                synchronized (this) {
                    if (!running) {
                        close(container);
                        return;
                    }
                    subscription = container;
                }
                log.info("Subscribed to realtime fan-out channel {}", channel);
                return;
            } catch (RuntimeException e) {
                close(container);
                log.warn("Realtime fan-out subscription failed; retrying in {} ms: {}", waitMillis, e.toString());
                try {
                    Thread.sleep(waitMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                waitMillis = Math.min(waitMillis * 2, 10_000);
            }
        }
    }

    /** Whether this instance currently receives the fan-out (for tests and diagnostics). */
    public boolean subscribed() {
        return subscription != null;
    }

    @Override
    public synchronized void stop() {
        running = false;
        if (subscriber != null) {
            subscriber.interrupt();
            subscriber = null;
        }
        if (subscription != null) {
            close(subscription);
            subscription = null;
        }
    }

    private static void close(RedisMessageListenerContainer container) {
        try {
            container.stop();
            container.destroy();
        } catch (Exception e) {
            log.debug("Closing a realtime subscription: {}", e.toString());
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
