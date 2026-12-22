package com.tabletap.realtime;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.persistence.ModuleSchema;

/** Realtime module: WebSocket (STOMP) connections; pushes events to kitchen, waiter and diner screens. */
@Configuration(proxyBeanMethods = false)
public class RealtimeModule {

    public static final String SCHEMA = "realtime";
    public static final ModuleSchema SCHEMA_REF = new ModuleSchema(SCHEMA);

    /** This module's tables live only in the {@value #SCHEMA} schema; no other module may read them. */
    @Bean
    ModuleSchema realtimeSchema() {
        return SCHEMA_REF;
    }
}
