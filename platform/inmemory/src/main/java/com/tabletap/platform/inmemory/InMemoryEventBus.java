package com.tabletap.platform.inmemory;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Supplier;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.DisposableBean;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventTracing;
import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.events.EventType;

import tools.jackson.databind.JavaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Combined-mode event bus. Behaves like the broker in microservices mode where it matters:
 * <ul>
 *   <li>asynchronous: {@link #publish} returns before handlers run;</li>
 *   <li>events are serialised to JSON and each handler gets its own deserialised copy, so an event that
 *       would not survive RabbitMQ fails here too;</li>
 *   <li>each handler is retried with exponential backoff and, after the last attempt, the event is
 *       dead-lettered (kept in memory and logged).</li>
 * </ul>
 * Not durable: events still being delivered are lost if the process dies. The outbox (ordering and
 * identity) covers that, because the relay republishes anything not yet marked as sent.
 */
public class InMemoryEventBus implements EventPublisher, DisposableBean, SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(InMemoryEventBus.class);

    /** An event a handler could not process after every retry. */
    public record DeadLetter(String consumer, String eventJson, String error) {
    }

    private final Supplier<List<EventHandler<?>>> handlerSource;
    private volatile List<EventHandler<?>> handlers;
    private final JsonMapper jsonMapper;
    private final InMemoryProperties.Events settings;
    private final ScheduledExecutorService executor;
    private final EventTracing tracing;
    private final Queue<DeadLetter> deadLetters = new ConcurrentLinkedQueue<>();

    public InMemoryEventBus(List<EventHandler<?>> handlers, JsonMapper jsonMapper, InMemoryProperties.Events settings) {
        this(() -> handlers, jsonMapper, settings);
        handlers();
    }

    /**
     * Handlers are looked up on first use (or when the context finishes starting, see
     * {@link #afterSingletonsInstantiated}), not at construction: a handler may depend on a service that
     * itself publishes events, which would otherwise be a dependency cycle through this bus.
     */
    public InMemoryEventBus(Supplier<List<EventHandler<?>>> handlers, JsonMapper jsonMapper,
            InMemoryProperties.Events settings) {
        this(handlers, jsonMapper, settings, EventTracing.NONE);
    }

    /** @param tracing runs each handler in a span continuing the event's trace (DR-050) */
    public InMemoryEventBus(Supplier<List<EventHandler<?>>> handlers, JsonMapper jsonMapper,
            InMemoryProperties.Events settings, EventTracing tracing) {
        this.tracing = tracing;
        this.handlerSource = handlers;
        this.jsonMapper = jsonMapper;
        this.settings = settings;
        this.executor = Executors.newScheduledThreadPool(settings.workerThreads(),
                Thread.ofPlatform().name("event-bus-", 0).daemon(true).factory());
    }

    /** Resolves the handlers once every bean exists, so a misconfigured handler still fails startup. */
    @Override
    public void afterSingletonsInstantiated() {
        handlers();
    }

    private List<EventHandler<?>> handlers() {
        List<EventHandler<?>> resolved = handlers;
        if (resolved == null) {
            synchronized (this) {
                resolved = handlers;
                if (resolved == null) {
                    resolved = List.copyOf(handlerSource.get());
                    resolved.forEach(h -> EventEnvelope.typeOf(h.eventClass())); // fail fast on a missing @EventType
                    handlers = resolved;
                }
            }
        }
        return resolved;
    }

    @Override
    public void publish(EventEnvelope<? extends DomainEvent> event) {
        Objects.requireNonNull(event, "event");
        String json = jsonMapper.writeValueAsString(event);
        for (EventHandler<?> handler : handlers()) {
            EventType accepted = EventEnvelope.typeOf(handler.eventClass());
            if (accepted.name().equals(event.type()) && accepted.version() == event.version()) {
                schedule(handler, json, 1, Duration.ZERO);
            }
        }
    }

    /** Events that exhausted their retries since startup. */
    public List<DeadLetter> deadLetters() {
        return List.copyOf(deadLetters);
    }

    private void schedule(EventHandler<?> handler, String json, int attempt, Duration delay) {
        try {
            executor.schedule(() -> deliver(handler, json, attempt), delay.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            log.warn("Event bus is shutting down; not delivering to {}", handler.consumerName());
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void deliver(EventHandler handler, String json, int attempt) {
        try {
            JavaType type = jsonMapper.getTypeFactory().constructParametricType(EventEnvelope.class, handler.eventClass());
            EventEnvelope<?> copy = jsonMapper.readValue(json, type);
            tracing.handleInTrace(copy, handler.consumerName(), () -> handler.handle(copy));
        } catch (Exception e) {
            if (attempt < settings.maxAttempts()) {
                Duration backoff = backoff(attempt);
                log.warn("Handler {} failed (attempt {}/{}), retrying in {} ms: {}", handler.consumerName(),
                        attempt, settings.maxAttempts(), backoff.toMillis(), e.toString());
                schedule(handler, json, attempt + 1, backoff);
            } else {
                // The JSON may contain personal data or one-time codes: keep it in memory, never log it.
                log.error("Handler {} failed after {} attempts; event dead-lettered", handler.consumerName(), attempt, e);
                deadLetters.add(new DeadLetter(handler.consumerName(), json, e.toString()));
            }
        }
    }

    private Duration backoff(int attempt) {
        double factor = Math.pow(settings.backoffMultiplier(), attempt - 1);
        return Duration.ofMillis(Math.round(settings.initialBackoff().toMillis() * factor));
    }

    /** Graceful shutdown: let in-flight deliveries finish briefly, drop pending retries. */
    @Override
    public void destroy() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
            executor.shutdownNow();
        }
    }
}
