package com.tabletap.it.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

/** The kitchen can mark items sold out and back on, and change nothing else on the menu. */
class KitchenAvailabilityTest extends ApiTestBase {

    private Staff owner;
    private Staff kitchen;
    private UUID category;
    private UUID item;

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        kitchen = inviteAndAccept(owner, "KITCHEN");
        category = createCategory(owner, "Mains");
        item = createItem(owner, category, "Paneer Tikka", 28_000, 5);
    }

    @Test
    void kitchenSwitchesAnItemOffAndBackOn() {
        TestApi.Response off = api.put("/api/v1/menu/items/" + item + "/availability", Map.of("available", false),
                kitchen.accessToken());
        assertThat(off.status()).isEqualTo(200);
        assertThat(off.body().get("orderable").asBoolean()).isFalse();
        assertThat(menuItem().get("available").asBoolean()).isFalse();

        TestApi.Response on = api.put("/api/v1/menu/items/" + item + "/availability", Map.of("available", true),
                kitchen.accessToken());
        assertThat(on.status()).isEqualTo(200);
        assertThat(menuItem().get("available").asBoolean()).isTrue();
    }

    @Test
    void kitchenCannotChangeAnythingElse() {
        String k = kitchen.accessToken();
        String path = "/api/v1/menu/items/" + item;

        assertThat(api.put(path, Map.of("categoryId", category.toString(), "name", "Cheap Tikka", "pricePaise", 1), k)
                .status()).as("details and price").isEqualTo(403);
        assertThat(api.put(path + "/stock", Map.of("stock", 99), k).status()).as("set stock").isEqualTo(403);
        assertThat(api.post(path + "/stock/adjust", Map.of("delta", 10), k).status()).as("adjust stock").isEqualTo(403);
        assertThat(api.delete(path + "/stock", k).status()).as("untrack stock").isEqualTo(403);
        assertThat(api.delete(path, k).status()).as("remove item").isEqualTo(403);
        assertThat(api.post("/api/v1/menu/items", Map.of("categoryId", category.toString(), "name", "New",
                "pricePaise", 100), k).status()).as("create item").isEqualTo(403);
        assertThat(api.post("/api/v1/menu/categories", Map.of("name", "New"), k).status()).as("create section")
                .isEqualTo(403);
        assertThat(api.put("/api/v1/menu/categories/" + category, Map.of("name", "X"), k).status()).as("edit section")
                .isEqualTo(403);
        assertThat(api.delete("/api/v1/menu/categories/" + category, k).status()).as("remove section").isEqualTo(403);

        TestApi.Response unchanged = api.get(path, owner.accessToken());
        assertThat(unchanged.text("name")).isEqualTo("Paneer Tikka");
        assertThat(unchanged.body().get("pricePaise").asLong()).isEqualTo(28_000);
        assertThat(unchanged.body().get("stock").asInt()).isEqualTo(5);
    }

    @Test
    void waitersAndDinersCannotChangeAvailability() {
        Staff waiter = inviteAndAccept(owner, "WAITER");
        String diner = signInDiner(createTable(owner, "T1").token(), uniqueEmail("diner"));

        assertThat(api.put("/api/v1/menu/items/" + item + "/availability", Map.of("available", false),
                waiter.accessToken()).status()).isEqualTo(403);
        assertThat(api.put("/api/v1/menu/items/" + item + "/availability", Map.of("available", false), diner)
                .status()).isEqualTo(403);
    }

    @Test
    void kitchenOfAnotherRestaurantCannotChangeAvailability() {
        Staff otherKitchen = inviteAndAccept(signUpOwner(), "KITCHEN");

        assertThat(api.put("/api/v1/menu/items/" + item + "/availability", Map.of("available", false),
                otherKitchen.accessToken()).status()).isEqualTo(404);
        assertThat(menuItem().get("available").asBoolean()).isTrue();
    }

    private tools.jackson.databind.JsonNode menuItem() {
        return api.get("/api/v1/menu", owner.accessToken()).body().get("categories").get(0).get("items").get(0);
    }
}
