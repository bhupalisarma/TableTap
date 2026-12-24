package com.tabletap.platform.microservices;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.support.DefaultMessagePropertiesConverter;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ReturnCallback;
import com.rabbitmq.client.ReturnListener;
import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventBusUnavailableException;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.events.EventUnroutableException;

import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes events to RabbitMQ as persistent JSON messages and returns only once the broker has confirmed
 * them. The outbox relay calls this and marks an event published only after it returns, so an event is never
 * lost between the database and the broker; it may be sent twice (if the confirm is lost), which consumers
 * ignore by event ID.
 *
 * <p>Messages are published as mandatory, so a message no queue receives comes back to the publisher instead
 * of being dropped by the broker. RabbitMQ returns such a message before it confirms it, on the same channel,
 * so a returned message is seen before {@code waitForConfirmsOrDie} returns. A returned event redeclares the
 * topology and raises {@link EventUnroutableException}: the outbox keeps the event and tries it again (DR-036).
 */
public class RabbitEventBus implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(RabbitEventBus.class);

    private final RabbitTemplate rabbit;
    private final JsonMapper jsonMapper;
    private final MicroservicesProperties.Events settings;
    private final Runnable redeclareTopology;
    private final DefaultMessagePropertiesConverter converter = new DefaultMessagePropertiesConverter();

    /**
     * @param redeclareTopology declares the exchanges, queues and bindings again (the RabbitAdmin's
     *                          {@code initialize}); run after a message comes back unroutable
     */
    public RabbitEventBus(RabbitTemplate rabbit, JsonMapper jsonMapper, MicroservicesProperties.Events settings,
            Runnable redeclareTopology) {
        this.rabbit = rabbit;
        this.jsonMapper = jsonMapper;
        this.settings = settings;
        this.redeclareTopology = Objects.requireNonNull(redeclareTopology, "redeclareTopology");
    }

    @Override
    public void publish(EventEnvelope<? extends DomainEvent> event) {
        Objects.requireNonNull(event, "event");
        String messageId = event.eventId().toString();
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setContentEncoding(StandardCharsets.UTF_8.name());
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setMessageId(messageId);
        properties.setType(event.type());
        properties.setHeader("event-version", event.version());
        AMQP.BasicProperties amqpProperties = converter.fromMessageProperties(properties, StandardCharsets.UTF_8.name());
        byte[] body = jsonMapper.writeValueAsBytes(event);
        String routingKey = RabbitTopology.routingKey(event.type(), event.version());

        boolean returned;
        try {
            returned = Boolean.TRUE.equals(rabbit.execute(channel -> {
                AtomicBoolean wasReturned = new AtomicBoolean();
                ReturnCallback onReturn = r -> {
                    if (messageId.equals(r.getProperties().getMessageId())) {
                        wasReturned.set(true);
                    }
                };
                ReturnListener listener = channel.addReturnListener(onReturn);
                try {
                    channel.basicPublish(settings.exchange(), routingKey, true, amqpProperties, body);
                    channel.waitForConfirmsOrDie(settings.confirmTimeout().toMillis());
                } finally {
                    channel.removeReturnListener(listener);
                }
                return wasReturned.get();
            }));
        } catch (AmqpException e) {
            // Unreachable broker, refused connection, no confirm in time or a nack: the bus, not this event.
            throw new EventBusUnavailableException("RabbitMQ did not accept event " + event.eventId(), e);
        }
        if (returned) {
            try {
                redeclareTopology.run();
            } catch (RuntimeException e) {
                log.warn("Could not declare the event topology again: {}", e.toString());
            }
            throw new EventUnroutableException("RabbitMQ had no queue for event " + event.eventId() + " ("
                    + routingKey + "); it stays in the outbox and is tried again");
        }
    }
}
