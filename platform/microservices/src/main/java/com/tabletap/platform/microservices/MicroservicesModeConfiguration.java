package com.tabletap.platform.microservices;

import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.tabletap.common.cache.CacheStore;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.realtime.LocalRealtimeDelivery;
import com.tabletap.platform.inmemory.InMemoryRateLimiter;

import tools.jackson.databind.json.JsonMapper;

/**
 * Microservices mode: events through RabbitMQ; cache, rate limits and realtime fan-out through Redis.
 * Business code sees only the ports in {@code common}; which implementation runs is configuration.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "tabletap.mode", havingValue = "microservices")
@EnableConfigurationProperties(MicroservicesProperties.class)
public class MicroservicesModeConfiguration {

    @Bean
    RabbitEventBus eventPublisher(ConnectionFactory connectionFactory, JsonMapper jsonMapper,
            MicroservicesProperties properties) {
        if (!(connectionFactory instanceof CachingConnectionFactory caching) || !caching.isSimplePublisherConfirms()) {
            throw new IllegalStateException("The event bus needs publisher confirms: "
                    + "set spring.rabbitmq.publisher-confirm-type=simple");
        }
        return new RabbitEventBus(new RabbitTemplate(connectionFactory), jsonMapper, properties.events());
    }

    @Bean
    Declarables eventTopology(ObjectProvider<EventHandler<?>> handlers, MicroservicesProperties properties) {
        return RabbitTopology.declarables(handlers.orderedStream().toList(), properties.events().exchange());
    }

    @Bean
    RabbitEventConsumers rabbitEventConsumers(ObjectProvider<EventHandler<?>> handlers,
            ConnectionFactory connectionFactory, JsonMapper jsonMapper, MicroservicesProperties properties,
            ApplicationContext applicationContext) {
        RabbitEventConsumers consumers = new RabbitEventConsumers(() -> handlers.orderedStream().toList(),
                connectionFactory, jsonMapper, properties.events());
        consumers.setApplicationContext(applicationContext);
        return consumers;
    }

    @Bean
    CacheStore cacheStore(StringRedisTemplate redis, JsonMapper jsonMapper, MicroservicesProperties properties) {
        return new RedisCacheStore(redis, jsonMapper, properties.caches(), properties.redis().keyPrefix());
    }

    @Bean
    RateLimiter rateLimiter(LettuceConnectionFactory connectionFactory, MicroservicesProperties properties) {
        // While Redis is unavailable, the same limits are enforced per instance, in memory (DR-025).
        return new RedisRateLimiter(new LazyLettuceBuckets(connectionFactory, properties.redis().rateLimitTimeout()),
                properties.redis().keyPrefix(), new InMemoryRateLimiter(100_000),
                properties.redis().rateLimitRedisRetryAfter());
    }

    @Bean
    RedisRealtimeBroadcaster realtimeBroadcaster(StringRedisTemplate redis, LettuceConnectionFactory connectionFactory,
            ObjectProvider<LocalRealtimeDelivery> deliveries, JsonMapper jsonMapper, MicroservicesProperties properties) {
        return new RedisRealtimeBroadcaster(redis, connectionFactory, () -> deliveries.orderedStream().toList(),
                jsonMapper, properties.redis().keyPrefix());
    }
}
