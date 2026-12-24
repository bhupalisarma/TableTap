package com.tabletap.platform.microservices;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.context.SmartLifecycle;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventTracing;

import tools.jackson.databind.JavaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Connects this service's {@link EventHandler}s to RabbitMQ: one listener container per handler, on the
 * handler's own queue (see {@link RabbitTopology#declarables}). A message is acknowledged after the handler returns. A failing handler is retried in place with
 * exponential backoff; after the last attempt the message is rejected without requeue and RabbitMQ moves it
 * to the dead-letter queue, where it waits for an operator (nothing is dropped). Delivery is at least once;
 * handlers ignore duplicates by event ID.
 */
public class RabbitEventConsumers implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RabbitEventConsumers.class);

    private final Supplier<List<EventHandler<?>>> handlers;
    private final ConnectionFactory connectionFactory;
    private final JsonMapper jsonMapper;
    private final MicroservicesProperties.Events settings;
    private final EventTracing tracing;
    private final List<SimpleMessageListenerContainer> containers = new ArrayList<>();
    private volatile boolean running;
    private org.springframework.context.ApplicationContext applicationContext;

    /** Lets the containers find Spring's RabbitAdmin, which declares the topology when they connect. */
    public void setApplicationContext(org.springframework.context.ApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    public RabbitEventConsumers(Supplier<List<EventHandler<?>>> handlers, ConnectionFactory connectionFactory,
            JsonMapper jsonMapper, MicroservicesProperties.Events settings) {
        this(handlers, connectionFactory, jsonMapper, settings, EventTracing.NONE);
    }

    /** @param tracing runs each handler in a span continuing the event's trace (DR-050) */
    public RabbitEventConsumers(Supplier<List<EventHandler<?>>> handlers, ConnectionFactory connectionFactory,
            JsonMapper jsonMapper, MicroservicesProperties.Events settings, EventTracing tracing) {
        this.tracing = tracing;
        this.handlers = handlers;
        this.connectionFactory = connectionFactory;
        this.jsonMapper = jsonMapper;
        this.settings = settings;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        List<EventHandler<?>> all = List.copyOf(handlers.get());
        RabbitTopology.requireUniqueConsumerNames(all);
        for (EventHandler<?> handler : all) {
            containers.add(listen(handler));
        }
        running = true;
        log.info("Consuming events for {} handler(s): {}", all.size(),
                all.stream().map(EventHandler::consumerName).toList());
    }

    private SimpleMessageListenerContainer listen(EventHandler<?> handler) {
        JavaType type = jsonMapper.getTypeFactory().constructParametricType(EventEnvelope.class, handler.eventClass());
        SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(connectionFactory);
        container.setQueueNames(RabbitTopology.queue(handler.consumerName()));
        container.setMissingQueuesFatal(false); // declared on connect (topology bean); retried until present
        container.setConcurrentConsumers(settings.concurrency());
        container.setDefaultRequeueRejected(false);
        container.setAdviceChain(RetryInterceptorBuilder.stateless()
                .maxRetries(settings.maxAttempts() - 1)
                .backOffOptions(settings.initialBackoff().toMillis(), settings.backoffMultiplier(),
                        settings.maxBackoff().toMillis())
                .recoverer(new LoggingRejectRecoverer(handler.consumerName()))
                .build());
        container.setMessageListener((Message message) -> deliver(handler, type, message));
        container.setBeanName("events-" + handler.consumerName());
        if (applicationContext != null) {
            container.setApplicationContext(applicationContext);
        }
        container.afterPropertiesSet();
        container.start();
        return container;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void deliver(EventHandler handler, JavaType type, Message message) {
        EventEnvelope<?> event = jsonMapper.readValue(message.getBody(), type);
        tracing.handleInTrace(event, handler.consumerName(), () -> handler.handle(event));
    }

    @Override
    public synchronized void stop() {
        containers.forEach(SimpleMessageListenerContainer::stop);
        containers.forEach(SimpleMessageListenerContainer::destroy);
        containers.clear();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Logs (without the body, which may hold personal data or codes) and lets RabbitMQ dead-letter. */
    private static final class LoggingRejectRecoverer extends RejectAndDontRequeueRecoverer {

        private final String consumer;

        LoggingRejectRecoverer(String consumer) {
            this.consumer = consumer;
        }

        @Override
        public void recover(Message message, Throwable cause) {
            log.error("Consumer {} failed on event {} after its last attempt; moved to {}", consumer,
                    message.getMessageProperties().getMessageId(), RabbitTopology.deadLetterQueue(consumer), cause);
            super.recover(message, cause);
        }
    }
}
