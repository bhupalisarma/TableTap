package com.tabletap.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The gateway against stub services (no Docker; Redis pointed at a closed port, so the coarse rate limit
 * is enforced in memory, and its 300 a minute are never reached here): routing, what is never routed, token checks, and a service being down.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1", "tabletap.gateway.rate-limit.timeout=300ms",
        "tabletap.metrics.token=" + GatewayRoutingTest.SCRAPE_TOKEN})
class GatewayRoutingTest {

    static final String SCRAPE_TOKEN = "test-only-metrics-token-not-a-secret-00001";
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        registry.add("IDENTITY_SERVICE_URL", () -> StubServices.url("identity"));
        registry.add("CATALOG_SERVICE_URL", () -> StubServices.url("catalog"));
        registry.add("ORDERING_SERVICE_URL", () -> StubServices.url("ordering"));
        registry.add("REALTIME_SERVICE_URL", () -> "http://127.0.0.1:1");   // down
        registry.add("IDENTITY_JWKS_URL", () -> StubServices.url("identity") + "/.well-known/jwks.json");
    }

    @LocalServerPort
    int port;

    @BeforeEach
    void clear() {
        StubServices.RECEIVED.clear();
    }

    @ParameterizedTest
    @CsvSource({
            "/api/v1/auth/login, identity",
            "/api/v1/staff/me, identity",
            "/api/v1/diner/otp, identity",
            "/api/v1/diner/otp/verify, identity",
            "/api/v1/restaurant, catalog",
            "/api/v1/tables/abc/rotate-token, catalog",
            "/api/v1/menu/items, catalog",
            "/api/v1/public/tables/t_x, catalog",
            "/api/v1/diner/session, ordering",
            "/api/v1/diner/orders, ordering",
            "/api/v1/orders/1/status, ordering",
            "/api/v1/table-sessions, ordering",
            "/api/v1/waiter-calls, ordering",
            "/api/v1/bills/1, ordering"})
    void routesEachPathToItsService(String path, String service) throws Exception {
        HttpResponse<String> response = send(path, null, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(StubServices.RECEIVED).singleElement().satisfies(r -> {
            assertThat(r.service()).isEqualTo(service);
            assertThat(r.path()).isEqualTo(path);
        });
    }

    @Test
    void internalAndUnknownPathsAreNotRouted() throws Exception {
        for (String path : new String[] {"/internal/v1/catalog/tables/resolve", "/actuator/env", "/api/v2/orders"}) {
            HttpResponse<String> response = send(path, null, null);

            assertThat(response.statusCode()).as(path).isEqualTo(404);
            assertThat(response.body()).contains("\"error\":\"NOT_FOUND\"").contains("\"traceId\"");
        }
        assertThat(StubServices.RECEIVED).isEmpty();
    }

    @Test
    void aClientCannotPassTheServiceTokenHeaderOn() throws Exception {
        send("/api/v1/tables", null, "X-Internal-Token", "forged-forged-forged-forged-forged-0000");

        assertThat(StubServices.RECEIVED).singleElement()
                .satisfies(r -> assertThat(r.headers().keySet()).noneMatch(h -> h.equalsIgnoreCase("X-Internal-Token")));
    }

    @Test
    void aValidAccessTokenIsPassedOn() throws Exception {
        String token = StubServices.token(StubServices.KEY, "tabletap", "tabletap-api",
                Instant.now().plus(5, ChronoUnit.MINUTES));

        HttpResponse<String> response = send("/api/v1/orders", token, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(StubServices.RECEIVED).singleElement()
                .satisfies(r -> assertThat(r.headers().get("Authorization")).containsExactly("Bearer " + token));
    }

    @Test
    void badAccessTokensStopAtTheGateway() throws Exception {
        Instant later = Instant.now().plus(5, ChronoUnit.MINUTES);
        String[] tokens = {
                "not-a-jwt",
                StubServices.token(StubServices.OTHER_KEY, "tabletap", "tabletap-api", later),         // unknown key
                StubServices.token(StubServices.KEY, "someone-else", "tabletap-api", later),           // issuer
                StubServices.token(StubServices.KEY, "tabletap", "another-api", later),                // audience
                StubServices.token(StubServices.KEY, "tabletap", "tabletap-api",
                        Instant.now().minus(5, ChronoUnit.MINUTES))};                                // expired
        for (String token : tokens) {
            HttpResponse<String> response = send("/api/v1/orders", token, null);

            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.body()).contains("\"error\":\"UNAUTHENTICATED\"");
        }
        assertThat(StubServices.RECEIVED).isEmpty();
    }

    @Test
    void aServiceThatIsDownGivesARetryableError() throws Exception {
        HttpResponse<String> response = send("/ws/info", null, null);

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("\"error\":\"SERVICE_UNAVAILABLE\"");
        assertThat(response.headers().firstValue("Retry-After")).contains("2");
    }

    @Test
    void everyErrorTheGatewayWritesIsInTheCommonFormat() throws Exception {
        GatewayErrorFormatTest.assertMatchesCommonFormat(send("/api/v2/orders", null, null), 404, "NOT_FOUND");
        GatewayErrorFormatTest.assertMatchesCommonFormat(send("/api/v1/orders", "not-a-jwt", null), 401,
                "UNAUTHENTICATED");
        GatewayErrorFormatTest.assertMatchesCommonFormat(send("/ws/info", null, null), 503, "SERVICE_UNAVAILABLE");
    }

    @Test
    void healthIsServedByTheGatewayItself() throws Exception {
        assertThat(send("/actuator/health/readiness", null, null).statusCode()).isEqualTo(200);
    }

    @Test
    void theRequestsTraceIsContinuedToTheServiceAndNamedInTheGatewaysOwnErrors() throws Exception {
        String traceparent = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";

        send("/api/v1/orders", null, "traceparent", traceparent);
        HttpResponse<String> notRouted = send("/api/v2/orders", null, "traceparent", traceparent);

        // The service receives the same trace, with the gateway's span as the parent
        assertThat(StubServices.RECEIVED).singleElement().satisfies(r -> assertThat(r.headers().entrySet().stream()
                        .filter(h -> h.getKey().equalsIgnoreCase("traceparent")).flatMap(h -> h.getValue().stream()).toList())
                .singleElement().satisfies(sent -> assertThat(sent).startsWith("00-" + TRACE_ID + "-")
                        .doesNotContain("00f067aa0ba902b7")));
        assertThat(notRouted.headers().firstValue("X-Trace-Id")).hasValue(TRACE_ID);
        assertThat(notRouted.body()).contains("\"traceId\":\"" + TRACE_ID + "\"");
    }

    @Test
    void theGatewaysMetricsNeedTheScrapeToken() throws Exception {
        assertThat(send("/actuator/prometheus", null, null).statusCode()).isEqualTo(401);
        assertThat(send("/actuator/prometheus", "not-the-scrape-token-but-long-enough-000000", null).statusCode())
                .isEqualTo(401);

        HttpResponse<String> metrics = send("/actuator/prometheus", SCRAPE_TOKEN, null);
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body()).contains("application=\"gateway\"").contains("jvm_memory_used_bytes");
        assertThat(StubServices.RECEIVED).isEmpty();
    }

    private HttpResponse<String> send(String path, String bearer, String header, String... value) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (header != null) {
            request.header(header, value[0]);
        }
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
