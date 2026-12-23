package com.tabletap.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

/**
 * The per-IP limit against a real Redis: Testcontainers, or a running Redis when TABLETAP_TEST_REDIS_URI is
 * set (e.g. redis://localhost:6379).
 */
@Tag("containers")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "tabletap.gateway.rate-limit.capacity=3", "tabletap.gateway.rate-limit.period=1m"})
class GatewayRateLimitContainerTest {

    private static GenericContainer<?> redis;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        String uri = System.getenv("TABLETAP_TEST_REDIS_URI");
        if (uri != null && !uri.isBlank()) {
            URI parsed = URI.create(uri);
            registry.add("spring.data.redis.host", parsed::getHost);
            registry.add("spring.data.redis.port", parsed::getPort);
        } else {
            redis = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);
            redis.start();
            registry.add("spring.data.redis.host", redis::getHost);
            registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        }
        registry.add("tabletap.gateway.key-prefix", () -> "test-" + System.nanoTime() + ":");
        registry.add("CATALOG_SERVICE_URL", () -> StubServices.url("catalog"));
        registry.add("IDENTITY_JWKS_URL", () -> StubServices.url("identity") + "/.well-known/jwks.json");
    }

    @LocalServerPort
    int port;

    @Test
    void aClientOverTheLimitIsToldWhenToRetry() throws Exception {
        List<HttpResponse<String>> responses = new ArrayList<>();
        try (HttpClient http = HttpClient.newHttpClient()) {
            for (int i = 0; i < 5; i++) {
                responses.add(http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/menu"))
                        .build(), HttpResponse.BodyHandlers.ofString()));
            }
        }

        assertThat(responses).extracting(HttpResponse::statusCode).containsExactly(200, 200, 200, 429, 429);
        assertThat(responses.get(3).body()).contains("\"error\":\"RATE_LIMITED\"");
        assertThat(responses.get(3).headers().firstValue("Retry-After")).isPresent();
    }
}
