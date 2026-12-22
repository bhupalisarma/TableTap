package com.tabletap.it.ordering;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.tabletap.it.support.ApiTestBase;

/** Restaurant A's staff and diners can neither see nor change restaurant B's sessions and orders. */
class OrderingTenantIsolationTest extends ApiTestBase {

    private Staff ownerA;
    private Staff kitchenA;
    private String dinerA;
    private String orderB;
    private String sessionB;

    @BeforeEach
    void setUp() {
        ownerA = signUpOwner();
        kitchenA = inviteAndAccept(ownerA, "KITCHEN");
        dinerA = seatDiner(createTable(ownerA, "A1"));

        Staff ownerB = signUpOwner();
        UUID itemB = createItem(ownerB, createCategory(ownerB, "B"), "B Dish", 10_000, null);
        String dinerB = seatDiner(createTable(ownerB, "B1"));
        orderB = placeOrder(dinerB, newKey(), List.of(line(itemB, 1))).text("id");
        sessionB = api.get("/api/v1/diner/session", dinerB).body().get("session").get("id").asString();
    }

    @Test
    void ordersOfAnotherRestaurantAreInvisibleAndUntouchable() {
        assertThat(api.get("/api/v1/orders", ownerA.accessToken()).body().toString()).doesNotContain(orderB);
        assertThat(api.get("/api/v1/orders?sessionId=" + sessionB, ownerA.accessToken()).body().get("totalItems")
                .asLong()).isZero();
        assertThat(api.get("/api/v1/orders/" + orderB, ownerA.accessToken()).status()).isEqualTo(404);
        assertThat(moveOrder(kitchenA, orderB, "ACCEPTED").status()).isEqualTo(404);
        assertThat(moveOrder(ownerA, orderB, "CANCELLED").status()).isEqualTo(404);
        assertThat(api.post("/api/v1/diner/orders/" + orderB + "/cancel", Map.of(), dinerA).status()).isEqualTo(404);

        assertThat(jdbc.queryForObject("select status from ordering.orders where id = ?::uuid", String.class, orderB))
                .isEqualTo("PLACED");
    }

    @Test
    void sessionsOfAnotherRestaurantAreInvisibleAndUntouchable() {
        assertThat(api.get("/api/v1/table-sessions", ownerA.accessToken()).body().toString()).doesNotContain(sessionB);
        assertThat(api.get("/api/v1/table-sessions/" + sessionB, ownerA.accessToken()).status()).isEqualTo(404);
        assertThat(api.post("/api/v1/table-sessions/" + sessionB + "/close", Map.of(), ownerA.accessToken()).status())
                .isEqualTo(404);
    }

    @Test
    void aDinerOnlyEverSeesTheirOwnTable() {
        String seen = api.get("/api/v1/diner/session", dinerA).body().toString();

        assertThat(seen).doesNotContain(orderB).doesNotContain(sessionB);
    }
}
