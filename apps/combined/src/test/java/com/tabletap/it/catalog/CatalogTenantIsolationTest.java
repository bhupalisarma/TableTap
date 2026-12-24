package com.tabletap.it.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.ReservationResult;
import com.tabletap.catalog.api.StockReservations;
import com.tabletap.it.support.ApiTestBase;

/** Restaurant A's staff can neither see nor change restaurant B's tables, menu or stock. */
class CatalogTenantIsolationTest extends ApiTestBase {

    @Autowired
    StockReservations reservations;

    private Staff ownerA;
    private Staff ownerB;
    private Table tableB;
    private UUID categoryB;
    private UUID itemB;

    @BeforeEach
    void setUpTwoRestaurants() {
        ownerA = signUpOwner();
        ownerB = signUpOwner();
        tableB = createTable(ownerB, "B1");
        categoryB = createCategory(ownerB, "B Mains");
        itemB = createItem(ownerB, categoryB, "B Dish", 10_000, 5);
    }

    @Test
    void tablesOfAnotherRestaurantAreInvisibleAndUntouchable() {
        String a = ownerA.accessToken();
        String path = "/api/v1/tables/" + tableB.id();

        assertThat(api.get("/api/v1/tables", a).body().toString()).doesNotContain(tableB.id().toString());
        assertThat(api.get(path, a).status()).isEqualTo(404);
        assertThat(api.put(path, Map.of("label", "Mine now"), a).status()).isEqualTo(404);
        assertThat(api.post(path + "/rotate-token", Map.of(), a).status()).isEqualTo(404);
        assertThat(api.getBytes(path + "/qr.png", a).statusCode()).isEqualTo(404);
        assertThat(api.delete(path, a).status()).isEqualTo(404);

        assertThat(api.get("/api/v1/public/tables/" + tableB.token(), null).text("tableLabel"))
                .as("B's table is unchanged").isEqualTo("B1");
    }

    @Test
    void menusOfAnotherRestaurantAreInvisibleAndUntouchable() {
        String a = ownerA.accessToken();
        String item = "/api/v1/menu/items/" + itemB;

        assertThat(api.get("/api/v1/menu", a).body().toString()).doesNotContain("B Dish");
        assertThat(api.get("/api/v1/menu/items", a).body().get("totalItems").asLong()).isZero();
        assertThat(api.get("/api/v1/menu/categories", a).body().get("totalItems").asLong()).isZero();
        assertThat(api.get(item, a).status()).isEqualTo(404);
        assertThat(api.put(item, Map.of("categoryId", categoryB.toString(), "name", "X", "pricePaise", 1), a).status())
                .isEqualTo(404);
        assertThat(api.put(item + "/full", Map.of("categoryId", categoryB.toString(), "name", "X", "pricePaise", 1,
                "available", false, "updateStock", true, "stock", 0), a).status()).isEqualTo(404);
        assertThat(api.put(item + "/availability", Map.of("available", false), a).status()).isEqualTo(404);
        assertThat(api.put(item + "/stock", Map.of("stock", 0), a).status()).isEqualTo(404);
        assertThat(api.post(item + "/stock/adjust", Map.of("delta", -5), a).status()).isEqualTo(404);
        assertThat(api.delete(item, a).status()).isEqualTo(404);
        assertThat(api.put("/api/v1/menu/categories/" + categoryB, Map.of("name", "X"), a).status()).isEqualTo(404);
        assertThat(api.delete("/api/v1/menu/categories/" + categoryB, a).status()).isEqualTo(404);

        assertThat(api.get(item, ownerB.accessToken()).body().get("stock").asInt()).as("B's item is unchanged")
                .isEqualTo(5);
    }

    @Test
    void anItemCannotBePutIntoAnotherRestaurantsCategory() {
        assertThat(api.post("/api/v1/menu/items", Map.of("categoryId", categoryB.toString(), "name", "Sneaky",
                "pricePaise", 100), ownerA.accessToken()).error()).isEqualTo("CATEGORY_NOT_FOUND");
    }

    @Test
    void aDinerSeesOnlyTheMenuOfTheRestaurantWhoseTableTheyScanned() {
        createItem(ownerA, createCategory(ownerA, "A Mains"), "A Dish", 10_000, null);
        String dinerAtB = signInDiner(tableB.token(), uniqueEmail("diner"));

        String menu = api.get("/api/v1/menu", dinerAtB).body().toString();

        assertThat(menu).contains("B Dish").doesNotContain("A Dish");
    }

    @Test
    void reservationsCannotReachAnotherRestaurantsStock() {
        UUID reservationId = UUID.randomUUID();

        assertThat(reservations.reserve(ownerA.restaurantId(), reservationId, List.of(new ReservationLine(itemB, 1))))
                .isEqualTo(new ReservationResult.Rejected(ReservationResult.Reason.ITEM_UNAVAILABLE, List.of(itemB)));

        UUID reservedByB = UUID.randomUUID();
        reservations.reserve(ownerB.restaurantId(), reservedByB, List.of(new ReservationLine(itemB, 2)));
        assertThat(reservations.release(ownerA.restaurantId(), reservedByB)).isFalse();
        assertThat(jdbc.queryForObject("select stock from catalog.menu_items where id = ?", Integer.class, itemB))
                .isEqualTo(3);
    }

    @Test
    void theRestaurantComesFromTheTokenNotTheRequest() {
        assertThat(api.get("/api/v1/tables?restaurantId=" + ownerB.restaurantId(), ownerA.accessToken()).body()
                .toString()).doesNotContain("B1");
        assertThat(api.get("/api/v1/restaurant?id=" + ownerB.restaurantId(), ownerA.accessToken()).text("id"))
                .isEqualTo(ownerA.restaurantId().toString());
    }
}
