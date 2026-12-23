package com.tabletap.platform.microservices;

import java.net.URI;

import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * RabbitMQ and Redis for the "containers" tests: Testcontainers by default (GitHub Actions), or services
 * already running when {@code TABLETAP_TEST_RABBITMQ_URI} / {@code TABLETAP_TEST_REDIS_URI} are set (a
 * developer machine with RabbitMQ and Redis installed natively, no Docker). Containers start once per JVM.
 */
final class TestBrokers {

    private static RabbitMQContainer rabbit;
    private static GenericContainer<?> redis;

    private TestBrokers() {
    }

    static synchronized CachingConnectionFactory rabbitConnectionFactory() {
        CachingConnectionFactory factory;
        String uri = System.getenv("TABLETAP_TEST_RABBITMQ_URI");
        if (uri != null && !uri.isBlank()) {
            factory = new CachingConnectionFactory(URI.create(uri));
        } else {
            if (rabbit == null) {
                rabbit = new RabbitMQContainer("rabbitmq:4.1-alpine");
                rabbit.start();
            }
            factory = new CachingConnectionFactory(rabbit.getHost(), rabbit.getAmqpPort());
            factory.setUsername(rabbit.getAdminUsername());
            factory.setPassword(rabbit.getAdminPassword());
        }
        factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.SIMPLE);
        return factory;
    }

    static synchronized LettuceConnectionFactory redisConnectionFactory() {
        RedisStandaloneConfiguration configuration;
        String uri = System.getenv("TABLETAP_TEST_REDIS_URI");
        if (uri != null && !uri.isBlank()) {
            URI parsed = URI.create(uri);
            configuration = new RedisStandaloneConfiguration(parsed.getHost(), parsed.getPort());
        } else {
            if (redis == null) {
                redis = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);
                redis.start();
            }
            configuration = new RedisStandaloneConfiguration(redis.getHost(), redis.getMappedPort(6379));
        }
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }
}
