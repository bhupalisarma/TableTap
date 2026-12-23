package com.tabletap.catalog.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.ReservationResult;
import com.tabletap.common.error.DependencyUnavailableException;
import com.tabletap.common.security.InternalApi;
import com.tabletap.common.security.InternalApiProperties;
import com.tabletap.common.tenant.RestaurantId;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;

/** The catalog client against a stub catalog: answers, retries, timeouts and the circuit breaker. */
class CatalogClientTest {

    private static final String TOKEN = "test-internal-token-0123456789-abcdef";
    private static final RestaurantId RESTAURANT = RestaurantId.of(UUID.randomUUID());

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private final Queue<String> tokensSeen = new ConcurrentLinkedQueue<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private volatile Function<HttpExchange, Reply> behaviour = e -> new Reply(200, "{}");

    record Reply(int status, String json) {
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            tokensSeen.add(String.valueOf(exchange.getRequestHeaders().getFirst(InternalApi.HEADER)));
            exchange.getRequestBody().readAllBytes();
            Reply reply = behaviour.apply(exchange);
            byte[] body = reply.json() == null ? new byte[0] : reply.json().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        server.stop(0);
    }

    private CatalogClient client(int minimumCalls) {
        CatalogClientProperties properties = new CatalogClientProperties(
                "http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofMillis(500), Duration.ofMillis(300), 3,
                Duration.ofMillis(10), 50, minimumCalls, minimumCalls, Duration.ofSeconds(30));
        return CatalogClientConfiguration.create(properties, new InternalApiProperties(TOKEN), RestClient.builder(), null);
    }

    @Test
    void resolvesTablesAndTreatsNotFoundAsAnAnswer() {
        UUID table = UUID.randomUUID();
        behaviour = e -> e.getRequestURI().getPath().endsWith("/tables/resolve")
                ? new Reply(200, "{\"restaurantId\":\"" + RESTAURANT.value() + "\",\"tableId\":\"" + table
                        + "\",\"label\":\"T1\",\"tokenGeneration\":3}")
                : new Reply(404, null);
        CatalogClient client = client(10);

        assertThat(client.findByToken("t_abc")).get().satisfies(ref -> {
            assertThat(ref.tableId()).isEqualTo(table);
            assertThat(ref.restaurantId()).isEqualTo(RESTAURANT);
            assertThat(ref.tokenGeneration()).isEqualTo(3);
        });
        assertThat(client.findById(RESTAURANT, UUID.randomUUID())).isEmpty();
        assertThat(client.findByToken(" ")).as("no call for a blank token").isEmpty();
        assertThat(requests).hasValue(2);
        assertThat(tokensSeen).containsOnly(TOKEN);
        assertThat(client.circuitState()).as("a 404 is not a failure").isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void mapsReservationsBothWays() {
        UUID item = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        behaviour = e -> e.getRequestURI().getPath().endsWith("/release")
                ? new Reply(200, "{\"released\":true}")
                : new Reply(200, "{\"outcome\":\"RESERVED\",\"reservationId\":\"" + reservation + "\",\"lines\":"
                        + "[{\"itemId\":\"" + item + "\",\"name\":\"Dal\",\"unitPricePaise\":20000,\"quantity\":2}]}");
        CatalogClient client = client(10);

        ReservationResult result = client.reserve(RESTAURANT, reservation, List.of(new ReservationLine(item, 2)));

        assertThat(result).isInstanceOfSatisfying(ReservationResult.Reserved.class, r -> {
            assertThat(r.reservationId()).isEqualTo(reservation);
            assertThat(r.lines()).singleElement().satisfies(l -> assertThat(l.unitPricePaise()).isEqualTo(20_000));
        });
        assertThat(client.release(RESTAURANT, reservation)).isTrue();

        behaviour = e -> new Reply(200, "{\"outcome\":\"REJECTED\",\"reason\":\"INSUFFICIENT_STOCK\",\"itemIds\":[\""
                + item + "\"]}");
        assertThat(client.reserve(RESTAURANT, reservation, List.of(new ReservationLine(item, 9))))
                .isEqualTo(new ReservationResult.Rejected(ReservationResult.Reason.INSUFFICIENT_STOCK, List.of(item)));
    }

    @Test
    void retriesServerErrorsThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        behaviour = e -> calls.incrementAndGet() < 3 ? new Reply(503, null) : new Reply(200, "{\"released\":false}");

        assertThat(client(10).release(RESTAURANT, UUID.randomUUID())).isFalse();
        assertThat(requests).hasValue(3);
    }

    @Test
    void givesUpAfterTheLastAttemptWithAServiceUnavailableError() {
        behaviour = e -> new Reply(500, null);

        assertThatThrownBy(() -> client(10).release(RESTAURANT, UUID.randomUUID()))
                .isInstanceOf(DependencyUnavailableException.class);
        assertThat(requests).hasValue(3);
    }

    @Test
    void aSlowCatalogTimesOut() {
        behaviour = e -> {
            try {
                release.await(5, TimeUnit.SECONDS); // held until the test ends: far beyond the 300 ms read timeout
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return new Reply(200, "{\"released\":true}");
        };
        long started = System.nanoTime();

        assertThatThrownBy(() -> client(10).release(RESTAURANT, UUID.randomUUID()))
                .isInstanceOf(DependencyUnavailableException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).as("three timed-out attempts, not a hang")
                .isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void theCircuitOpensAndThenFailsFastWithoutCallingTheCatalog() {
        behaviour = e -> new Reply(500, null);
        CatalogClient client = client(4);
        for (int i = 0; i < 2; i++) { // 2 calls x 3 attempts = 6 recorded failures, over the 4-call minimum
            assertThatThrownBy(() -> client.release(RESTAURANT, UUID.randomUUID()))
                    .isInstanceOf(DependencyUnavailableException.class);
        }
        assertThat(client.circuitState()).isEqualTo(CircuitBreaker.State.OPEN);
        int before = requests.get();

        assertThatThrownBy(() -> client.findById(RESTAURANT, UUID.randomUUID()))
                .isInstanceOf(DependencyUnavailableException.class);
        assertThat(requests).as("refused without a request").hasValue(before);
    }

    @Test
    void clientErrorsAreNotRetriedNorTreatedAsAnOutage() {
        behaviour = e -> new Reply(401, "{\"error\":\"UNAUTHENTICATED\"}");
        CatalogClient client = client(10);

        assertThatThrownBy(() -> client.release(RESTAURANT, UUID.randomUUID()))
                .isInstanceOf(HttpClientErrorException.Unauthorized.class);
        assertThat(requests).hasValue(1);
        assertThat(client.circuitState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void refusesToStartWithoutTheServiceToken() {
        CatalogClientProperties properties = new CatalogClientProperties("http://127.0.0.1:1", Duration.ofSeconds(1),
                Duration.ofSeconds(1), 3, Duration.ofMillis(10), 50, 10, 10, Duration.ofSeconds(10));
        assertThatThrownBy(() -> CatalogClientConfiguration.create(properties, new InternalApiProperties(null),
                RestClient.builder(), null)).isInstanceOf(IllegalStateException.class).hasMessageContaining("INTERNAL_API_TOKEN");
    }
}
