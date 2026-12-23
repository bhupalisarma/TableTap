package com.tabletap.service.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import com.tabletap.catalog.api.StockReservations;
import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.client.CatalogClient;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.util.ClassUtils;

import com.tabletap.common.cache.CacheStore;
import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.realtime.RealtimeBroadcaster;
import com.tabletap.platform.microservices.RabbitEventBus;
import com.tabletap.platform.microservices.RedisCacheStore;
import com.tabletap.platform.microservices.RedisRateLimiter;
import com.tabletap.platform.microservices.RedisRealtimeBroadcaster;
import com.tabletap.testsupport.EmbeddedPostgresInitializer;

/**
 * The identity service starts on its own (embedded PostgreSQL; RabbitMQ and Redis pointed at a closed port, so
 * no Docker and no broker are needed), contains only its own module, and is ready even while the broker and
 * Redis are down.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.rabbitmq.host=127.0.0.1", "spring.rabbitmq.port=1",
        "spring.rabbitmq.username=test", "spring.rabbitmq.password=test",
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
        "tabletap.web.allowed-origins=http://localhost:5173",
        "tabletap.internal-api.token=" + IdentityServiceStartupTest.TOKEN,
        "tabletap.clients.catalog.base-url=http://127.0.0.1:1",
        "tabletap.identity.dev-secrets=true",
        "tabletap.catalog.frontend-base-url=http://localhost:5173",
        "tabletap.notification.sender=console",
        "tabletap.notification.from=no-reply@tabletap.test",
        "tabletap.notification.frontend-base-url=http://localhost:5173"})
@ContextConfiguration(initializers = EmbeddedPostgresInitializer.class)
@ActiveProfiles({"microservices", "test"})
class IdentityServiceStartupTest {

    static final String TOKEN = "test-only-internal-token-not-a-secret-0002";

    @Autowired
    ApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @LocalServerPort
    int port;

    @Test
    void containsOnlyItsOwnModule() {
        assertThat(ClassUtils.isPresent("com.tabletap.identity.IdentityModule", null)).isTrue();
        for (String other : new String[] {"com.tabletap.catalog.CatalogModule", "com.tabletap.ordering.OrderingModule", "com.tabletap.realtime.RealtimeModule", "com.tabletap.notification.NotificationModule"}) {
            assertThat(ClassUtils.isPresent(other, null)).as(other).isFalse();
        }
    }

    @Test
    void usesTheMicroservicesImplementations() {
        assertThat(context.getBean(EventPublisher.class)).isInstanceOf(RabbitEventBus.class);
        assertThat(context.getBean(CacheStore.class)).isInstanceOf(RedisCacheStore.class);
        assertThat(context.getBean(RateLimiter.class)).isInstanceOf(RedisRateLimiter.class);
        assertThat(context.getBean(RealtimeBroadcaster.class)).isInstanceOf(RedisRealtimeBroadcaster.class);
    }

    @Test
    void isReadyWhileTheBrokerAndRedisAreDown() throws Exception {
        HttpResponse<String> readiness = get("/actuator/health/readiness");

        assertThat(readiness.statusCode()).as(readiness.body()).isEqualTo(200);
        assertThat(readiness.body()).contains("UP");
    }

    @Test
    void reachesTheCatalogOverHttp() {
        assertThat(context.getBean(TableDirectory.class)).isInstanceOf(CatalogClient.class);
        assertThat(context.getBean(StockReservations.class)).isInstanceOf(CatalogClient.class);
    }

    @Test
    void signUpSucceedsWhileTheBrokerAndRedisAreDownAndTheEventWaitsInTheOutbox() throws Exception {
        String email = "owner-" + UUID.randomUUID() + "@example.com";
        HttpResponse<String> response = post("/api/v1/auth/signup", """
                {"email":"%s","password":"correct-horse-battery","displayName":"Asha","restaurantName":"Spice Route"}"""
                .formatted(email));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(jdbc.queryForObject("""
                select count(*) from identity.outbox_events
                where event_type = 'RestaurantRegistered' and published_at is null""", Integer.class)).isPositive();
    }

    @Test
    void publishesItsSigningKeys() throws Exception {
        HttpResponse<String> response = get("/.well-known/jwks.json");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"kty\":\"RSA\"").doesNotContain("\"d\":");
    }

    HttpResponse<String> get(String path) throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpResponse<String> post(String path, String json, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .POST(HttpRequest.BodyPublishers.ofString(json)).header("Content-Type", "application/json");
        if (headers.length > 0) {
            request.headers(headers);
        }
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
