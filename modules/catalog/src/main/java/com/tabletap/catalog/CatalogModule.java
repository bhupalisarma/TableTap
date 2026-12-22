package com.tabletap.catalog;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.persistence.ModuleSchema;

/** Catalog module: Restaurants, tables, table QR tokens, menu categories and items, availability, stock. */
@Configuration(proxyBeanMethods = false)
public class CatalogModule {

    public static final String SCHEMA = "catalog";

    /** This module's tables live only in the {@value #SCHEMA} schema; no other module may read them. */
    @Bean
    ModuleSchema catalogSchema() {
        return new ModuleSchema(SCHEMA);
    }
}
