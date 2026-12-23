package com.tabletap.it.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.client.RestClient;

import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.ReservationResult;
import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.client.CatalogClient;
import com.tabletap.catalog.client.CatalogClientConfiguration;
import com.tabletap.catalog.client.CatalogClientProperties;
import com.tabletap.common.security.InternalApi;
import com.tabletap.common.security.InternalApiProperties;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.it.support.ApiTestBase;

/**
 * Catalog's API over HTTP (what other services use in microservices mode), against this app's real catalog:
 * the HTTP client must answer exactly like the in-process catalog, and the internal endpoints must accept
 * only the service token.
 */
class InternalCatalogApiTest extends ApiTestBase {

    @Autowired
    TableDirectory inProcess;

    @Autowired
    InternalApiProperties internalApi;

    private CatalogClient client;
    private Staff owner;

    @BeforeEach
    void setUp() {
        client = CatalogClientConfiguration.create(new CatalogClientProperties("http://localhost:" + port,
                Duration.ofSeconds(1), Duration.ofSeconds(5), 3, Duration.ofMillis(10), 50, 20, 10,
                Duration.ofSeconds(10)), internalApi, RestClient.builder(), null);
        owner = signUpOwner();
    }

    @Test
    void tablesResolveOverHttpExactlyAsInProcess() {
        Table table = createTable(owner, "T1");
        RestaurantId restaurant = owner.restaurantId();

        assertThat(client.findByToken(table.token())).isEqualTo(inProcess.findByToken(table.token())).isPresent();
        assertThat(client.findById(restaurant, table.id())).isEqualTo(inProcess.findById(restaurant, table.id()))
                .isPresent();
        assertThat(client.findByToken("t_unknownunknownunknown0")).isEmpty();
        assertThat(client.findById(RestaurantId.of(UUID.randomUUID()), table.id())).as("other tenant").isEmpty();

        api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), owner.accessToken());
        assertThat(client.findByToken(table.token())).as("rotated away").isEmpty();
        assertThat(client.findById(restaurant, table.id())).get()
                .satisfies(ref -> assertThat(ref.tokenGeneration()).isEqualTo(2));
    }

    @Test
    void reservationsOverHttpAreAtomicAndIdempotent() {
        UUID item = createItem(owner, createCategory(owner, "Mains"), "Thali", 25_000, 5);
        RestaurantId restaurant = owner.restaurantId();
        UUID reservation = UUID.randomUUID();

        ReservationResult first = client.reserve(restaurant, reservation, List.of(new ReservationLine(item, 2)));
        ReservationResult again = client.reserve(restaurant, reservation, List.of(new ReservationLine(item, 2)));

        assertThat(first).isInstanceOf(ReservationResult.Reserved.class).isEqualTo(again);
        assertThat(stock(item)).as("reserved once").isEqualTo(3);
        assertThat(client.reserve(restaurant, UUID.randomUUID(), List.of(new ReservationLine(item, 4))))
                .isEqualTo(new ReservationResult.Rejected(ReservationResult.Reason.INSUFFICIENT_STOCK, List.of(item)));
        assertThat(client.release(restaurant, reservation)).isTrue();
        assertThat(client.release(restaurant, reservation)).isFalse();
        assertThat(stock(item)).isEqualTo(5);
    }

    @Test
    void internalEndpointsAcceptOnlyTheServiceToken() throws Exception {
        String path = "/internal/v1/catalog/tables/resolve";
        String body = "{\"token\":\"t_x\"}";

        assertThat(raw("POST", path, body, Map.of()).statusCode()).as("no credentials").isEqualTo(401);
        assertThat(raw("POST", path, body, Map.of(InternalApi.HEADER, "wrong-token-wrong-token-wrong-token-00"))
                .statusCode()).as("wrong service token").isEqualTo(401);
        assertThat(raw("POST", path, body, Map.of("Authorization", "Bearer " + owner.accessToken())).statusCode())
                .as("a user's token is not a service token").isEqualTo(401);
        assertThat(raw("POST", path, body, Map.of(InternalApi.HEADER, internalApi.token())).statusCode())
                .as("unknown table").isEqualTo(404);
    }

    @Test
    void theServiceTokenOpensNothingOnThePublicApi() throws Exception {
        HttpResponse<String> response = raw("GET", "/api/v1/orders", null, Map.of(InternalApi.HEADER, internalApi.token()));

        assertThat(response.statusCode()).isEqualTo(401);
    }

    private Integer stock(UUID item) {
        return jdbc.queryForObject("select stock from catalog.menu_items where id = ?", Integer.class, item);
    }

    private HttpResponse<String> raw(String method, String path, String body, Map<String, String> headers)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .header("Content-Type", "application/json");
        headers.forEach(request::header);
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

}
