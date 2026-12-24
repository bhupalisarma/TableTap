package com.tabletap.it.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

import io.opentelemetry.sdk.trace.export.SpanExporter;

/** Metrics, trace IDs and JSON logs (Phase 8; DR-046 to DR-048). */
@ExtendWith(OutputCaptureExtension.class)
class ObservabilityTest extends ApiTestBase {

    private static final String SCRAPE_TOKEN = "test-only-metrics-token-not-a-secret-00001";   // application-test.yml
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String TRACEPARENT = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";

    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired
    private ApplicationContext context;

    @Test
    void tracesAreNotSentAnywhereUnlessExportIsTurnedOn() {
        // TRACING_EXPORT_ENABLED is unset here: no exporter, so nothing tries to reach a collector
        assertThat(context.getBeansOfType(SpanExporter.class)).isEmpty();
    }

    @Test
    void prometheusMetricsNeedTheScrapeTokenAndNothingElseOpensThem() throws Exception {
        Staff owner = signUpOwner();
        api.get("/api/v1/restaurant", owner.accessToken());

        assertThat(scrape(null).statusCode()).isEqualTo(401);
        assertThat(scrape("not-the-scrape-token-but-long-enough-000000").statusCode()).isEqualTo(401);
        // A user's access token, even the owner's, does not open the metrics
        assertThat(scrape(owner.accessToken()).statusCode()).isEqualTo(401);

        HttpResponse<String> metrics = scrape(SCRAPE_TOKEN);
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/plain"));
        assertThat(metrics.body())
                .contains("http_server_requests_seconds_bucket{")        // latency histogram, for percentiles
                .contains("uri=\"/api/v1/restaurant\"")
                .contains("application=\"tabletap\"")
                .contains("hikaricp_connections_active")
                .contains("jvm_memory_used_bytes");
    }

    @Test
    void anIncomingTraceIsContinuedInTheResponseHeaderAndTheErrorBody() {
        TestApi.Response refused = api.post("/api/v1/auth/login",
                Map.of("email", uniqueEmail("nobody"), "password", "not-the-password-1"), null,
                Map.of("traceparent", TRACEPARENT));

        assertThat(refused.status()).isEqualTo(401);
        assertThat(refused.headers().firstValue("X-Trace-Id")).hasValue(TRACE_ID);
        assertThat(refused.text("traceId")).isEqualTo(TRACE_ID);
        // The trace context is not echoed back: X-Trace-Id is the one header clients read
        assertThat(refused.headers().firstValue("traceparent")).isEmpty();
    }

    @Test
    void withoutAnIncomingTraceEachRequestGetsItsOwn() {
        TestApi.Response first = api.get("/api/v1/restaurant", null);
        TestApi.Response second = api.get("/api/v1/restaurant", null);

        assertThat(first.text("traceId")).matches("[0-9a-f]{32}").isNotEqualTo(second.text("traceId"));
        assertThat(first.headers().firstValue("X-Trace-Id")).hasValue(first.text("traceId"));
    }

    @Test
    void logLinesAreJsonAndCarryTheRequestsTraceId(CapturedOutput output) {
        Staff owner = signUpOwner();
        String reused = owner.refreshToken();
        assertThat(api.post("/api/v1/auth/refresh", Map.of("refreshToken", reused), null).status()).isEqualTo(200);

        // Reusing a rotated refresh token is logged as a warning, inside the request
        assertThat(api.post("/api/v1/auth/refresh", Map.of("refreshToken", reused), null,
                Map.of("traceparent", TRACEPARENT)).status()).isEqualTo(401);

        String line = output.getOut().lines()
                .filter(l -> l.contains("Refresh token reuse detected"))
                .reduce((a, b) -> b).orElseThrow();
        assertThat(line).startsWith("{").endsWith("}");
        var log = json.readTree(line);
        assertThat(log.path("log").path("level").asString()).isEqualTo("WARN");
        assertThat(log.path("service").path("name").asString()).isEqualTo("tabletap");
        assertThat(line).contains(TRACE_ID);
    }

    private HttpResponse<String> scrape(String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus"))
                .GET();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
