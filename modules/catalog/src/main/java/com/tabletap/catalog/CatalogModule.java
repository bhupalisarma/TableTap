package com.tabletap.catalog;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tabletap.common.persistence.ModuleSchema;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.persistence.outbox.OutboxRelay;

/** Catalog module: Restaurants, tables, table QR tokens, menu categories and items, availability, stock. */
@Configuration(proxyBeanMethods = false)
public class CatalogModule {

    public static final String SCHEMA = "catalog";
    public static final ModuleSchema SCHEMA_REF = new ModuleSchema(SCHEMA);

    /** This module's tables live only in the {@value #SCHEMA} schema; no other module may read them. */
    @Bean
    ModuleSchema catalogSchema() {
        return SCHEMA_REF;
    }

    @Bean
    ModuleOutbox catalogOutbox(OutboxRelay relay, JdbcTemplate jdbc) {
        return relay.outboxFor(SCHEMA, jdbc);
    }
}
