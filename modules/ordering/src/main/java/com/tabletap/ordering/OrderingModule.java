package com.tabletap.ordering;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tabletap.common.persistence.ModuleSchema;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.persistence.outbox.OutboxRelay;

/** Ordering module: table sessions, orders, the order state machine (bills and waiter calls come later). */
@Configuration(proxyBeanMethods = false)
public class OrderingModule {

    public static final String SCHEMA = "ordering";
    public static final ModuleSchema SCHEMA_REF = new ModuleSchema(SCHEMA);

    /** This module's tables live only in the {@value #SCHEMA} schema; no other module may read them. */
    @Bean
    ModuleSchema orderingSchema() {
        return SCHEMA_REF;
    }

    @Bean
    ModuleOutbox orderingOutbox(OutboxRelay relay, JdbcTemplate jdbc) {
        return relay.outboxFor(SCHEMA, jdbc);
    }
}
