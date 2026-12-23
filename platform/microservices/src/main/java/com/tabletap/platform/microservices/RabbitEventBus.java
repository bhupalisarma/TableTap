package com.tabletap.platform.microservices;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventBusUnavailableException;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventPublisher;

import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes events to RabbitMQ as persistent JSON messages and returns only once the broker has confirmed
 * them. The outbox relay calls this and marks an event published only after it returns, so an event is never
 * lost between the database and the broker; it may be sent twice (if the confirm is lost), which consumers
 * ignore by event ID.
 */
public class RabbitEventBus implements EventPublisher {

    private final RabbitTemplate rabbit;
    private final JsonMapper jsonMapper;
    private final MicroservicesProperties.Events settings;

    public RabbitEventBus(RabbitTemplate rabbit, JsonMapper jsonMapper, MicroservicesProperties.Events settings) {
        this.rabbit = rabbit;
        this.jsonMapper = jsonMapper;
        this.settings = settings;
    }

    @Override
    public void publish(EventEnvelope<? extends DomainEvent> event) {
        Objects.requireNonNull(event, "event");
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setContentEncoding(StandardCharsets.UTF_8.name());
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setMessageId(event.eventId().toString());
        properties.setType(event.type());
        properties.setHeader("event-version", event.version());
        Message message = new Message(jsonMapper.writeValueAsBytes(event), properties);
        String routingKey = RabbitTopology.routingKey(event.type(), event.version());

        try {
            rabbit.invoke(channel -> {
                channel.send(settings.exchange(), routingKey, message);
                channel.waitForConfirmsOrDie(settings.confirmTimeout().toMillis());
                return null;
            });
        } catch (AmqpException e) {
            // Unreachable broker, refused connection, no confirm in time or a nack: the bus, not this event.
            throw new EventBusUnavailableException("RabbitMQ did not accept event " + event.eventId(), e);
        }
    }
}
