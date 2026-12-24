package com.tabletap.common.config;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.events.EventTracing;
import com.tabletap.common.events.MicrometerEventTracing;
import com.tabletap.common.security.InternalApiProperties;
import com.tabletap.common.security.MetricsScrape;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({TabletapProperties.class, InternalApiProperties.class, MetricsScrape.Properties.class})
public class CommonConfiguration {

    /** Injected wherever "now" matters, so tests can control time. */
    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Trace context carried with events (DR-050); off when the app has no tracer. */
    @Bean
    @ConditionalOnMissingBean
    EventTracing eventTracing(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        Tracer t = tracer.getIfAvailable();
        Propagator p = propagator.getIfAvailable();
        return t == null || p == null || t == Tracer.NOOP ? EventTracing.NONE : new MicrometerEventTracing(t, p);
    }
}
