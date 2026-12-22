package com.tabletap.it.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.ReservationResult;
import com.tabletap.catalog.api.ReservationResult.Reason;
import com.tabletap.catalog.api.ReservationResult.Rejected;
import com.tabletap.catalog.api.ReservationResult.Reserved;
import com.tabletap.catalog.api.StockReservations;
import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.Concurrently;
import com.tabletap.it.support.RecordingEventHandler;

/**
 * The catalog side of order placement (ordering calls it from Phase 3). Exercised through the public
 * {@link StockReservations} contract against real PostgreSQL.
 */
class StockReservationsTest extends ApiTestBase {

    @Autowired
    StockReservations reservations;

    @Autowired
    RecordingEventHandler<ItemAvailabilityChanged> availabilityEvents;

    private Staff owner;
    private UUID category;

    @BeforeEach
    void setUpMenu() {
        owner = signUpOwner();
        category = createCategory(owner, "Mains");
    }

    @Test
    void reservesAndReturnsTheNamesAndPricesToCharge() {
        UUID dal = createItem(owner, category, "Dal", 20_000, null);
        UUID biryani = createItem(owner, category, "Biryani", 30_000, 5);

        ReservationResult result = reservations.reserve(owner.restaurantId(), UUID.randomUUID(),
                List.of(new ReservationLine(dal, 2), new ReservationLine(biryani, 1), new ReservationLine(biryani, 1)));

        assertThat(result).isInstanceOfSatisfying(Reserved.class, r -> assertThat(r.lines())
                .extracting(l -> l.name() + "x" + l.quantity() + "@" + l.unitPricePaise())
                .containsExactlyInAnyOrder("Dalx2@20000", "Biryanix2@30000"));
        assertThat(stock(biryani)).isEqualTo(3);
        assertThat(stock(dal)).as("untracked stays untracked").isNull();
    }

    @Test
    void manyParallelOrdersNeverOversell() throws Exception {
        UUID item = createItem(owner, category, "Last Few Kebabs", 25_000, 10);

        List<ReservationResult> results = Concurrently.run(40, () -> reservations.reserve(owner.restaurantId(),
                UUID.randomUUID(), List.of(new ReservationLine(item, 1))));

        assertThat(results).filteredOn(Reserved.class::isInstance).hasSize(10);
        assertThat(results).filteredOn(Rejected.class::isInstance).hasSize(30)
                .allSatisfy(r -> assertThat(((Rejected) r).reason()).isEqualTo(Reason.INSUFFICIENT_STOCK));
        assertThat(stock(item)).isZero();
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(availability(item))
                .containsExactly(ItemAvailabilityChanged.Reason.SOLD_OUT));
    }

    @Test
    void anOrderIsAllOrNothing() {
        UUID plenty = createItem(owner, category, "Naan", 4_000, 5);
        UUID none = createItem(owner, category, "Kulfi", 9_000, 1);
        reservations.reserve(owner.restaurantId(), UUID.randomUUID(), List.of(new ReservationLine(none, 1)));

        ReservationResult result = reservations.reserve(owner.restaurantId(), UUID.randomUUID(),
                List.of(new ReservationLine(plenty, 2), new ReservationLine(none, 1)));

        assertThat(result).isEqualTo(new Rejected(Reason.INSUFFICIENT_STOCK, List.of(none)));
        assertThat(stock(plenty)).as("nothing taken from the other line").isEqualTo(5);
    }

    @Test
    void retriesWithTheSameIdReserveOnceEvenInParallel() throws Exception {
        UUID item = createItem(owner, category, "Thali", 25_000, 10);
        UUID reservationId = UUID.randomUUID();

        List<ReservationResult> results = Concurrently.run(8, () -> reservations.reserve(owner.restaurantId(),
                reservationId, List.of(new ReservationLine(item, 3))));

        assertThat(results).allSatisfy(r -> assertThat(r).isInstanceOf(Reserved.class));
        assertThat(results.stream().distinct()).hasSize(1);
        assertThat(stock(item)).isEqualTo(7);
    }

    @Test
    void releasePutsStockBackOnceAndRestocksASoldOutItem() {
        UUID item = createItem(owner, category, "Special", 40_000, 2);
        UUID reservationId = UUID.randomUUID();
        reservations.reserve(owner.restaurantId(), reservationId, List.of(new ReservationLine(item, 2)));
        assertThat(menuSaysOrderable(item)).isFalse();

        assertThat(reservations.release(owner.restaurantId(), reservationId)).isTrue();
        assertThat(reservations.release(owner.restaurantId(), reservationId)).isFalse();

        assertThat(stock(item)).isEqualTo(2);
        assertThat(menuSaysOrderable(item)).isTrue();
        assertThat(reservations.reserve(owner.restaurantId(), reservationId, List.of(new ReservationLine(item, 1))))
                .isEqualTo(new Rejected(Reason.ALREADY_RELEASED, List.of()));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(availability(item))
                .containsExactlyInAnyOrder(ItemAvailabilityChanged.Reason.SOLD_OUT, ItemAvailabilityChanged.Reason.RESTOCKED));
    }

    @Test
    void itemsThatAreOffRemovedOrUnknownAreRejected() {
        UUID off = createItem(owner, category, "Off", 1_000, null);
        UUID removed = createItem(owner, category, "Removed", 1_000, null);
        api.put("/api/v1/menu/items/" + off + "/availability", Map.of("available", false), owner.accessToken());
        api.delete("/api/v1/menu/items/" + removed, owner.accessToken());
        UUID unknown = UUID.randomUUID();

        ReservationResult result = reservations.reserve(owner.restaurantId(), UUID.randomUUID(),
                List.of(new ReservationLine(off, 1), new ReservationLine(removed, 1), new ReservationLine(unknown, 1)));

        assertThat(result).isInstanceOfSatisfying(Rejected.class, r -> {
            assertThat(r.reason()).isEqualTo(Reason.ITEM_UNAVAILABLE);
            assertThat(r.itemIds()).containsExactlyInAnyOrder(off, removed, unknown);
        });
    }

    @Test
    void ownerEditsDuringOrdersNeverLoseAReservation() throws Exception {
        UUID item = createItem(owner, category, "Popular", 15_000, 100);
        AtomicInteger edits = new AtomicInteger();

        List<Boolean> results = Concurrently.run(24, () -> {
            int n = edits.incrementAndGet();
            if (n % 4 == 0) { // a quarter of the threads are the owner editing the item
                api.put("/api/v1/menu/items/" + item, Map.of("categoryId", category.toString(),
                        "name", "Popular", "pricePaise", 15_000 + n), owner.accessToken());
                return false;
            }
            return reservations.reserve(owner.restaurantId(), UUID.randomUUID(),
                    List.of(new ReservationLine(item, 2))) instanceof Reserved;
        });

        long reserved = results.stream().filter(Boolean::booleanValue).count();
        assertThat(reserved).isEqualTo(18);
        assertThat(stock(item)).isEqualTo(100 - 2 * (int) reserved);
    }

    @Test
    void opposingLineOrdersDoNotDeadlock() throws Exception {
        UUID a = createItem(owner, category, "A", 1_000, 1_000);
        UUID b = createItem(owner, category, "B", 1_000, 1_000);
        AtomicInteger turn = new AtomicInteger();

        List<ReservationResult> results = Concurrently.run(20, () -> {
            List<ReservationLine> lines = turn.incrementAndGet() % 2 == 0
                    ? List.of(new ReservationLine(a, 1), new ReservationLine(b, 1))
                    : List.of(new ReservationLine(b, 1), new ReservationLine(a, 1));
            return reservations.reserve(owner.restaurantId(), UUID.randomUUID(), lines);
        });

        assertThat(results).allSatisfy(r -> assertThat(r).isInstanceOf(Reserved.class));
        assertThat(stock(a)).isEqualTo(980);
        assertThat(stock(b)).isEqualTo(980);
    }

    private Integer stock(UUID itemId) {
        return jdbc.queryForObject("select stock from catalog.menu_items where id = ?", Integer.class, itemId);
    }

    private boolean menuSaysOrderable(UUID itemId) {
        for (var section : api.get("/api/v1/menu", owner.accessToken()).body().get("categories")) {
            for (var item : section.get("items")) {
                if (item.get("id").asString().equals(itemId.toString())) {
                    return item.get("available").asBoolean();
                }
            }
        }
        throw new AssertionError("item not on the menu");
    }

    private List<ItemAvailabilityChanged.Reason> availability(UUID itemId) {
        return availabilityEvents.received().stream().map(e -> e.payload()).filter(p -> p.itemId().equals(itemId))
                .map(ItemAvailabilityChanged::reason).toList();
    }
}
