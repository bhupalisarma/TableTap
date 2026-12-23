package com.tabletap.it.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.RecordingEventHandler;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

class MenuTest extends ApiTestBase {

    @Autowired
    RecordingEventHandler<ItemAvailabilityChanged> availabilityEvents;

    private Staff owner;

    @BeforeEach
    void setUpRestaurant() {
        owner = signUpOwner();
    }

    @Test
    void dinersSeeSectionsInOrderWithOrderableFlagsAndNoStockCounts() {
        UUID mains = createCategoryAt("Mains", 2);
        UUID starters = createCategoryAt("Starters", 1);
        createCategoryAt("Desserts", 3); // empty: hidden from diners
        createItem(owner, mains, "Dal Makhani", 24_000, null);
        UUID samosa = createItem(owner, starters, "Samosa", 6_000, 0);
        String dinerToken = dinerToken();

        JsonNode menu = api.get("/api/v1/menu", dinerToken).body();

        assertThat(menu.get("restaurantName").asString()).isEqualTo("Spice Route");
        assertThat(menu.get("categories")).hasSize(2);
        assertThat(menu.get("categories").get(0).get("name").asString()).isEqualTo("Starters");
        JsonNode samosaView = menu.get("categories").get(0).get("items").get(0);
        assertThat(samosaView.get("id").asString()).isEqualTo(samosa.toString());
        assertThat(samosaView.get("pricePaise").asLong()).isEqualTo(6_000);
        assertThat(samosaView.get("available").asBoolean()).as("stock 0 = sold out").isFalse();
        assertThat(menu.toString()).doesNotContain("stock");
    }

    @Test
    void aDishTypeCanBeSetLeftAsItIsOrClearedOnUpdate() {
        UUID mains = createCategory(owner, "Mains");
        UUID dal = createItem(owner, mains, "Dal", 20_000, null);
        Map<String, Object> base = Map.of("categoryId", mains.toString(), "name", "Dal", "pricePaise", 20_000);

        assertThat(updateDish(dal, base, Map.of("veg", true)).get("veg").asBoolean()).as("set").isTrue();
        assertThat(updateDish(dal, base, Map.of()).get("veg").asBoolean()).as("absent: unchanged").isTrue();
        java.util.HashMap<String, Object> explicitNull = new java.util.HashMap<>();
        explicitNull.put("veg", null);
        assertThat(updateDish(dal, base, explicitNull).get("veg").asBoolean()).as("null: unchanged, as before")
                .isTrue();
        assertThat(updateDish(dal, base, Map.of("clearVeg", false)).get("veg").asBoolean())
                .as("clearVeg false: unchanged").isTrue();
        assertThat(updateDish(dal, base, Map.of("clearVeg", true)).get("veg").isNull()).as("cleared").isTrue();
        assertThat(api.get("/api/v1/menu", owner.accessToken()).body().get("categories").get(0).get("items").get(0)
                .get("veg").isNull()).as("the menu shows it as not stated").isTrue();
        assertThat(updateDish(dal, base, Map.of("veg", false)).get("veg").asBoolean()).as("set again").isFalse();

        TestApi.Response both = api.put("/api/v1/menu/items/" + dal, with(base, Map.of("veg", true, "clearVeg", true)),
                owner.accessToken());
        assertThat(both.status()).isEqualTo(400);
        assertThat(both.error()).isEqualTo("VALIDATION_FAILED");
        assertThat(updateDish(dal, base, Map.of()).get("veg").asBoolean()).as("a refused update changes nothing")
                .isFalse();
    }

    private JsonNode updateDish(UUID item, Map<String, Object> base, Map<String, Object> extra) {
        TestApi.Response updated = api.put("/api/v1/menu/items/" + item, with(base, extra), owner.accessToken());
        assertThat(updated.status()).as(updated.body().toString()).isEqualTo(200);
        return updated.body();
    }

    private static Map<String, Object> with(Map<String, Object> base, Map<String, Object> extra) {
        java.util.HashMap<String, Object> body = new java.util.HashMap<>(base);
        body.putAll(extra);
        return body;
    }

    @Test
    void theMenuIsCachedAndEveryChangeIsVisibleImmediately() {
        UUID mains = createCategory(owner, "Mains");
        UUID dal = createItem(owner, mains, "Dal", 20_000, null);
        assertThat(firstItem().get("name").asString()).isEqualTo("Dal");

        // Changed behind the application's back (no version bump): the cached menu is still served...
        jdbc.update("update catalog.menu_items set name = 'Changed directly' where id = ?", dal);
        assertThat(firstItem().get("name").asString()).as("served from cache").isEqualTo("Dal");

        // ...while a change through the API retires the cached version at once.
        api.put("/api/v1/menu/items/" + dal, Map.of("categoryId", mains.toString(), "name", "Dal Tadka",
                "pricePaise", 22_000), owner.accessToken());
        assertThat(firstItem().get("name").asString()).isEqualTo("Dal Tadka");
        assertThat(firstItem().get("pricePaise").asLong()).isEqualTo(22_000);

        api.put("/api/v1/menu/items/" + dal + "/availability", Map.of("available", false), owner.accessToken());
        assertThat(firstItem().get("available").asBoolean()).isFalse();

        api.put("/api/v1/restaurant", Map.of("name", "Spice Route Express"), owner.accessToken());
        assertThat(api.get("/api/v1/menu", owner.accessToken()).text("restaurantName")).isEqualTo("Spice Route Express");
    }

    @Test
    void switchingAnItemOffAndOnPublishesAvailabilityEvents() {
        UUID item = createItem(owner, createCategory(owner, "Drinks"), "Lassi", 8_000, null);

        TestApi.Response off = api.put("/api/v1/menu/items/" + item + "/availability", Map.of("available", false),
                owner.accessToken());
        assertThat(off.body().get("orderable").asBoolean()).isFalse();
        api.put("/api/v1/menu/items/" + item + "/availability", Map.of("available", false), owner.accessToken());
        api.put("/api/v1/menu/items/" + item + "/availability", Map.of("available", true), owner.accessToken());

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(availabilityOf(item))
                .extracting(ItemAvailabilityChanged::available, ItemAvailabilityChanged::reason)
                .as("no event for a no-op change")
                .containsExactlyInAnyOrder(tuple(false, ItemAvailabilityChanged.Reason.MANUAL),
                        tuple(true, ItemAvailabilityChanged.Reason.MANUAL)));
    }

    @Test
    void stockLevelsDriveAvailability() {
        UUID item = createItem(owner, createCategory(owner, "Specials"), "Biryani", 30_000, 2);

        TestApi.Response down = api.post("/api/v1/menu/items/" + item + "/stock/adjust", Map.of("delta", -2),
                owner.accessToken());
        assertThat(down.body().get("stock").asInt()).isZero();
        assertThat(down.body().get("orderable").asBoolean()).isFalse();

        TestApi.Response tooFar = api.post("/api/v1/menu/items/" + item + "/stock/adjust", Map.of("delta", -1),
                owner.accessToken());
        assertThat(tooFar.error()).isEqualTo("STOCK_WOULD_GO_NEGATIVE");

        TestApi.Response restocked = api.put("/api/v1/menu/items/" + item + "/stock", Map.of("stock", 10),
                owner.accessToken());
        assertThat(restocked.body().get("orderable").asBoolean()).isTrue();

        TestApi.Response untracked = api.delete("/api/v1/menu/items/" + item + "/stock", owner.accessToken());
        assertThat(untracked.body().get("stock").isNull()).isTrue();
        assertThat(api.post("/api/v1/menu/items/" + item + "/stock/adjust", Map.of("delta", 5), owner.accessToken())
                .error()).isEqualTo("STOCK_NOT_TRACKED");

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(availabilityOf(item))
                .extracting(ItemAvailabilityChanged::reason)
                .containsExactlyInAnyOrder(ItemAvailabilityChanged.Reason.SOLD_OUT, ItemAvailabilityChanged.Reason.RESTOCKED));
    }

    @Test
    void editingDetailsNeverTouchesStock() {
        UUID mains = createCategory(owner, "Mains");
        UUID item = createItem(owner, mains, "Thali", 25_000, 7);

        TestApi.Response edited = api.put("/api/v1/menu/items/" + item, Map.of("categoryId", mains.toString(),
                "name", "Veg Thali", "pricePaise", 26_000, "stock", 999, "available", false), owner.accessToken());

        assertThat(edited.body().get("stock").asInt()).isEqualTo(7);
        assertThat(edited.body().get("available").asBoolean()).isTrue();
    }

    @Test
    void namesAreUniquePerRestaurantAndValuesAreValidated() {
        UUID mains = createCategory(owner, "Mains");
        createItem(owner, mains, "Naan", 4_000, null);

        assertThat(api.post("/api/v1/menu/categories", Map.of("name", "MAINS"), owner.accessToken()).error())
                .isEqualTo("CATEGORY_NAME_TAKEN");
        assertThat(api.post("/api/v1/menu/items", Map.of("categoryId", mains.toString(), "name", "naan",
                "pricePaise", 4_000), owner.accessToken()).error()).isEqualTo("ITEM_NAME_TAKEN");
        assertThat(api.post("/api/v1/menu/items", Map.of("categoryId", mains.toString(), "name", "Free",
                "pricePaise", 0), owner.accessToken()).error()).isEqualTo("VALIDATION_FAILED");
        assertThat(api.post("/api/v1/menu/items", Map.of("categoryId", mains.toString(), "name", "Negative",
                "pricePaise", 100, "stock", -1), owner.accessToken()).error()).isEqualTo("VALIDATION_FAILED");
        assertThat(api.post("/api/v1/menu/items", Map.of("categoryId", UUID.randomUUID().toString(), "name", "Lost",
                "pricePaise", 100), owner.accessToken()).error()).isEqualTo("CATEGORY_NOT_FOUND");
    }

    @Test
    void onlyEmptySectionsCanBeRemovedAndRemovedItemsLeaveTheMenu() {
        UUID drinks = createCategory(owner, "Drinks");
        UUID chai = createItem(owner, drinks, "Chai", 3_000, null);

        assertThat(api.delete("/api/v1/menu/categories/" + drinks, owner.accessToken()).error())
                .isEqualTo("CATEGORY_NOT_EMPTY");
        assertThat(api.delete("/api/v1/menu/items/" + chai, owner.accessToken()).status()).isEqualTo(204);
        assertThat(api.get("/api/v1/menu/items/" + chai, owner.accessToken()).status()).isEqualTo(404);
        assertThat(api.delete("/api/v1/menu/categories/" + drinks, owner.accessToken()).status()).isEqualTo(204);
        assertThat(api.get("/api/v1/menu", owner.accessToken()).body().get("categories")).isEmpty();
        // The name is free again.
        createItem(owner, createCategory(owner, "Drinks"), "Chai", 3_500, null);
    }

    @Test
    void onlyOwnersEditTheMenuButEveryoneCanReadIt() {
        UUID mains = createCategory(owner, "Mains");
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");

        assertThat(api.get("/api/v1/menu", kitchen.accessToken()).status()).isEqualTo(200);
        assertThat(api.get("/api/v1/menu", dinerToken()).status()).isEqualTo(200);
        assertThat(api.post("/api/v1/menu/items", Map.of("categoryId", mains.toString(), "name", "X",
                "pricePaise", 100), kitchen.accessToken()).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/menu/items", kitchen.accessToken()).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/menu/items", dinerToken()).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/menu", null).status()).isEqualTo(401);
    }

    /** Event delivery is asynchronous and may interleave, so tests compare these without order. */
    private List<ItemAvailabilityChanged> availabilityOf(UUID itemId) {
        return availabilityEvents.received().stream().map(e -> e.payload()).filter(p -> p.itemId().equals(itemId))
                .toList();
    }

    private UUID createCategoryAt(String name, int position) {
        return UUID.fromString(api.post("/api/v1/menu/categories", Map.of("name", name, "position", position),
                owner.accessToken()).text("id"));
    }

    private JsonNode firstItem() {
        return api.get("/api/v1/menu", owner.accessToken()).body().get("categories").get(0).get("items").get(0);
    }

    private String dinerToken() {
        return signInDiner(createTable(owner, "T" + UUID.randomUUID().toString().substring(0, 6)).token(),
                uniqueEmail("diner"));
    }
}
