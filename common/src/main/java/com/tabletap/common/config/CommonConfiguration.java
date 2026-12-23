package com.tabletap.common.config;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.security.InternalApiProperties;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({TabletapProperties.class, InternalApiProperties.class})
public class CommonConfiguration {

    /** Injected wherever "now" matters, so tests can control time. */
    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }
}
