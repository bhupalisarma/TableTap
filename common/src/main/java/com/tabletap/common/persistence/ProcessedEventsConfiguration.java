package com.tabletap.common.persistence;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ProcessedEventsProperties.class)
public class ProcessedEventsConfiguration {

    @Bean
    ProcessedEventsCleanup processedEventsCleanup(ProcessedEvents processedEvents, ObjectProvider<ModuleSchema> schemas,
            ProcessedEventsProperties properties) {
        return new ProcessedEventsCleanup(processedEvents, schemas, properties);
    }
}
