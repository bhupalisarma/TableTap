package com.tabletap.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.tabletap.it.support.StompTestClient;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The main flow in microservices mode, only through the gateway, against the stack started by
 * scripts/start-microservices.sh (local profile). Every step crosses services: sign-up (identity) creates the
 * restaurant (catalog) through RabbitMQ; the diner's code is emailed by notification-service (read from its
 * console log); identity resolves the table through catalog's internal API; an order (ordering) reserves
 * stock in catalog over HTTP and reaches the kitchen's WebSocket (realtime) through RabbitMQ and Redis.
 * <p>
 * Before anything runs, every service (and the gateway) must report ready on /actuator/health/readiness.
 * <p>
 * Settings: TABLETAP_E2E_GATEWAY_PORT (default 8080), TABLETAP_E2E_SERVICE_PORTS (default
 * 8081,8082,8083,8084,8085), TABLETAP_E2E_NOTIFICATION_LOG (default ../logs/notification-service.log,
 * relative to this module).
 */
@Tag("microservices-e2e")
class MicroservicesFlowTest {

    private static final Duration ASYNC = Duration.ofSeconds(20);
    private final JsonMapper json = JsonMapper.builder().build();
    private final int port = Integer.parseInt(env("TABLETAP_E2E_GATEWAY_PORT", "8080"));
    private final Path notificationLog = Path.of(env("TABLETAP_E2E_NOTIFICATION_LOG", "../logs/notification-service.log"));
    private final TestApi api = new TestApi(port, json);
    private StompTestClient kitchenScreen;
    private StompTestClient dinerScreen;

    @BeforeAll
    static void everyServiceIsReady() {
        List<Integer> ports = new java.util.ArrayList<>(Arrays.stream(
                env("TABLETAP_E2E_SERVICE_PORTS", "8081,8082,8083,8084,8085").split(","))
                .map(String::strip).map(Integer::parseInt).toList());
        ports.add(Integer.parseInt(env("TABLETAP_E2E_GATEWAY_PORT", "8080")));
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        await("every service reports ready on " + ports).atMost(Duration.ofMinutes(5)).pollInterval(Duration.ofSeconds(1))
                .until(() -> ports.stream().allMatch(p -> ready(http, p)));
    }

    private static boolean ready(HttpClient http, int port) {
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/actuator/health/readiness"))
                    .timeout(Duration.ofSeconds(2)).GET().build(), HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 && response.body().contains("\"UP\"");
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @AfterEach
    void close() {
        if (kitchenScreen != null) {
            kitchenScreen.close();
        }
        if (dinerScreen != null) {
            dinerScreen.close();
        }
    }

    @Test
    void aDinerOrdersAndPaysWhileTheKitchenWatchesLive() {
        // Owner signs up (identity); the restaurant appears in catalog once RestaurantRegistered is consumed.
        String ownerEmail = "owner-" + UUID.randomUUID() + "@example.com";
        TestApi.Response signup = api.post("/api/v1/auth/signup", Map.of("email", ownerEmail, "password",
                "correct-horse-battery", "displayName", "Asha Owner", "restaurantName", "Spice Route"), null);
        assertThat(signup.status()).as(signup.body().toString()).isEqualTo(201);
        String owner = signup.text("accessToken");
        String restaurantId = signup.body().get("user").get("restaurantId").asString();
        await().atMost(ASYNC).until(() -> api.get("/api/v1/restaurant", owner).status() == 200);

        // A staff invitation names the restaurant; a rename reaches it through catalog's RestaurantNamed event
        // (catalog -> RabbitMQ -> identity's local copy of names)
        String cookEmail = "cook-" + UUID.randomUUID() + "@example.com";
        assertThat(api.post("/api/v1/staff/invitations", Map.of("email", cookEmail, "role", "KITCHEN"), owner)
                .status()).isEqualTo(201);
        String inviteToken = await().atMost(ASYNC).until(() -> inviteTokenFor(cookEmail), t -> t != null);
        assertThat(api.put("/api/v1/restaurant", Map.of("name", "Spice Route Kitchen"), owner).status())
                .isEqualTo(200);
        await().atMost(ASYNC).until(() -> "Spice Route Kitchen".equals(api.post("/api/v1/auth/invitations/preview",
                Map.of("token", inviteToken), null).text("restaurantName")));

        // Menu and table (catalog)
        TestApi.Response table = api.post("/api/v1/tables", Map.of("label", "T1"), owner);
        assertThat(table.status()).as(table.body().toString()).isEqualTo(201);
        String tableToken = table.text("qrToken");
        String tableId = table.text("id");
        String category = api.post("/api/v1/menu/categories", Map.of("name", "Mains"), owner).text("id");
        TestApi.Response item = api.post("/api/v1/menu/items",
                Map.of("categoryId", category, "name", "Thali", "pricePaise", 25_000, "stock", 5), owner);
        assertThat(item.status()).as(item.body().toString()).isEqualTo(201);
        String itemId = item.text("id");

        // The kitchen screen connects through the gateway's WebSocket route (realtime)
        kitchenScreen = StompTestClient.connect(port, owner, json);
        assertThat(kitchenScreen.connected()).as(() -> "refused: " + kitchenScreen.awaitRefusal(0)).isTrue();
        BlockingQueue<JsonNode> kitchen = kitchenScreen.subscribe("/topic/restaurants/" + restaurantId + "/kitchen");

        // Diner signs in with a code (identity -> notification over RabbitMQ; identity -> catalog over HTTP)
        String dinerEmail = "diner-" + UUID.randomUUID() + "@example.com";
        assertThat(api.post("/api/v1/diner/otp", Map.of("tableToken", tableToken, "email", dinerEmail), null).status())
                .isEqualTo(202);
        String code = await().atMost(ASYNC).until(() -> codeFor(dinerEmail), c -> c != null);
        TestApi.Response verified = api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", tableToken, "email", dinerEmail, "code", code), null);
        assertThat(verified.status()).as(verified.body().toString()).isEqualTo(200);
        String diner = verified.text("accessToken");
        assertThat(api.post("/api/v1/diner/session", Map.of(), diner).status()).isEqualTo(200);
        dinerScreen = StompTestClient.connect(port, diner, json);
        BlockingQueue<JsonNode> tableUpdates = dinerScreen.subscribe(
                "/topic/restaurants/" + restaurantId + "/tables/" + tableId);

        // Order (ordering reserves stock in catalog over HTTP); the kitchen, subscribed since before the diner
        // signed in, sees it live. Repeating the request with the same key returns the same order.
        String key = "e2e-" + UUID.randomUUID();
        TestApi.Response placed = api.post("/api/v1/diner/orders",
                Map.of("lines", List.of(Map.of("itemId", itemId, "quantity", 2))), diner, Map.of("Idempotency-Key", key));
        assertThat(placed.status()).as(placed.body().toString()).isEqualTo(201);
        String orderId = placed.text("id");
        assertThat(placed.body().get("number").asLong()).as("the restaurant's first order").isEqualTo(1);
        JsonNode onKitchen = StompTestClient.next(kitchen, "ORDER_PLACED", ASYNC.toMillis());
        assertThat(onKitchen.toString()).contains(orderId);
        assertThat(onKitchen.get("data").get("orderNumber").asLong()).isEqualTo(1);
        assertThat(api.post("/api/v1/diner/orders", Map.of("lines", List.of(Map.of("itemId", itemId, "quantity", 2))),
                diner, Map.of("Idempotency-Key", key)).text("id")).as("same key, same order").isEqualTo(orderId);
        await().atMost(ASYNC).untilAsserted(() -> assertThat(stockOf(owner, itemId)).isEqualTo(3));

        // Kitchen moves the order along; the diner's screen follows
        for (String status : List.of("ACCEPTED", "PREPARING", "READY", "SERVED")) {
            TestApi.Response moved = api.post("/api/v1/orders/" + orderId + "/status", Map.of("status", status), owner);
            assertThat(moved.status()).as(status + ": " + moved.body()).isEqualTo(200);
        }
        JsonNode served = await().atMost(ASYNC).until(() -> StompTestClient.next(tableUpdates, "ORDER_STATUS_CHANGED", 500),
                update -> update != null && update.toString().contains("SERVED"));
        assertThat(served.toString()).contains(orderId);

        // Bill: the diner splits it; the split reaches the table's screens (ordering -> RabbitMQ -> realtime)
        assertThat(api.post("/api/v1/diner/bill/request", Map.of(), diner).status()).isEqualTo(200);
        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "EQUAL", "ways", 2, "version", 0), diner)
                .status()).isEqualTo(200);
        JsonNode split = StompTestClient.next(tableUpdates, "BILL_SPLIT_CHANGED", ASYNC.toMillis());
        assertThat(split).as("split pushed live").isNotNull();
        assertThat(split.get("data").get("splitWays").asInt()).isEqualTo(2);

        // The table has an open session: catalog, told by ordering's TableSessionOpened event, refuses removal
        TestApi.Response blocked = api.delete("/api/v1/tables/" + tableId, owner);
        assertThat(blocked.status()).as(blocked.body().toString()).isEqualTo(409);
        assertThat(blocked.error()).isEqualTo("TABLE_HAS_OPEN_SESSION");

        // Payment at the counter; the table session closes
        String session = api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();
        TestApi.Response paid = api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), owner);
        assertThat(paid.status()).as(paid.body().toString()).isEqualTo(200);
        assertThat(paid.text("status")).isEqualTo("PAID");
        assertThat(paid.body().get("totalPaise").asLong()).isEqualTo(50_000);

        // The owner rotates the table's QR code: catalog's TableTokenRotated event reaches ordering through
        // RabbitMQ, and from then on ordering refuses the diner's token on its own (no call to catalog).
        assertThat(api.post("/api/v1/tables/" + tableId + "/rotate-token", Map.of(), owner).status()).isEqualTo(200);
        await().atMost(ASYNC).untilAsserted(() ->
                assertThat(api.get("/api/v1/diner/session", diner).error()).isEqualTo("TABLE_ACCESS_REVOKED"));
        // Realtime closes the diner's live connection too (through the Redis fan-out to every instance)
        assertThat(dinerScreen.awaitRefusal(ASYNC.toMillis())).contains("TABLE_ACCESS_REVOKED");

        // Once catalog has the TableSessionClosed event, the table can be removed (409 until then)
        await().atMost(ASYNC).until(() -> api.delete("/api/v1/tables/" + tableId, owner).status() == 204);
    }

    private Integer stockOf(String owner, String itemId) {
        return api.get("/api/v1/menu/items/" + itemId, owner).body().get("stock").asInt();
    }

    /** The newest code emailed to this address, from notification-service's console sender. */
    private String codeFor(String email) throws IOException {
        if (!Files.exists(notificationLog)) {
            return null;
        }
        String log = Files.readString(notificationLog);
        int to = log.lastIndexOf("To: " + email);
        if (to < 0) {
            return null;
        }
        Matcher code = Pattern.compile("code is (\\d{6})").matcher(log.substring(to));
        return code.find() ? code.group(1) : null;
    }

    private String inviteTokenFor(String email) throws IOException {
        if (!Files.exists(notificationLog)) {
            return null;
        }
        String log = Files.readString(notificationLog);
        int to = log.lastIndexOf("To: " + email);
        if (to < 0) {
            return null;
        }
        Matcher token = Pattern.compile("/invite#([A-Za-z0-9_-]+)").matcher(log.substring(to));
        return token.find() ? token.group(1) : null;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

}
