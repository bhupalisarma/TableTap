package com.tabletap.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * With Redis unreachable (nothing listens on the port), the per-IP limit is still enforced, by this gateway
 * instance's in-memory buckets. Runs without Docker or Redis. The period is long, so no token is refilled
 * while the test runs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
        "tabletap.gateway.rate-limit.capacity=3", "tabletap.gateway.rate-limit.period=1h",
        "tabletap.gateway.rate-limit.timeout=300ms"})
class GatewayRateLimitFallbackTest {

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void theLimitHoldsPerInstanceWhileRedisIsDown() throws Exception {
        for (int i = 1; i <= 3; i++) {
            assertThat(get("/api/v2/anything").statusCode()).as("request %d: allowed (no such route)", i)
                    .isEqualTo(404);
        }

        HttpResponse<String> limited = get("/api/v2/anything");

        GatewayErrorFormatTest.assertMatchesCommonFormat(limited, 429, "RATE_LIMITED");
        assertThat(limited.headers().firstValue("Retry-After")).hasValueSatisfying(
                seconds -> assertThat(Long.parseLong(seconds)).isPositive());
        assertThat(get("/actuator/health/readiness").statusCode()).as("health is never limited").isEqualTo(200);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
