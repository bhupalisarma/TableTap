package com.tabletap.it.ordering;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.common.events.ordering.BillPaid;
import com.tabletap.common.events.ordering.BillRequested;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.Concurrently;
import com.tabletap.it.support.RecordingEventHandler;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

/** Bill, splits, payment at the counter, and the session closing. */
class BillingTest extends ApiTestBase {

    @Autowired
    RecordingEventHandler<BillRequested> billRequested;

    @Autowired
    RecordingEventHandler<BillPaid> billPaid;

    private Staff owner;
    private Staff kitchen;
    private Staff waiter;
    private Table table;
    private UUID biryani; // 300.00
    private UUID lassi;   // 80.00
    private UUID naan;    // 40.00

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        kitchen = inviteAndAccept(owner, "KITCHEN");
        waiter = inviteAndAccept(owner, "WAITER");
        table = createTable(owner, "T1");
        UUID mains = createCategory(owner, "Mains");
        biryani = createItem(owner, mains, "Biryani", 30_000, null);
        lassi = createItem(owner, mains, "Lassi", 8_000, null);
        naan = createItem(owner, mains, "Naan", 4_000, null);
    }

    @Test
    void aTableAsksForTheBillSplitsItAndPaysAtTheCounter() {
        String asha = seatDiner(table);
        String ravi = seatDiner(table);
        String first = placeOrder(asha, newKey(), List.of(line(biryani, 1), line(lassi, 1))).text("id");
        String second = placeOrder(ravi, newKey(), List.of(line(naan, 2))).text("id");
        serve(first);
        serve(second);

        TestApi.Response requested = api.post("/api/v1/diner/bill/request", Map.of(), asha);
        assertThat(requested.status()).isEqualTo(200);
        assertThat(requested.body().get("requested").asBoolean()).isTrue();
        assertThat(requested.body().get("totalPaise").asLong()).isEqualTo(46_000);
        assertThat(requested.body().get("lines")).hasSize(3);
        assertThat(requested.body().get("shares")).hasSize(1);
        assertThat(eventsFor(billRequested, requested.text("billId"))).isEqualTo(1);
        // asking again alerts no one
        api.post("/api/v1/diner/bill/request", Map.of(), ravi);
        assertThat(eventsFor(billRequested, requested.text("billId"))).isEqualTo(1);

        TestApi.Response equal = api.put("/api/v1/diner/bill/split", Map.of("mode", "EQUAL", "ways", 3), ravi);
        assertThat(equal.status()).isEqualTo(200);
        assertThat(amounts(equal.body())).containsExactly(15_334L, 15_333L, 15_333L);

        // by items, with the biryani shared by both
        long biryaniLine = lineId(equal.body(), "Biryani");
        UUID ashaId = me(asha);
        UUID raviId = me(ravi);
        TestApi.Response byItems = api.put("/api/v1/diner/bill/split", Map.of("mode", "BY_ITEMS", "sharedBy",
                List.of(Map.of("orderItemId", biryaniLine, "dinerIds", List.of(raviId, ashaId)))), asha);
        assertThat(byItems.status()).isEqualTo(200);
        // asha: half the biryani + lassi = 15000 + 8000; ravi: half the biryani + 2 naan = 15000 + 8000
        assertThat(amounts(byItems.body())).containsExactly(23_000L, 23_000L);
        assertThat(byItems.body().get("shares").get(0).get("me").asBoolean()).isTrue();
        assertThat(byItems.body().get("shares").get(1).get("me").asBoolean()).isFalse();

        TestApi.Response paid = api.post("/api/v1/table-sessions/" + sessionOf(asha) + "/bill/paid", Map.of(),
                waiter.accessToken());
        assertThat(paid.status()).isEqualTo(200);
        assertThat(paid.headers().firstValue("Idempotent-Replayed")).contains("false");
        assertThat(paid.text("status")).isEqualTo("PAID");
        assertThat(paid.body().get("totalPaise").asLong()).isEqualTo(46_000);
        assertThat(amounts(paid.body())).containsExactly(23_000L, 23_000L);
        assertThat(eventsFor(billPaid, paid.text("billId"))).isEqualTo(1);

        // the session is closed: the diners see the paid bill and cannot order
        assertThat(api.get("/api/v1/diner/session", asha).body().get("session").get("status").asString())
                .isEqualTo("CLOSED");
        assertThat(api.get("/api/v1/diner/bill", ravi).text("status")).isEqualTo("PAID");
        assertThat(placeOrder(asha, newKey(), List.of(line(naan, 1))).error()).isEqualTo("TABLE_SESSION_CLOSED");
        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "NONE"), asha).error())
                .isEqualTo("TABLE_SESSION_CLOSED");
        // the recorded shares do not change afterwards
        assertThat(jdbc.queryForList("select amount_paise from ordering.bill_shares where bill_id = ?::uuid order by position",
                Long.class, paid.text("billId"))).containsExactly(23_000L, 23_000L);
        // and the next party gets a fresh session and bill
        String next = seatDiner(table);
        assertThat(sessionOf(next)).isNotEqualTo(sessionOf(asha));
        assertThat(api.get("/api/v1/diner/bill", next).body().get("totalPaise").asLong()).isZero();
    }

    @Test
    void markingPaidTwiceReturnsThePaidBill() throws Exception {
        String diner = seatDiner(table);
        serve(placeOrder(diner, newKey(), List.of(line(lassi, 1))).text("id"));
        String session = sessionOf(diner);

        List<TestApi.Response> responses = Concurrently.run(6,
                () -> api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), waiter.accessToken()));

        assertThat(responses).extracting(TestApi.Response::status).containsOnly(200);
        assertThat(responses).extracting(r -> r.headers().firstValue("Idempotent-Replayed").orElseThrow())
                .containsOnlyOnce("false");
        assertThat(eventsFor(billPaid, responses.get(0).text("billId"))).isEqualTo(1);
    }

    @Test
    void paymentWaitsUntilEveryOrderIsServedAndLeavesOutVoidOrders() {
        String diner = seatDiner(table);
        String served = placeOrder(diner, newKey(), List.of(line(biryani, 1))).text("id");
        String rejected = placeOrder(diner, newKey(), List.of(line(lassi, 3))).text("id");
        String cooking = placeOrder(diner, newKey(), List.of(line(naan, 1))).text("id");
        serve(served);
        moveOrder(kitchen, rejected, "REJECTED");
        moveOrder(kitchen, cooking, "ACCEPTED");
        String session = sessionOf(diner);

        TestApi.Response early = api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), waiter.accessToken());
        assertThat(early.status()).isEqualTo(409);
        assertThat(early.error()).isEqualTo("ORDERS_IN_PROGRESS");
        JsonNode bill = api.get("/api/v1/table-sessions/" + session + "/bill", waiter.accessToken()).body();
        assertThat(bill.get("ordersInProgress").asLong()).isEqualTo(1);
        assertThat(bill.get("totalPaise").asLong()).as("rejected order left out").isEqualTo(34_000);

        moveOrder(kitchen, cooking, "PREPARING");
        moveOrder(kitchen, cooking, "READY");
        moveOrder(waiter, cooking, "SERVED");
        TestApi.Response paid = api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), waiter.accessToken());
        assertThat(paid.status()).isEqualTo(200);
        assertThat(paid.body().get("totalPaise").asLong()).isEqualTo(34_000);
    }

    @Test
    void thereMustBeSomethingToPayFor() {
        String diner = seatDiner(table);
        assertThat(api.post("/api/v1/diner/bill/request", Map.of(), diner).error()).isEqualTo("NOTHING_TO_BILL");
        assertThat(api.post("/api/v1/table-sessions/" + sessionOf(diner) + "/bill/paid", Map.of(), waiter.accessToken())
                .error()).isEqualTo("NOTHING_TO_BILL");
        String cancelled = placeOrder(diner, newKey(), List.of(line(naan, 1))).text("id");
        api.post("/api/v1/diner/orders/" + cancelled + "/cancel", Map.of(), diner);
        assertThat(api.post("/api/v1/diner/bill/request", Map.of(), diner).error()).isEqualTo("NOTHING_TO_BILL");
    }

    @Test
    void invalidSplitsAreRefused() {
        String diner = seatDiner(table);
        placeOrder(diner, newKey(), List.of(line(naan, 1)));
        Table other = createTable(owner, "T2");
        String stranger = seatDiner(other);
        placeOrder(stranger, newKey(), List.of(line(lassi, 1)));
        long strangersLine = lineId(api.get("/api/v1/diner/bill", stranger).body(), "Lassi");
        long myLine = lineId(api.get("/api/v1/diner/bill", diner).body(), "Naan");

        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "EQUAL"), diner).error()).isEqualTo("INVALID_SPLIT");
        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "EQUAL", "ways", 1), diner).status()).isEqualTo(400);
        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "EQUAL", "ways", 51), diner).status()).isEqualTo(400);
        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "HALVES"), diner).status()).isEqualTo(400);
        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "BY_ITEMS", "sharedBy",
                List.of(Map.of("orderItemId", strangersLine, "dinerIds", List.of(me(diner))))), diner).error())
                .as("another table's item").isEqualTo("INVALID_SPLIT");
        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "BY_ITEMS", "sharedBy",
                List.of(Map.of("orderItemId", myLine, "dinerIds", List.of(me(stranger))))), diner).error())
                .as("another table's diner").isEqualTo("INVALID_SPLIT");
        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "BY_ITEMS", "sharedBy",
                List.of(Map.of("orderItemId", myLine, "dinerIds", List.of()))), diner).status()).isEqualTo(400);
    }

    @Test
    void floorStaffCanSplitAndListBills() {
        String diner = seatDiner(table);
        placeOrder(diner, newKey(), List.of(line(biryani, 1)));
        api.post("/api/v1/diner/bill/request", Map.of(), diner);
        String session = sessionOf(diner);

        TestApi.Response split = api.put("/api/v1/table-sessions/" + session + "/bill/split",
                Map.of("mode", "EQUAL", "ways", 4), waiter.accessToken());
        assertThat(amounts(split.body())).containsExactly(7_500L, 7_500L, 7_500L, 7_500L);
        assertThat(api.get("/api/v1/diner/bill", diner).body().get("splitMode").asString()).isEqualTo("EQUAL");

        JsonNode requested = api.get("/api/v1/bills?requested=true&status=OPEN", waiter.accessToken()).body();
        assertThat(requested.get("items")).hasSize(1);
        assertThat(requested.get("items").get(0).get("tableLabel").asString()).isEqualTo("T1");
    }

    @Test
    void onlyWaitersAndOwnersHandleBillsAndOnlyDinersAskForThem() {
        String diner = seatDiner(table);
        serve(placeOrder(diner, newKey(), List.of(line(naan, 1))).text("id"));
        String session = sessionOf(diner);

        assertThat(api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), kitchen.accessToken()).status())
                .isEqualTo(403);
        assertThat(api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), diner).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/table-sessions/" + session + "/bill", kitchen.accessToken()).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/bills", kitchen.accessToken()).status()).isEqualTo(403);
        assertThat(api.post("/api/v1/diner/bill/request", Map.of(), waiter.accessToken()).status()).isEqualTo(403);
        assertThat(api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), owner.accessToken()).status())
                .isEqualTo(200);
    }

    @Test
    void anotherRestaurantCannotSeeSplitOrPayTheBill() {
        String diner = seatDiner(table);
        serve(placeOrder(diner, newKey(), List.of(line(naan, 1))).text("id"));
        api.post("/api/v1/diner/bill/request", Map.of(), diner);
        String session = sessionOf(diner);
        Staff otherOwner = signUpOwner();
        Staff otherWaiter = inviteAndAccept(otherOwner, "WAITER");

        assertThat(api.get("/api/v1/table-sessions/" + session + "/bill", otherWaiter.accessToken()).status())
                .isEqualTo(404);
        assertThat(api.put("/api/v1/table-sessions/" + session + "/bill/split", Map.of("mode", "EQUAL", "ways", 2),
                otherWaiter.accessToken()).status()).isEqualTo(404);
        assertThat(api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), otherOwner.accessToken())
                .status()).isEqualTo(404);
        assertThat(api.get("/api/v1/bills", otherOwner.accessToken()).body().get("items")).isEmpty();
        assertThat(api.get("/api/v1/diner/bill", diner).text("status")).isEqualTo("OPEN");
    }

    @Test
    void anOrderRacingThePaymentIsEitherBilledOrRefusedWithItsStockReturned() throws Exception {
        UUID limited = createItem(owner, createCategory(owner, "Specials"), "Kulfi", 6_000, 10);
        String diner = seatDiner(table);
        serve(placeOrder(diner, newKey(), List.of(line(naan, 1))).text("id"));
        String session = sessionOf(diner);

        java.util.concurrent.atomic.AtomicInteger turn = new java.util.concurrent.atomic.AtomicInteger();
        List<TestApi.Response> results = Concurrently.run(2, () -> turn.getAndIncrement() == 0
                ? api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), waiter.accessToken())
                : placeOrder(diner, newKey(), List.of(line(limited, 2))));

        TestApi.Response payment = results.stream()
                .filter(r -> r.body().has("shares") || "ORDERS_IN_PROGRESS".equals(r.error())).findFirst().orElseThrow();
        Long stock = jdbc.queryForObject("select stock from catalog.menu_items where id = ?", Long.class, limited);
        if (payment.status() == 200) {
            // paid first: the order was refused and its stock given back
            assertThat(stock).isEqualTo(10);
            assertThat(payment.body().get("totalPaise").asLong()).isEqualTo(4_000);
        } else {
            // the order got in first: payment waits for it
            assertThat(stock).isEqualTo(8);
        }
    }

    // ---- helpers ----

    private void serve(String orderId) {
        for (String step : List.of("ACCEPTED", "PREPARING", "READY")) {
            assertThat(moveOrder(kitchen, orderId, step).status()).isEqualTo(200);
        }
        assertThat(moveOrder(waiter, orderId, "SERVED").status()).isEqualTo(200);
    }

    private String sessionOf(String diner) {
        return api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();
    }

    private UUID me(String diner) {
        for (JsonNode d : api.get("/api/v1/diner/bill", diner).body().get("diners")) {
            if (d.get("me").asBoolean()) {
                return UUID.fromString(d.get("id").asString());
            }
        }
        throw new AssertionError("no 'me' diner");
    }

    private static List<Long> amounts(JsonNode bill) {
        List<Long> out = new java.util.ArrayList<>();
        bill.get("shares").forEach(s -> out.add(s.get("amountPaise").asLong()));
        return out;
    }

    private static long lineId(JsonNode bill, String name) {
        for (JsonNode line : bill.get("lines")) {
            if (line.get("name").asString().equals(name)) {
                return line.get("orderItemId").asLong();
            }
        }
        throw new AssertionError("no line " + name);
    }

    /** Events are relayed from the outbox asynchronously: waits for the first, then lets duplicates show up. */
    private static <T extends com.tabletap.common.events.DomainEvent> long eventsFor(RecordingEventHandler<T> recorder,
            String billId) {
        java.util.function.Supplier<Long> count = () -> recorder.received().stream()
                .filter(e -> e.payload().toString().contains(billId)).count();
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5)).until(() -> count.get() > 0);
        try {
            Thread.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return count.get();
    }
}
