package com.tabletap.catalog.client;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import com.tabletap.common.security.InternalApi;
import com.tabletap.common.security.InternalApiProperties;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRetryMetrics;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Turns the catalog client on when {@code tabletap.clients.catalog.base-url} is set: in the services that do
 * not contain the catalog module. Combined mode never sets it, so the in-process catalog is used there.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "tabletap.clients.catalog.base-url")
@EnableConfigurationProperties(CatalogClientProperties.class)
public class CatalogClientConfiguration {

    @Bean
    CatalogClient catalogClient(CatalogClientProperties properties, InternalApiProperties internalApi,
            RestClient.Builder builder, ObjectProvider<MeterRegistry> meters) {
        return create(properties, internalApi, builder, meters.getIfAvailable());
    }

    /** Builds a client; also used by tests to point one at a stub or a test server. */
    public static CatalogClient create(CatalogClientProperties properties, InternalApiProperties internalApi,
            RestClient.Builder builder, MeterRegistry meters) {
        if (!internalApi.enabled()) {
            throw new IllegalStateException("The catalog client needs the service token: set INTERNAL_API_TOKEN "
                    + "(tabletap.internal-api.token), the same value as the catalog service");
        }
        // HttpURLConnection: plain connect and read timeouts, keep-alive connection reuse.
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(properties.connectTimeout());
        requests.setReadTimeout(properties.readTimeout());
        RestClient restClient = builder.clone()
                .baseUrl(properties.baseUrl())
                .requestFactory(requests)
                .defaultHeader(InternalApi.HEADER, internalApi.token())
                .build();
        CatalogHttp http = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient)).build()
                .createClient(CatalogHttp.class);

        CircuitBreakerRegistry breakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(properties.slidingWindowSize())
                .minimumNumberOfCalls(properties.minimumCalls())
                .failureRateThreshold(properties.failureRateThreshold())
                .waitDurationInOpenState(properties.openFor())
                .permittedNumberOfCallsInHalfOpenState(3)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .recordException(CatalogClient::transientFailure) // a 404 or 4xx is an answer, not a failure
                .build());
        RetryRegistry retries = RetryRegistry.of(RetryConfig.custom()
                .maxAttempts(properties.maxAttempts())
                .intervalFunction(IntervalFunction.ofExponentialBackoff(properties.retryWait(), 2.0))
                .retryOnException(CatalogClient::transientFailure) // never retries an open circuit
                .build());
        CircuitBreaker breaker = breakers.circuitBreaker(CatalogClient.DEPENDENCY);
        Retry retry = retries.retry(CatalogClient.DEPENDENCY);
        if (meters != null) {
            TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(breakers).bindTo(meters);
            TaggedRetryMetrics.ofRetryRegistry(retries).bindTo(meters);
        }
        return new CatalogClient(http, breaker, retry);
    }
}
