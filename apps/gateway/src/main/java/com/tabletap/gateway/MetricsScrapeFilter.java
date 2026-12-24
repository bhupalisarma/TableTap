package com.tabletap.gateway;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;

/**
 * The gateway's own Prometheus endpoint needs the scrape token, as in every service (DR-047): {@code
 * Authorization: Bearer <METRICS_TOKEN>}. With no token configured nothing can read it. Runs before security.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class MetricsScrapeFilter implements WebFilter {

    static final String PATH = "/actuator/prometheus";
    private static final String BEARER = "Bearer ";

    private final byte[] expectedDigest;

    MetricsScrapeFilter(@Value("${tabletap.metrics.token:}") String token) {
        if (token != null && !token.isBlank() && token.length() < 32) {
            throw new IllegalArgumentException("tabletap.metrics.token must be at least 32 characters");
        }
        this.expectedDigest = token == null || token.isBlank() ? null : sha256(token);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!PATH.equals(exchange.getRequest().getPath().value())) {
            return chain.filter(exchange);
        }
        String header = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (expectedDigest != null && header != null && header.startsWith(BEARER)
                && MessageDigest.isEqual(expectedDigest, sha256(header.substring(BEARER.length())))) {
            return chain.filter(exchange);
        }
        exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return ErrorResponses.write(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                "The metrics scrape token is required");
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
