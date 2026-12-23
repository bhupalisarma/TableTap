package com.tabletap.it.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.events.ordering.OrderStatusChanged;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.Concurrently;
import com.tabletap.it.support.RecordingEventHandler;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

class OrderLifecycleTest extends ApiTestBase {

    @Autowired
    RecordingEventHandler<OrderStatusChanged> statusEvents;

    private Staff owner;
    private Staff kitchen;
    private Staff waiter;
    private Table table;
    private String diner;
    private UUID biryani;

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        kitchen = inviteAndAccept(owner, "KITCHEN");
        waiter = inviteAndAccept(owner, "WAITER");
        table = createTable(owner, "T2");
        biryani = createItem(owner, createCategory(owner, "Mains"), "Biryani", 30_000, 10);
        diner = seatDiner(table);
    }

    @Test
    void anOrderGoesFromKitchenToTableWithEveryStepRecorded() {
        String id = order(2);

        for (String next : List.of("ACCEPTED", "PREPARING", "READY")) {
            TestApi.Response moved = moveOrder(kitchen, id, next);
            assertThat(moved.status()).as(next).isEqualTo(200);
            assertThat(moved.text("status")).isEqualTo(next);
        }
        assertThat(moveOrder(waiter, id, "SERVED").text("status")).isEqualTo("SERVED");

        JsonNode history = api.get("/api/v1/orders/" + id, owner.accessToken()).body().get("history");
        assertThat(history).hasSize(5);
        assertThat(history.get(1).get("from").asString()).isEqualTo("PLACED");
        assertThat(history.get(1).get("to").asString()).isEqualTo("ACCEPTED");
        assertThat(history.get(1).get("actorRole").asString()).isEqualTo("KITCHEN");
        assertThat(history.get(1).get("actorId").asString()).isEqualTo(kitchen.userId().toString());
        assertThat(history.get(4).get("actorId").asString()).isEqualTo(waiter.userId().toString());
        assertThat(history.get(4).get("at").asString()).isNotBlank();

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(statusesOf(id))
                .containsExactlyInAnyOrder(OrderStatus.ACCEPTED, OrderStatus.PREPARING, OrderStatus.READY,
                        OrderStatus.SERVED));
        assertThat(stock()).as("served orders keep their stock").isEqualTo(8);
    }

    @Test
    void invalidTransitionsAreRejectedWithAClearError() {
        String id = order(1);

        assertThat(moveOrder(kitchen, id, "READY").error()).as("skipping steps").isEqualTo("INVALID_TRANSITION");
        assertThat(moveOrder(kitchen, id, "PLACED").error()).isEqualTo("TRANSITION_NOT_ALLOWED");
        moveOrder(kitchen, id, "ACCEPTED");
        assertThat(moveOrder(kitchen, id, "REJECTED").error()).as("reject only from PLACED")
                .isEqualTo("INVALID_TRANSITION");
        moveOrder(kitchen, id, "PREPARING");
        TestApi.Response cancel = moveOrder(waiter, id, "CANCELLED");
        assertThat(cancel.status()).isEqualTo(409);
        assertThat(cancel.error()).isEqualTo("INVALID_TRANSITION");
        assertThat(cancel.body().get("message").asString()).contains("PREPARING").contains("CANCELLED");
        moveOrder(kitchen, id, "READY");
        moveOrder(waiter, id, "SERVED");
        assertThat(moveOrder(owner, id, "CANCELLED").error()).as("final").isEqualTo("INVALID_TRANSITION");
    }

    @Test
    void eachRoleMakesOnlyItsOwnMoves() {
        String id = order(1);

        assertThat(moveOrder(waiter, id, "ACCEPTED").error()).isEqualTo("TRANSITION_NOT_ALLOWED");
        assertThat(moveOrder(kitchen, id, "CANCELLED").error()).isEqualTo("TRANSITION_NOT_ALLOWED");
        moveOrder(kitchen, id, "ACCEPTED");
        moveOrder(kitchen, id, "PREPARING");
        moveOrder(kitchen, id, "READY");
        assertThat(moveOrder(kitchen, id, "SERVED").error()).isEqualTo("TRANSITION_NOT_ALLOWED");
        assertThat(api.post("/api/v1/orders/" + id + "/status", Map.of("status", "SERVED"), diner).status())
                .isEqualTo(403);
        assertThat(moveOrder(owner, id, "SERVED").status()).as("the owner can do anything valid").isEqualTo(200);
    }

    @Test
    void rejectingAnOrderReleasesItsStock() {
        String id = order(3);
        assertThat(stock()).isEqualTo(7);

        TestApi.Response rejected = api.post("/api/v1/orders/" + id + "/status",
                Map.of("status", "REJECTED", "reason", "Kitchen closing"), kitchen.accessToken());

        assertThat(rejected.text("status")).isEqualTo("REJECTED");
        await().atMost(Duration.ofSeconds(5)).until(() -> stock() == 10);
        assertThat(api.get("/api/v1/orders/" + id, owner.accessToken()).body().get("history").get(1).get("reason")
                .asString()).isEqualTo("Kitchen closing");
    }

    @Test
    void aDinerCancelsTheirOwnOrderBeforePreparationOnly() {
        String mine = order(2);
        String other = seatDiner(table);
        String theirs = placeOrder(other, newKey(), List.of(line(biryani, 1))).text("id");

        assertThat(api.post("/api/v1/diner/orders/" + theirs + "/cancel", Map.of(), diner).error())
                .as("not someone else's").isEqualTo("TRANSITION_NOT_ALLOWED");
        TestApi.Response cancelled = api.post("/api/v1/diner/orders/" + mine + "/cancel", Map.of("reason", "Changed mind"),
                diner);
        assertThat(cancelled.text("status")).isEqualTo("CANCELLED");
        await().atMost(Duration.ofSeconds(5)).until(() -> stock() == 9);

        moveOrder(kitchen, theirs, "ACCEPTED");
        moveOrder(kitchen, theirs, "PREPARING");
        assertThat(api.post("/api/v1/diner/orders/" + theirs + "/cancel", Map.of(), other).error())
                .isEqualTo("INVALID_TRANSITION");
    }

    @Test
    void concurrentMovesOfOneOrderApplyOnce() throws Exception {
        String id = order(1);

        List<Integer> statuses = Concurrently.run(10, () -> moveOrder(kitchen, id, "ACCEPTED").status());

        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(9);
        assertThat(api.get("/api/v1/orders/" + id, owner.accessToken()).body().get("history")).hasSize(2);
    }

    @Test
    void cancelAndRejectRacingReleaseStockOnce() throws Exception {
        String id = order(4);

        Concurrently.run(2, () -> List.of(moveOrder(kitchen, id, "REJECTED"), moveOrder(waiter, id, "CANCELLED")));

        await().atMost(Duration.ofSeconds(5)).until(() -> stock() == 10);
        // a second release would push it above 10: it must hold at 10
        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(3)).until(() -> stock() == 10);
    }

    @Test
    void kitchenListsActiveOrdersOldestFirst() {
        String first = order(1);
        String second = order(1);
        String done = order(1);
        moveOrder(kitchen, done, "REJECTED");
        moveOrder(kitchen, first, "ACCEPTED");

        JsonNode active = api.get("/api/v1/orders?status=PLACED&status=ACCEPTED&status=PREPARING&status=READY",
                kitchen.accessToken()).body();

        assertThat(active.get("items")).extracting(o -> o.get("id").asString()).containsExactly(first, second);
        assertThat(active.get("totalItems").asLong()).isEqualTo(2);
    }

    @Test
    void everyDinerAtTheTableSeesTheTablesOrders() {
        String mine = order(1);
        String other = seatDiner(table);

        JsonNode orders = api.get("/api/v1/diner/session", other).body().get("orders");

        assertThat(orders).hasSize(1);
        assertThat(orders.get(0).get("id").asString()).isEqualTo(mine);
        assertThat(orders.get(0).get("placedByMe").asBoolean()).isFalse();
    }

    private String order(int quantity) {
        TestApi.Response placed = placeOrder(diner, newKey(), List.of(line(biryani, quantity)));
        assertThat(placed.status()).as(placed.body().toString()).isEqualTo(201);
        return placed.text("id");
    }

    private int stock() {
        return jdbc.queryForObject("select stock from catalog.menu_items where id = ?", Integer.class, biryani);
    }

    private List<OrderStatus> statusesOf(String orderId) {
        return statusEvents.received().stream().map(e -> e.payload())
                .filter(p -> p.orderId().toString().equals(orderId)).map(OrderStatusChanged::to).toList();
    }
}
