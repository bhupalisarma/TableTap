package com.tabletap.common.persistence.outbox;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.events.EventTracing;

import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxConfiguration {

    @Bean
    OutboxRelay outboxRelay(ObjectProvider<ModuleOutbox> outboxes, EventPublisher publisher,
            PlatformTransactionManager transactionManager, JsonMapper jsonMapper, OutboxProperties properties,
            Clock clock, ObjectProvider<EventTracing> tracing) {
        return new OutboxRelay(outboxes, publisher, new TransactionTemplate(transactionManager), jsonMapper,
                properties, clock, tracing.getIfAvailable(() -> EventTracing.NONE));
    }
}
