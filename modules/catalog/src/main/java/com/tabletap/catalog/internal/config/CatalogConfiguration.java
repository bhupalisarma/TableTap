package com.tabletap.catalog.internal.config;

import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.security.PublicEndpoints;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CatalogProperties.class)
public class CatalogConfiguration {

    /** Name of the cache holding each restaurant's diner-facing menu (configured per run mode). */
    public static final String MENU_CACHE = "menu";

    @Bean
    PublicEndpoints catalogPublicEndpoints() {
        return () -> List.of("/api/v1/public/tables/*");
    }
}
