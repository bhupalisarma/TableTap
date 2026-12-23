package com.tabletap.it.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.Concurrently;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

/** Order numbers: 1, 2, 3... per restaurant (DR-037). */
class OrderNumberTest extends ApiTestBase {

    @Autowired
    PlatformTransactionManager transactionManager;

    private Staff owner;
    private Table table;
    private UUID dal;

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        table = createTable(owner, "T1");
        dal = createItem(owner, createCategory(owner, "Mains"), "Dal", 20_000, null);
    }

    @Test
    void ordersAreNumberedInPlacementOrderAndEveryResponseCarriesTheNumber() {
        String diner = seatDiner(table);

        List<Long> numbers = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            TestApi.Response placed = placeOrder(diner, newKey(), List.of(line(dal, 1)));
            numbers.add(placed.body().get("number").asLong());
            ids.add(placed.text("id"));
        }

        assertThat(numbers).containsExactly(1L, 2L, 3L);
        assertThat(api.get("/api/v1/orders/" + ids.get(1), owner.accessToken()).body().get("number").asLong())
                .as("staff view").isEqualTo(2);
        JsonNode dinerOrders = api.get("/api/v1/diner/session", diner).body().get("orders");
        List<Long> seenByDiner = new ArrayList<>();
        dinerOrders.forEach(o -> seenByDiner.add(o.get("number").asLong()));
        assertThat(seenByDiner).as("diner view").containsExactlyInAnyOrder(1L, 2L, 3L);
        JsonNode list = api.get("/api/v1/orders", owner.accessToken()).body().get("items");
        assertThat(list.get(0).get("number").asLong()).as("staff list").isPositive();
    }

    @Test
    void eachRestaurantHasItsOwnSequence() {
        placeOrder(seatDiner(table), newKey(), List.of(line(dal, 1)));
        placeOrder(seatDiner(table), newKey(), List.of(line(dal, 1)));
        Staff other = signUpOwner();
        Table theirs = createTable(other, "T1");
        UUID theirDish = createItem(other, createCategory(other, "Mains"), "Rice", 10_000, null);

        TestApi.Response first = placeOrder(seatDiner(theirs), newKey(), List.of(line(theirDish, 1)));

        assertThat(first.body().get("number").asLong()).isEqualTo(1);
    }

    @Test
    void concurrentPlacementsGetDistinctConsecutiveNumbers() throws Exception {
        String diner = seatDiner(table);

        List<TestApi.Response> placed = Concurrently.run(12, () -> placeOrder(diner, newKey(), List.of(line(dal, 1))));

        assertThat(placed).allSatisfy(r -> assertThat(r.status()).isEqualTo(201));
        List<Long> numbers = placed.stream().map(r -> r.body().get("number").asLong()).toList();
        assertThat(numbers).doesNotHaveDuplicates().containsExactlyInAnyOrder(
                1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L);
    }

    @Test
    void aRetryWithTheSameKeyKeepsTheNumber() {
        String diner = seatDiner(table);
        String key = newKey();

        TestApi.Response first = placeOrder(diner, key, List.of(line(dal, 1)));
        TestApi.Response retry = placeOrder(diner, key, List.of(line(dal, 1)));
        TestApi.Response next = placeOrder(diner, newKey(), List.of(line(dal, 1)));

        assertThat(retry.body().get("number").asLong()).isEqualTo(first.body().get("number").asLong()).isEqualTo(1);
        assertThat(next.body().get("number").asLong()).as("the retry used no number").isEqualTo(2);
    }

    @Test
    void orderEventsCarryTheNumber() {
        String diner = seatDiner(table);
        String orderId = placeOrder(diner, newKey(), List.of(line(dal, 1))).text("id");
        moveOrder(owner, orderId, "ACCEPTED");

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(jdbc.queryForList("""
                select event_type || '=' || (envelope -> 'payload' ->> 'orderNumber') from ordering.outbox_events
                where envelope -> 'payload' ->> 'orderId' = ?""", String.class, orderId))
                .containsExactlyInAnyOrder("OrderPlaced=1", "OrderStatusChanged=1"));
    }

    @Test
    void theBackfillNumbersExistingOrdersByCreationTimePerRestaurant() throws Exception {
        String schema = "backfill_" + UUID.randomUUID().toString().replace("-", "");
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        Instant t = Instant.parse("2026-01-01T10:00:00Z");
        // Inserted out of time order, across two restaurants.
        Object[][] rows = {
            {"a3", a, t.plusSeconds(300)}, {"b1", b, t.plusSeconds(50)}, {"a1", a, t},
            {"a2", a, t.plusSeconds(100)}, {"b2", b, t.plusSeconds(400)},
        };
        String sql = new String(new ClassPathResource("db/migration/ordering/V8__order_numbers.sql")
                .getContentAsByteArray(), StandardCharsets.UTF_8);
        Map<String, UUID> ids = new java.util.HashMap<>();
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.execute("create schema " + schema);
                jdbc.execute("set local search_path to " + schema);
                jdbc.execute("create table orders (id uuid primary key, restaurant_id uuid not null, "
                        + "created_at timestamptz not null)");
                for (Object[] row : rows) {
                    UUID id = UUID.randomUUID();
                    ids.put((String) row[0], id);
                    jdbc.update("insert into orders (id, restaurant_id, created_at) values (?, ?, ?)", id, row[1],
                            Timestamp.from((Instant) row[2]));
                }
                jdbc.execute(sql);
            });

            for (String name : List.of("a1", "a2", "a3", "b1", "b2")) {
                assertThat(jdbc.queryForObject("select number from " + schema + ".orders where id = ?", Long.class,
                        ids.get(name))).as(name).isEqualTo(Long.parseLong(name.substring(1)));
            }
            assertThat(jdbc.queryForObject("select last_number from " + schema
                    + ".order_numbers where restaurant_id = ?", Long.class, a)).isEqualTo(3);
            assertThat(jdbc.queryForObject("select last_number from " + schema
                    + ".order_numbers where restaurant_id = ?", Long.class, b)).isEqualTo(2);
        } finally {
            jdbc.execute("drop schema if exists " + schema + " cascade"); // only this test's scratch schema
        }
    }
}
