package com.tabletap.ordering;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.persistence.ModuleSchema;

/** Ordering module: Table sessions, carts, orders and their state machine, bills and splits, call-waiter requests. */
@Configuration(proxyBeanMethods = false)
public class OrderingModule {

    public static final String SCHEMA = "ordering";

    /** This module's tables live only in the {@value #SCHEMA} schema; no other module may read them. */
    @Bean
    ModuleSchema orderingSchema() {
        return new ModuleSchema(SCHEMA);
    }
}
