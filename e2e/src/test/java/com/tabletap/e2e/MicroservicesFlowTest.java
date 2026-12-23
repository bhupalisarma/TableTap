package com.tabletap.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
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
 * Settings: TABLETAP_E2E_GATEWAY_PORT (default 8080), TABLETAP_E2E_NOTIFICATION_LOG (default
 * ../logs/notification-service.log, relative to this module).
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
        kitchenScreen = StompTestClient.connect(port, owner, json, ASYNC);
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
        JsonNode onKitchen = StompTestClient.next(kitchen, "ORDER_PLACED", ASYNC.toMillis());
        assertThat(onKitchen.toString()).contains(orderId);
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

        // Bill and payment at the counter; the table session closes
        assertThat(api.post("/api/v1/diner/bill/request", Map.of(), diner).status()).isEqualTo(200);
        String session = api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();
        TestApi.Response paid = api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), owner);
        assertThat(paid.status()).as(paid.body().toString()).isEqualTo(200);
        assertThat(paid.text("status")).isEqualTo("PAID");
        assertThat(paid.body().get("totalPaise").asLong()).isEqualTo(50_000);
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

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

}
