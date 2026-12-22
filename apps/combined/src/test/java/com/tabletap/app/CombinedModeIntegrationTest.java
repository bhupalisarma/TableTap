package com.tabletap.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tabletap.common.cache.CacheStore;
import com.tabletap.common.error.ApiError;
import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.events.EventType;
import com.tabletap.common.realtime.RealtimeBroadcaster;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.platform.inmemory.CaffeineCacheStore;
import com.tabletap.platform.inmemory.InMemoryEventBus;
import com.tabletap.platform.inmemory.InMemoryRealtimeBroadcaster;
import com.tabletap.testsupport.IntegrationTest;

import tools.jackson.databind.json.JsonMapper;

/** The whole combined app over real HTTP, against embedded PostgreSQL, with no other dependency. */
@IntegrationTest
class CombinedModeIntegrationTest {

    @EventType(name = "PingHappened")
    record PingHappened(String note) implements DomainEvent {
    }

    static class PingRecorder implements EventHandler<PingHappened> {
        final List<EventEnvelope<PingHappened>> received = new CopyOnWriteArrayList<>();

        @Override
        public Class<PingHappened> eventClass() {
            return PingHappened.class;
        }

        @Override
        public void handle(EventEnvelope<PingHappened> event) {
            received.add(event);
        }
    }

    @TestConfiguration
    static class Handlers {
        @Bean
        PingRecorder pingRecorder() {
            return new PingRecorder();
        }
    }

    private static final String FRONTEND = "http://localhost:5173";
    private static final List<String> MODULES = List.of("identity", "catalog", "ordering", "realtime", "notification");

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    EventPublisher eventPublisher;

    @Autowired
    CacheStore cacheStore;

    @Autowired
    RealtimeBroadcaster realtimeBroadcaster;

    @Autowired
    PingRecorder pingRecorder;

    private final HttpClient http = HttpClient.newHttpClient();

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health/liveness", "/actuator/health/readiness"})
    void healthProbesAreUpAndPublic(String path) throws Exception {
        HttpResponse<String> response = send(get(path));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"UP\"");
    }

    @Test
    void everyModuleHasItsOwnSchemaMigratedByFlyway() {
        for (String module : MODULES) {
            Integer historyTables = jdbc.queryForObject("""
                    select count(*) from information_schema.tables
                    where table_schema = ? and table_name = 'flyway_schema_history'
                    """, Integer.class, module);
            assertThat(historyTables).as("flyway history in schema %s", module).isEqualTo(1);
        }
    }

    @Test
    void anonymousCallsToTheApiGetA401InTheStandardErrorFormat() throws Exception {
        HttpResponse<String> response = send(get("/api/v1/anything"));

        assertThat(response.statusCode()).isEqualTo(401);
        ApiError error = json.readValue(response.body(), ApiError.class);
        assertThat(error.error()).isEqualTo("UNAUTHENTICATED");
        assertThat(error.traceId()).matches("[0-9a-f]{32}");
        assertThat(response.headers().firstValue("X-Trace-Id")).contains(error.traceId());
    }

    @Test
    void errorsRaisedOutsideControllersUseTheStandardFormatAndKeepTheTraceId() throws Exception {
        // Spring Security's firewall rejects path parameters before any controller runs; the container
        // then renders the failure through the /error dispatch.
        HttpResponse<String> response = send(get("/api/v1/orders;jsessionid=abc"));

        assertThat(response.statusCode()).isEqualTo(400);
        ApiError error = json.readValue(response.body(), ApiError.class);
        assertThat(error.error()).isEqualTo("BAD_REQUEST");
        assertThat(error.traceId()).matches("[0-9a-f]{32}");
        assertThat(response.headers().firstValue("X-Trace-Id")).contains(error.traceId());
    }

    @Test
    void securityHeadersArePresent() throws Exception {
        HttpResponse<String> response = send(get("/api/v1/anything"));

        assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(response.headers().firstValue("X-Frame-Options")).contains("DENY");
        assertThat(response.headers().firstValue("Referrer-Policy")).contains("no-referrer");
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
    }

    @Test
    void corsAllowsTheFrontendOriginOnly() throws Exception {
        HttpResponse<String> allowed = send(preflight(FRONTEND));
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.headers().firstValue("Access-Control-Allow-Origin")).contains(FRONTEND);

        HttpResponse<String> denied = send(preflight("https://evil.example"));
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    @Test
    void combinedModeUsesTheInMemoryImplementations() {
        assertThat(eventPublisher).isInstanceOf(InMemoryEventBus.class);
        assertThat(cacheStore).isInstanceOf(CaffeineCacheStore.class);
        assertThat(realtimeBroadcaster).isInstanceOf(InMemoryRealtimeBroadcaster.class);
    }

    @Test
    void publishedEventsReachHandlersDeclaredAsBeans() {
        RestaurantId restaurant = RestaurantId.of(UUID.randomUUID());
        EventEnvelope<PingHappened> event = EventEnvelope.of(restaurant, new PingHappened("hello"), Clock.systemUTC());

        eventPublisher.publish(event);

        await().atMost(Duration.ofSeconds(5)).until(() -> pingRecorder.received.contains(event));
    }

    @ParameterizedTest
    @ValueSource(strings = {"identity", "catalog", "ordering", "realtime", "notification"})
    void eachModuleHasItsOwnOpenApiDocument(String module) throws Exception {
        HttpResponse<String> response = send(get("/v3/api-docs/" + module));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"openapi\"");
    }

    private HttpRequest get(String path) {
        return HttpRequest.newBuilder(uri(path)).GET().build();
    }

    private HttpRequest preflight(String origin) {
        return HttpRequest.newBuilder(uri("/api/v1/anything"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "GET")
                .build();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
