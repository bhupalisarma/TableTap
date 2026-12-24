package com.tabletap.it.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

/** Saving a whole dish in one request (DR-044): all or nothing, one availability event only when it changes. */
class DishSaveTest extends ApiTestBase {

    private Staff owner;
    private UUID starters;
    private UUID mains;

    @BeforeEach
    void setUpMenu() {
        owner = signUpOwner();
        starters = createCategory(owner, "Starters");
        mains = createCategory(owner, "Mains");
    }

    @AfterEach
    void dropFailureTrigger() {
        jdbc.execute("drop trigger if exists dish_save_test_fail on catalog.outbox_events");
        jdbc.execute("drop function if exists catalog.dish_save_test_fail()");
    }

    private Map<String, Object> form(UUID categoryId, String name, long pricePaise, boolean available) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", categoryId.toString());
        body.put("name", name);
        body.put("description", "Charred, with mint chutney");
        body.put("pricePaise", pricePaise);
        body.put("available", available);
        return body;
    }

    private TestApi.Response save(UUID itemId, Map<String, Object> body, String token) {
        return api.put("/api/v1/menu/items/" + itemId + "/full", body, token);
    }

    private JsonNode item(UUID itemId) {
        return api.get("/api/v1/menu/items/" + itemId, owner.accessToken()).body();
    }

    /** Availability events in catalog's outbox for this item, in order: written in the same transaction. */
    private List<Map<String, Object>> availabilityEvents(UUID itemId) {
        return jdbc.queryForList("""
                select envelope -> 'payload' ->> 'available' as available, envelope -> 'payload' ->> 'reason' as reason
                from catalog.outbox_events
                where event_type = 'ItemAvailabilityChanged' and envelope -> 'payload' ->> 'itemId' = ?
                order by id""", itemId.toString());
    }

    @Test
    void savesDetailsTypeAvailabilityAndStockTogether() {
        UUID item = createItem(owner, starters, "Paneer tikka", 24_000, 18);
        Map<String, Object> body = form(mains, "Paneer tikka platter", 32_000, false);
        body.put("veg", true);
        body.put("position", 3);
        body.put("updateStock", true);
        body.put("stock", 6);

        TestApi.Response saved = save(item, body, owner.accessToken());

        assertThat(saved.status()).as(saved.body().toString()).isEqualTo(200);
        JsonNode stored = item(item);
        assertThat(stored.get("categoryId").asString()).isEqualTo(mains.toString());
        assertThat(stored.get("name").asString()).isEqualTo("Paneer tikka platter");
        assertThat(stored.get("description").asString()).isEqualTo("Charred, with mint chutney");
        assertThat(stored.get("pricePaise").asLong()).isEqualTo(32_000);
        assertThat(stored.get("position").asInt()).isEqualTo(3);
        assertThat(stored.get("veg").asBoolean()).isTrue();
        assertThat(stored.get("available").asBoolean()).isFalse();
        assertThat(stored.get("stock").asInt()).isEqualTo(6);
        assertThat(stored.get("orderable").asBoolean()).isFalse();
    }

    @Test
    void stockIsLeftAsItIsUnlessUpdateStockIsSentAndNullStopsTrackingIt() {
        UUID item = createItem(owner, starters, "Dahi puri", 16_000, 6);

        save(item, form(starters, "Dahi puri", 17_000, true), owner.accessToken());
        assertThat(item(item).get("stock").asInt()).as("kept: reservations made while the form was open survive")
                .isEqualTo(6);

        Map<String, Object> stopTracking = form(starters, "Dahi puri", 17_000, true);
        stopTracking.put("updateStock", true);
        stopTracking.put("stock", null);
        save(item, stopTracking, owner.accessToken());
        assertThat(item(item).get("stock").isNull()).isTrue();

        Map<String, Object> stockWithoutFlag = form(starters, "Dahi puri", 17_000, true);
        stockWithoutFlag.put("stock", 3);
        assertThat(save(item, stockWithoutFlag, owner.accessToken()).error()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void theTypeCanBeClearedAndVegWithClearVegIsRefused() {
        UUID item = createItem(owner, starters, "Hara bhara kebab", 21_000, null);
        Map<String, Object> veg = form(starters, "Hara bhara kebab", 21_000, true);
        veg.put("veg", true);
        assertThat(save(item, veg, owner.accessToken()).body().get("veg").asBoolean()).isTrue();

        Map<String, Object> keep = form(starters, "Hara bhara kebab", 21_000, true);
        assertThat(save(item, keep, owner.accessToken()).body().get("veg").asBoolean()).as("absent: unchanged").isTrue();

        Map<String, Object> clear = form(starters, "Hara bhara kebab", 21_000, true);
        clear.put("clearVeg", true);
        assertThat(save(item, clear, owner.accessToken()).body().get("veg").isNull()).as("cleared").isTrue();

        Map<String, Object> both = form(starters, "Changed name", 1, false);
        both.put("veg", true);
        both.put("clearVeg", true);
        assertThat(save(item, both, owner.accessToken()).error()).isEqualTo("VALIDATION_FAILED");
        assertThat(item(item).get("name").asString()).isEqualTo("Hara bhara kebab");
    }

    @Test
    void aFailurePartWayThroughSavesNothing() {
        UUID item = createItem(owner, starters, "Chicken 65", 28_000, 10);
        // A failure at the last step: writing the availability event, after the details, the switch and the
        // stock have been written in the transaction.
        jdbc.execute("""
                create function catalog.dish_save_test_fail() returns trigger language plpgsql as $$
                begin
                  if new.envelope -> 'payload' ->> 'itemId' = '%s' then
                    raise exception 'dish save test: failing the last step';
                  end if;
                  return new;
                end $$""".formatted(item));
        jdbc.execute("create trigger dish_save_test_fail before insert on catalog.outbox_events "
                + "for each row execute function catalog.dish_save_test_fail()");
        long versionBefore = menuVersion();
        Map<String, Object> body = form(mains, "Chicken 65 (large)", 35_000, false);
        body.put("veg", false);
        body.put("updateStock", true);
        body.put("stock", 2);

        TestApi.Response failed = save(item, body, owner.accessToken());

        assertThat(failed.status()).isEqualTo(500);
        JsonNode stored = item(item);
        assertThat(stored.get("name").asString()).isEqualTo("Chicken 65");
        assertThat(stored.get("categoryId").asString()).isEqualTo(starters.toString());
        assertThat(stored.get("pricePaise").asLong()).isEqualTo(28_000);
        assertThat(stored.get("veg").isNull()).isTrue();
        assertThat(stored.get("available").asBoolean()).isTrue();
        assertThat(stored.get("stock").asInt()).isEqualTo(10);
        assertThat(menuVersion()).as("the cached menu is not retired either").isEqualTo(versionBefore);
        assertThat(availabilityEvents(item)).isEmpty();
    }

    @Test
    void oneAvailabilityEventOnlyWhenTheDishBecomesOrderableOrNot() {
        UUID item = createItem(owner, starters, "Masala chai", 6_000, 5);

        save(item, form(starters, "Masala chai", 6_500, true), owner.accessToken()); // details only
        assertThat(availabilityEvents(item)).as("no change, no event").isEmpty();

        save(item, form(starters, "Masala chai", 6_500, false), owner.accessToken()); // switched off
        Map<String, Object> offAndRestocked = form(starters, "Masala chai", 6_500, false);
        offAndRestocked.put("updateStock", true);
        offAndRestocked.put("stock", 40);
        save(item, offAndRestocked, owner.accessToken()); // still off: not orderable before or after
        save(item, form(starters, "Masala chai", 6_500, true), owner.accessToken()); // switched on

        Map<String, Object> soldOut = form(starters, "Masala chai", 6_500, true);
        soldOut.put("updateStock", true);
        soldOut.put("stock", 0);
        save(item, soldOut, owner.accessToken());
        Map<String, Object> restocked = form(starters, "Masala chai", 6_500, true);
        restocked.put("updateStock", true);
        restocked.put("stock", 12);
        save(item, restocked, owner.accessToken());

        assertThat(availabilityEvents(item)).extracting(e -> e.get("available") + " " + e.get("reason"))
                .containsExactly("false MANUAL", "true MANUAL", "false SOLD_OUT", "true RESTOCKED");
    }

    @Test
    void anotherRestaurantsOwnerCannotSaveTheDishAndOnlyOwnersMaySave() {
        UUID item = createItem(owner, starters, "Gulab jamun", 9_000, 4);
        Staff other = signUpOwner();
        UUID otherSection = createCategory(other, "Desserts");
        Map<String, Object> body = form(otherSection, "Taken over", 1, false);
        body.put("updateStock", true);
        body.put("stock", 0);

        assertThat(save(item, body, other.accessToken()).status()).isEqualTo(404);
        Map<String, Object> intoForeignSection = form(otherSection, "Gulab jamun", 9_000, true);
        assertThat(save(item, intoForeignSection, owner.accessToken()).status())
                .as("a section of another restaurant is not found either").isEqualTo(404);
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");
        assertThat(save(item, form(starters, "Gulab jamun", 9_000, false), kitchen.accessToken()).status())
                .isEqualTo(403);
        assertThat(save(item, form(starters, "Gulab jamun", 9_000, false), null).status()).isEqualTo(401);

        JsonNode stored = item(item);
        assertThat(stored.get("name").asString()).isEqualTo("Gulab jamun");
        assertThat(stored.get("available").asBoolean()).isTrue();
        assertThat(stored.get("stock").asInt()).isEqualTo(4);
        assertThat(availabilityEvents(item)).isEmpty();
    }

    private long menuVersion() {
        return jdbc.queryForObject("select menu_version from catalog.restaurants where id = ?", Long.class,
                owner.restaurantId().value());
    }
}
