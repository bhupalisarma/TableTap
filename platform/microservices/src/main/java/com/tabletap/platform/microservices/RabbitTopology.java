package com.tabletap.platform.microservices;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventType;

/**
 * Names on the broker. One topic exchange for every event; each consumer has its own durable queue (so every
 * consumer gets every event it subscribes to, and instances of one service share the work) and its own
 * dead-letter queue.
 */
public final class RabbitTopology {

    static final String QUEUE_PREFIX = "tabletap.";
    static final String DLQ_SUFFIX = ".dlq";

    private RabbitTopology() {
    }

    public static String routingKey(String type, int version) {
        return type + ".v" + version;
    }

    public static String routingKey(EventHandler<?> handler) {
        EventType type = EventEnvelope.typeOf(handler.eventClass());
        return routingKey(type.name(), type.version());
    }

    public static String queue(String consumerName) {
        return QUEUE_PREFIX + consumerName;
    }

    public static String deadLetterQueue(String consumerName) {
        return queue(consumerName) + DLQ_SUFFIX;
    }

    public static String deadLetterExchange(String exchange) {
        return exchange + ".dlx";
    }

    /**
     * Everything this service's consumers need on the broker: the event exchange, the dead-letter exchange
     * and, per handler, a durable queue bound by routing key that dead-letters into its own durable DLQ.
     * As a bean, Spring's RabbitAdmin declares it (idempotently) every time a connection is opened, so a
     * service starts while the broker is down and the topology is back after a broker restart.
     */
    public static Declarables declarables(List<? extends EventHandler<?>> handlers, String exchange) {
        requireUniqueConsumerNames(handlers);
        TopicExchange events = new TopicExchange(exchange, true, false);
        DirectExchange deadLetters = new DirectExchange(deadLetterExchange(exchange), true, false);
        List<Declarable> all = new ArrayList<>(List.of(events, deadLetters));
        for (EventHandler<?> handler : handlers) {
            String queueName = queue(handler.consumerName());
            Queue dlq = QueueBuilder.durable(deadLetterQueue(handler.consumerName())).build();
            Queue queue = QueueBuilder.durable(queueName)
                    .deadLetterExchange(deadLetters.getName())
                    .deadLetterRoutingKey(queueName)
                    .build();
            all.add(dlq);
            all.add(queue);
            all.add(BindingBuilder.bind(dlq).to(deadLetters).with(queueName));
            all.add(BindingBuilder.bind(queue).to(events).with(routingKey(handler)));
        }
        return new Declarables(all);
    }

    /** Declares now, outside a Spring context (tests). */
    public static void declareNow(AmqpAdmin admin, Declarables declarables) {
        declarables.getDeclarablesByType(Exchange.class).forEach(admin::declareExchange);
        declarables.getDeclarablesByType(Queue.class).forEach(admin::declareQueue);
        declarables.getDeclarablesByType(Binding.class).forEach(admin::declareBinding);
    }

    /**
     * Consumer names become queue names, so two handlers with one name would silently share (and split) a
     * queue. Refuse to start instead.
     */
    public static void requireUniqueConsumerNames(List<? extends EventHandler<?>> handlers) {
        Map<String, String> seen = new HashMap<>();
        for (EventHandler<?> handler : handlers) {
            String name = handler.consumerName();
            if (name == null || !name.matches("[A-Za-z0-9._-]{1,200}")) {
                throw new IllegalStateException("Event consumer " + handler.getClass().getName()
                        + " has an invalid consumerName '" + name + "' (letters, digits, '.', '_' and '-' only)");
            }
            String previous = seen.put(name, handler.getClass().getName());
            if (previous != null) {
                throw new IllegalStateException("Event consumers " + previous + " and " + handler.getClass().getName()
                        + " share the consumerName '" + name + "'; each needs its own queue");
            }
        }
    }
}
