package com.tabletap.app;

import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** One OpenAPI document per module, at {@code /v3/api-docs/<module>}. */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    @Bean
    GroupedOpenApi identityApi() {
        return group("identity");
    }

    @Bean
    GroupedOpenApi catalogApi() {
        return group("catalog");
    }

    @Bean
    GroupedOpenApi orderingApi() {
        return group("ordering");
    }

    @Bean
    GroupedOpenApi realtimeApi() {
        return group("realtime");
    }

    @Bean
    GroupedOpenApi notificationApi() {
        return group("notification");
    }

    private static GroupedOpenApi group(String module) {
        return GroupedOpenApi.builder().group(module).packagesToScan("com.tabletap." + module).build();
    }
}
