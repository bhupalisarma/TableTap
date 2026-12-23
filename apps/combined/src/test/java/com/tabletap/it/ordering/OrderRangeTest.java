package com.tabletap.it.ordering;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.MutableClock;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

/** The orders list filtered by placement time, and counts per status for a range (DR-040). */
class OrderRangeTest extends ApiTestBase {

    @Autowired
    MutableClock clock;

    private Staff owner;
    private Table table;
    private UUID dal;
    /** Three orders an hour apart, oldest first, with the times the database holds. */
    private final List<String> ids = new ArrayList<>();
    private final List<Instant> placed = new ArrayList<>();

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        table = createTable(owner, "T1");
        dal = createItem(owner, createCategory(owner, "Mains"), "Dal", 20_000, null);
        for (int i = 0; i < 3; i++) {
            if (i > 0) {
                clock.advance(Duration.ofHours(1));
            }
            String id = placeOrder(seatDiner(table), newKey(), List.of(line(dal, 1))).text("id");
            ids.add(id);
            placed.add(jdbc.queryForObject("select created_at from ordering.orders where id = ?", Timestamp.class,
                    UUID.fromString(id)).toInstant());
        }
        clock.reset(); // back to now, so the owner's 15-minute token is valid again; the orders keep their times
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void fromIsInclusiveAndToIsExclusive() {
        assertThat(list(Map.of("from", placed.get(1), "to", placed.get(2))))
                .as("from the second order up to the third").containsExactly(ids.get(1));
        assertThat(list(Map.of("from", placed.get(1).plusNanos(1000), "to", placed.get(2).plusNanos(1000))))
                .as("a microsecond later on both sides").containsExactly(ids.get(2));
        assertThat(list(Map.of("from", placed.get(0)))).as("open end").containsExactlyElementsOf(ids);
        assertThat(list(Map.of("to", placed.get(1)))).as("open start").containsExactly(ids.get(0));
        assertThat(list(Map.of())).as("no range: all, as before").containsExactlyElementsOf(ids);
    }

    @Test
    void theRangeCombinesWithTheStatusFilter() {
        moveOrder(owner, ids.get(1), "ACCEPTED");
        moveOrder(owner, ids.get(2), "ACCEPTED");

        assertThat(list(Map.of("status", "ACCEPTED", "to", placed.get(2)))).containsExactly(ids.get(1));
        assertThat(list(Map.of("status", "PLACED", "from", placed.get(1)))).isEmpty();
    }

    @Test
    void countsPerStatusMatchTheRange() {
        moveOrder(owner, ids.get(0), "ACCEPTED");
        moveOrder(owner, ids.get(1), "REJECTED");

        JsonNode all = counts(Map.of());
        assertThat(all.get("total").asLong()).isEqualTo(3);
        assertThat(all.get("byStatus").get("PLACED").asLong()).isEqualTo(1);
        assertThat(all.get("byStatus").get("ACCEPTED").asLong()).isEqualTo(1);
        assertThat(all.get("byStatus").get("REJECTED").asLong()).isEqualTo(1);
        assertThat(all.get("byStatus").get("SERVED").asLong()).as("every status is listed").isZero();
        assertThat(all.get("byStatus").size()).isEqualTo(7);

        JsonNode later = counts(Map.of("from", placed.get(1), "to", placed.get(2)));
        assertThat(later.get("total").asLong()).isEqualTo(1);
        assertThat(later.get("byStatus").get("REJECTED").asLong()).isEqualTo(1);
        assertThat(later.get("byStatus").get("ACCEPTED").asLong()).isZero();
        assertThat(later.get("from").asString()).isNotEmpty();

        for (String status : List.of("PLACED", "ACCEPTED", "REJECTED")) {
            assertThat((long) list(Map.of("status", status)).size()).as("the list agrees for " + status)
                    .isEqualTo(all.get("byStatus").get(status).asLong());
        }
    }

    @Test
    void anEmptyOrBackwardRangeIsRefused() {
        for (String path : List.of("/api/v1/orders", "/api/v1/orders/counts")) {
            TestApi.Response same = api.get(path + "?from=" + placed.get(1) + "&to=" + placed.get(1),
                    owner.accessToken());
            TestApi.Response backward = api.get(path + "?from=" + placed.get(2) + "&to=" + placed.get(1),
                    owner.accessToken());
            TestApi.Response notAnInstant = api.get(path + "?from=yesterday", owner.accessToken());

            assertThat(same.status()).as(path).isEqualTo(400);
            assertThat(same.error()).isEqualTo("VALIDATION_FAILED");
            assertThat(backward.status()).as(path).isEqualTo(400);
            assertThat(notAnInstant.status()).as(path).isEqualTo(400);
        }
    }

    @Test
    void anotherRestaurantSeesAndCountsNoneOfThem() {
        Staff other = signUpOwner();
        Table theirTable = createTable(other, "T1");
        UUID theirDish = createItem(other, createCategory(other, "Mains"), "Rice", 10_000, null);
        placeOrder(seatDiner(theirTable), newKey(), List.of(line(theirDish, 1)));

        JsonNode theirs = api.get("/api/v1/orders?from=" + placed.get(0), other.accessToken()).body();
        assertThat(theirs.get("items")).hasSize(1);
        assertThat(theirs.get("items").get(0).get("id").asString()).isNotIn(ids);
        assertThat(api.get("/api/v1/orders/counts", other.accessToken()).body().get("total").asLong()).isEqualTo(1);
        assertThat(counts(Map.of()).get("total").asLong()).as("and ours are unaffected").isEqualTo(3);
    }

    @Test
    void kitchenAndWaiterMayCountButDinersMayNot() {
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");
        Staff waiter = inviteAndAccept(owner, "WAITER");

        assertThat(api.get("/api/v1/orders/counts", kitchen.accessToken()).status()).isEqualTo(200);
        assertThat(api.get("/api/v1/orders/counts", waiter.accessToken()).status()).isEqualTo(200);
        assertThat(api.get("/api/v1/orders/counts", seatDiner(table)).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/orders/counts", null).status()).isEqualTo(401);
    }

    private List<String> list(Map<String, Object> params) {
        TestApi.Response response = api.get("/api/v1/orders" + query(params), owner.accessToken());
        assertThat(response.status()).as(response.body().toString()).isEqualTo(200);
        List<String> out = new ArrayList<>();
        response.body().get("items").forEach(o -> out.add(o.get("id").asString()));
        return out;
    }

    private JsonNode counts(Map<String, Object> params) {
        TestApi.Response response = api.get("/api/v1/orders/counts" + query(params), owner.accessToken());
        assertThat(response.status()).as(response.body().toString()).isEqualTo(200);
        return response.body();
    }

    private static String query(Map<String, Object> params) {
        StringBuilder out = new StringBuilder();
        params.forEach((k, v) -> out.append(out.isEmpty() ? "?" : "&").append(k).append('=').append(v));
        return out.toString();
    }
}
