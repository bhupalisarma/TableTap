package com.tabletap.it.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.StockReservations;
import com.tabletap.common.events.ordering.OrderPlaced;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.Concurrently;
import com.tabletap.it.support.RecordingEventHandler;
import com.tabletap.it.support.TestApi;
import com.tabletap.ordering.internal.order.AbandonedPlacementSweeper;

class OrderPlacementTest extends ApiTestBase {

    @Autowired
    RecordingEventHandler<OrderPlaced> placedEvents;

    @Autowired
    StockReservations reservations;

    @Autowired
    AbandonedPlacementSweeper sweeper;

    @Autowired
    com.tabletap.it.support.MutableClock clock;

    @Autowired
    List<org.springframework.scheduling.config.ScheduledTaskHolder> scheduledTasks;

    private Staff owner;
    private Table table;
    private UUID category;
    private UUID dal;
    private UUID biryani;

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        table = createTable(owner, "T5");
        category = createCategory(owner, "Mains");
        dal = createItem(owner, category, "Dal", 20_000, null);
        biryani = createItem(owner, category, "Biryani", 30_000, 10);
    }

    @Test
    void placesAnOrderWithPricesFixedAtPlacement() {
        String diner = seatDiner(table);

        TestApi.Response placed = placeOrder(diner, newKey(), List.of(line(dal, 2),
                Map.of("itemId", biryani.toString(), "quantity", 1, "note", "  extra spicy ")));

        assertThat(placed.status()).isEqualTo(201);
        assertThat(placed.headers().firstValue("Idempotent-Replayed")).hasValue("false");
        assertThat(placed.text("status")).isEqualTo("PLACED");
        assertThat(placed.body().get("totalPaise").asLong()).isEqualTo(70_000);
        assertThat(placed.body().get("placedByMe").asBoolean()).isTrue();
        assertThat(placed.body().get("items").get(1).get("note").asString()).isEqualTo("extra spicy");
        assertThat(stock(biryani)).isEqualTo(9);

        api.put("/api/v1/menu/items/" + dal, Map.of("categoryId", category.toString(), "name", "Dal Deluxe",
                "pricePaise", 99_000), owner.accessToken());
        TestApi.Response later = api.get("/api/v1/orders/" + placed.text("id"), owner.accessToken());
        assertThat(later.body().get("items").get(0).get("name").asString()).isEqualTo("Dal");
        assertThat(later.body().get("totalPaise").asLong()).isEqualTo(70_000);
        assertThat(later.body().get("history").get(0).get("to").asString()).isEqualTo("PLACED");
        assertThat(later.body().get("history").get(0).get("actorRole").asString()).isEqualTo("DINER");

        UUID orderId = UUID.fromString(placed.text("id"));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(placedEvents.received())
                .anySatisfy(e -> {
                    assertThat(e.payload().orderId()).isEqualTo(orderId);
                    assertThat(e.payload().tableLabel()).isEqualTo("T5");
                    assertThat(e.payload().lines()).hasSize(2);
                    assertThat(e.payload().totalPaise()).isEqualTo(70_000);
                }));
    }

    @Test
    void anIdempotencyKeyIsRequired() {
        String diner = seatDiner(table);

        assertThat(placeOrder(diner, null, List.of(line(dal, 1))).error()).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
        assertThat(placeOrder(diner, "short", List.of(line(dal, 1))).error()).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
    }

    @Test
    void aRepeatedKeyReturnsTheOriginalOrderAndNeverOrdersTwice() {
        String diner = seatDiner(table);
        String key = newKey();

        TestApi.Response first = placeOrder(diner, key, List.of(line(biryani, 2)));
        TestApi.Response again = placeOrder(diner, key, List.of(line(biryani, 2)));

        assertThat(again.status()).isEqualTo(201);
        assertThat(again.text("id")).isEqualTo(first.text("id"));
        assertThat(again.headers().firstValue("Idempotent-Replayed")).hasValue("true");
        assertThat(ordersFor(table)).isEqualTo(1);
        assertThat(stock(biryani)).isEqualTo(8);
    }

    @Test
    void aKeyCannotBeReusedForADifferentOrder() {
        String diner = seatDiner(table);
        String key = newKey();
        placeOrder(diner, key, List.of(line(dal, 1)));

        TestApi.Response different = placeOrder(diner, key, List.of(line(dal, 2)));

        assertThat(different.status()).isEqualTo(422);
        assertThat(different.error()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void parallelDuplicatesCreateExactlyOneOrder() throws Exception {
        String diner = seatDiner(table);
        String key = newKey();

        List<TestApi.Response> responses = Concurrently.run(12, () -> placeOrder(diner, key, List.of(line(biryani, 1))));

        assertThat(responses).allSatisfy(r -> assertThat(r.status()).isIn(201, 409));
        assertThat(responses).filteredOn(r -> r.status() == 409)
                .allSatisfy(r -> assertThat(r.error()).isEqualTo("ORDER_IN_PROGRESS"));
        assertThat(responses.stream().filter(r -> r.status() == 201).map(r -> r.text("id")).distinct()).hasSize(1);
        assertThat(ordersFor(table)).isEqualTo(1);
        assertThat(stock(biryani)).isEqualTo(9);
        assertThat(placeOrder(diner, key, List.of(line(biryani, 1))).status()).as("settled after the race").isEqualTo(201);
    }

    @Test
    void manyDinersRacingForLimitedStockNeverOversell() throws Exception {
        api.put("/api/v1/menu/items/" + biryani + "/stock", Map.of("stock", 5), owner.accessToken());
        List<String> diners = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Table t = createTable(owner, "Race " + i);
            for (int j = 0; j < 4; j++) {
                diners.add(seatDiner(t));
            }
        }
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();

        List<TestApi.Response> responses = Concurrently.run(diners.size(), () -> placeOrder(
                diners.get(next.getAndIncrement()), newKey(), List.of(line(biryani, 1))));

        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(5);
        assertThat(responses).filteredOn(r -> r.status() == 409)
                .allSatisfy(r -> assertThat(r.error()).isEqualTo("INSUFFICIENT_STOCK")).hasSize(11);
        assertThat(stock(biryani)).isZero();
    }

    @Test
    void rejectionsAreRememberedForTheKey() {
        String diner = seatDiner(table);
        api.put("/api/v1/menu/items/" + biryani + "/stock", Map.of("stock", 1), owner.accessToken());
        String key = newKey();

        assertThat(placeOrder(diner, key, List.of(line(biryani, 2))).error()).isEqualTo("INSUFFICIENT_STOCK");
        api.put("/api/v1/menu/items/" + biryani + "/stock", Map.of("stock", 50), owner.accessToken());

        assertThat(placeOrder(diner, key, List.of(line(biryani, 2))).error())
                .as("same key, same answer").isEqualTo("INSUFFICIENT_STOCK");
        assertThat(placeOrder(diner, newKey(), List.of(line(biryani, 2))).status()).as("a new attempt").isEqualTo(201);
    }

    @Test
    void insufficientStockNamesExactlyTheItemsThatRanShort() {
        String diner = seatDiner(table);
        UUID kheer = createItem(owner, category, "Kheer", 9_000, 1);
        api.put("/api/v1/menu/items/" + biryani + "/stock", Map.of("stock", 2), owner.accessToken());

        TestApi.Response oneShort = placeOrder(diner, newKey(), List.of(line(dal, 1), line(biryani, 2), line(kheer, 3)));
        assertThat(oneShort.status()).isEqualTo(409);
        assertThat(oneShort.error()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(itemIds(oneShort)).as("only the item that ran short").containsExactly(kheer);

        TestApi.Response bothShort = placeOrder(diner, newKey(), List.of(line(biryani, 3), line(kheer, 2)));
        assertThat(itemIds(bothShort)).containsExactlyInAnyOrder(biryani, kheer);
        assertThat(stock(biryani)).as("nothing reserved").isEqualTo(2);
    }

    @Test
    void unavailableItemsAreNamed() {
        String diner = seatDiner(table);
        api.put("/api/v1/menu/items/" + dal + "/availability", Map.of("available", false), owner.accessToken());
        UUID unknown = UUID.randomUUID();

        TestApi.Response refused = placeOrder(diner, newKey(), List.of(line(biryani, 1), line(dal, 1), line(unknown, 1)));

        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.error()).isEqualTo("ITEMS_UNAVAILABLE");
        assertThat(itemIds(refused)).as("the switched-off and the unknown item, not the available one")
                .containsExactlyInAnyOrder(dal, unknown);
    }

    @Test
    void aRetryWithTheSameKeyReturnsTheSameBodyItemIdsIncluded() {
        String diner = seatDiner(table);
        api.put("/api/v1/menu/items/" + biryani + "/stock", Map.of("stock", 1), owner.accessToken());
        api.put("/api/v1/menu/items/" + dal + "/availability", Map.of("available", false), owner.accessToken());
        String shortKey = newKey();
        String unavailableKey = newKey();

        TestApi.Response first = placeOrder(diner, shortKey, List.of(line(biryani, 2)));
        TestApi.Response firstUnavailable = placeOrder(diner, unavailableKey, List.of(line(dal, 1)));
        api.put("/api/v1/menu/items/" + biryani + "/stock", Map.of("stock", 50), owner.accessToken());
        api.put("/api/v1/menu/items/" + dal + "/availability", Map.of("available", true), owner.accessToken());
        TestApi.Response replay = placeOrder(diner, shortKey, List.of(line(biryani, 2)));
        TestApi.Response replayUnavailable = placeOrder(diner, unavailableKey, List.of(line(dal, 1)));

        for (TestApi.Response[] pair : List.of(new TestApi.Response[] {first, replay},
                new TestApi.Response[] {firstUnavailable, replayUnavailable})) {
            assertThat(pair[1].status()).isEqualTo(409);
            assertThat(withoutTraceId(pair[1])).as("same body apart from the trace ID")
                    .isEqualTo(withoutTraceId(pair[0]));
            assertThat(pair[1].body().get("details").get("itemIds")).hasSize(1);
        }
        assertThat(itemIds(replay)).containsExactly(biryani);
        assertThat(itemIds(replayUnavailable)).containsExactly(dal);
    }

    private static List<UUID> itemIds(TestApi.Response response) {
        List<UUID> ids = new ArrayList<>();
        response.body().get("details").get("itemIds").forEach(id -> ids.add(UUID.fromString(id.asString())));
        return ids;
    }

    private static Map<String, String> withoutTraceId(TestApi.Response response) {
        Map<String, String> fields = new java.util.TreeMap<>();
        response.body().properties().forEach(e -> {
            if (!e.getKey().equals("traceId")) {
                fields.put(e.getKey(), e.getValue().toString());
            }
        });
        return fields;
    }

    @Test
    void unavailableAndForeignItemsAreRefused() {
        String diner = seatDiner(table);
        api.put("/api/v1/menu/items/" + dal + "/availability", Map.of("available", false), owner.accessToken());
        Staff other = signUpOwner();
        UUID foreign = createItem(other, createCategory(other, "Theirs"), "Their Dish", 1_000, null);

        assertThat(placeOrder(diner, newKey(), List.of(line(dal, 1))).error()).isEqualTo("ITEMS_UNAVAILABLE");
        assertThat(placeOrder(diner, newKey(), List.of(line(foreign, 1))).error()).isEqualTo("ITEMS_UNAVAILABLE");
        assertThat(ordersFor(table)).isZero();
    }

    @Test
    void cartsAreValidated() {
        String diner = seatDiner(table);

        assertThat(placeOrder(diner, newKey(), List.of()).error()).isEqualTo("VALIDATION_FAILED");
        assertThat(placeOrder(diner, newKey(), List.of(line(dal, 0))).error()).isEqualTo("VALIDATION_FAILED");
        assertThat(placeOrder(diner, newKey(), List.of(line(dal, 21))).error()).isEqualTo("VALIDATION_FAILED");
        assertThat(placeOrder(diner, newKey(), List.of(Map.of("itemId", dal.toString(), "quantity", 1,
                "note", "x".repeat(201)))).error()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void onlyDinersPlaceOrders() {
        assertThat(placeOrder(owner.accessToken(), newKey(), List.of(line(dal, 1))).status()).isEqualTo(403);
    }

    @Test
    void aRetryFinishesAPlacementWhoseFirstAttemptDied() {
        String diner = seatDiner(table);
        // A completed order gives us the fingerprint of this exact cart.
        String referenceKey = newKey();
        placeOrder(diner, referenceKey, List.of(line(biryani, 2)));
        Map<String, Object> reference = jdbc.queryForMap(
                "select session_diner_id, restaurant_id, request_hash from ordering.idempotency_keys where idempotency_key = ?",
                referenceKey);
        // Simulate a request that claimed key-crashed, reserved stock, then died before recording the order.
        UUID orderId = UUID.randomUUID();
        Timestamp longAgo = Timestamp.from(Instant.now().minus(Duration.ofMinutes(1)));
        jdbc.update("""
                insert into ordering.idempotency_keys (session_diner_id, idempotency_key, restaurant_id, request_hash,
                    order_id, status, created_at, updated_at) values (?, 'key-crashed', ?, ?, ?, 'PENDING', ?, ?)""",
                reference.get("session_diner_id"), reference.get("restaurant_id"), reference.get("request_hash"),
                orderId, longAgo, longAgo);
        reservations.reserve(owner.restaurantId(), orderId, List.of(new ReservationLine(biryani, 2)));
        assertThat(stock(biryani)).isEqualTo(6);

        TestApi.Response retry = placeOrder(diner, "key-crashed", List.of(line(biryani, 2)));

        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.text("id")).isEqualTo(orderId.toString());
        assertThat(stock(biryani)).as("the earlier reservation was reused, not repeated").isEqualTo(6);
    }

    @Test
    void abandonedPlacementsGiveTheirStockBack() {
        String diner = seatDiner(table);
        String referenceKey = newKey();
        placeOrder(diner, referenceKey, List.of(line(biryani, 3)));
        Map<String, Object> reference = jdbc.queryForMap(
                "select session_diner_id, restaurant_id, request_hash from ordering.idempotency_keys where idempotency_key = ?",
                referenceKey);
        UUID orderId = UUID.randomUUID();
        Timestamp longAgo = Timestamp.from(Instant.now().minus(Duration.ofMinutes(10)));
        jdbc.update("""
                insert into ordering.idempotency_keys (session_diner_id, idempotency_key, restaurant_id, request_hash,
                    order_id, status, created_at, updated_at) values (?, 'key-abandoned', ?, ?, ?, 'PENDING', ?, ?)""",
                reference.get("session_diner_id"), reference.get("restaurant_id"), reference.get("request_hash"),
                orderId, longAgo, longAgo);
        reservations.reserve(owner.restaurantId(), orderId, List.of(new ReservationLine(biryani, 3)));
        assertThat(stock(biryani)).isEqualTo(4);

        assertThat(sweeper.sweepOnce()).isGreaterThanOrEqualTo(1);

        assertThat(stock(biryani)).isEqualTo(7);
        assertThat(placeOrder(diner, "key-abandoned", List.of(line(biryani, 3))).error()).isEqualTo("ORDER_NOT_PLACED");
        assertThat(sweeper.sweepOnce()).as("nothing left to sweep for this key").isZero();
    }

    @Test
    void aStuckPlacementIsReleasedAfterFiveMinutesAndNotBefore() {
        String diner = seatDiner(table);
        String referenceKey = newKey();
        placeOrder(diner, referenceKey, List.of(line(biryani, 1)));
        Map<String, Object> reference = jdbc.queryForMap(
                "select session_diner_id, restaurant_id, request_hash from ordering.idempotency_keys where idempotency_key = ?",
                referenceKey);
        int before = stock(biryani);
        // a placement that reserved stock and then died (no retry ever comes)
        UUID orderId = UUID.randomUUID();
        String stuckKey = newKey();
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("""
                insert into ordering.idempotency_keys (session_diner_id, idempotency_key, restaurant_id, request_hash,
                    order_id, status, created_at, updated_at) values (?, ?, ?, ?, ?, 'PENDING', ?, ?)""",
                reference.get("session_diner_id"), stuckKey, reference.get("restaurant_id"), reference.get("request_hash"),
                orderId, now, now);
        reservations.reserve(owner.restaurantId(), orderId, List.of(new ReservationLine(biryani, 2)));
        assertThat(stock(biryani)).isEqualTo(before - 2);

        try {
            clock.advance(Duration.ofMinutes(4));
            sweeper.sweepOnce();
            assertThat(stock(biryani)).as("still held at 4 minutes").isEqualTo(before - 2);

            clock.advance(Duration.ofMinutes(2));
            sweeper.sweepOnce();
            assertThat(stock(biryani)).as("released after 5 minutes").isEqualTo(before);
            assertThat(jdbc.queryForObject("select status from ordering.idempotency_keys where idempotency_key = ?",
                    String.class, stuckKey)).isEqualTo("ABANDONED");
        } finally {
            clock.reset();
        }
    }

    @Test
    void theSweeperRunsOnASchedule() {
        List<String> tasks = scheduledTasks.stream().flatMap(h -> h.getScheduledTasks().stream())
                .map(t -> t.getTask())
                .filter(t -> t instanceof org.springframework.scheduling.config.FixedDelayTask)
                .filter(t -> t.toString().contains("AbandonedPlacementSweeper.scheduled")
                        || t.getRunnable().toString().contains("AbandonedPlacementSweeper.scheduled"))
                .map(t -> ((org.springframework.scheduling.config.FixedDelayTask) t).getIntervalDuration().toString())
                .toList();
        assertThat(tasks).as("registered with the scheduler, every 60 s by default").containsExactly("PT1M");
    }

    private Integer stock(UUID itemId) {
        return jdbc.queryForObject("select stock from catalog.menu_items where id = ?", Integer.class, itemId);
    }

    private int ordersFor(Table t) {
        return jdbc.queryForObject("""
                select count(*) from ordering.orders o join ordering.table_sessions s on s.id = o.session_id
                where s.table_id = ?""", Integer.class, t.id());
    }
}
