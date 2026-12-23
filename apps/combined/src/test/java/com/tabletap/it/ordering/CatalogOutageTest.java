package com.tabletap.it.ordering;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.MutableClock;
import com.tabletap.it.support.SwitchableStockReservations;
import com.tabletap.it.support.SwitchableStockReservations.Failure;
import com.tabletap.it.support.TestApi;
import com.tabletap.ordering.internal.order.AbandonedPlacementSweeper;

/**
 * Order placement when the catalog is remote and fails (microservices mode), imitated in-process: the
 * client gets a retryable 503, a retry with the same key finishes the same order without reserving twice,
 * and stock held by a placement nobody retries is given back.
 */
class CatalogOutageTest extends ApiTestBase {

    @Autowired
    SwitchableStockReservations stock;

    @Autowired
    MutableClock clock;

    @Autowired
    AbandonedPlacementSweeper sweeper;

    private Table table;
    private UUID thali;

    @BeforeEach
    void setUp() {
        Staff owner = signUpOwner();
        table = createTable(owner, "T1");
        thali = createItem(owner, createCategory(owner, "Mains"), "Thali", 25_000, 10);
    }

    @AfterEach
    void restore() {
        stock.reset();
        clock.reset();
    }

    @Test
    void aPlacementCutOffBeforeReservingCanBeRetriedAtOnce() {
        String diner = seatDiner(table);
        String key = newKey();
        stock.fail(Failure.RESERVE_UNREACHABLE);

        TestApi.Response failed = placeOrder(diner, key, List.of(line(thali, 2)));

        assertThat(failed.status()).isEqualTo(503);
        assertThat(failed.error()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(failed.headers().firstValue("Retry-After")).contains("2");
        assertThat(stockLeft()).isEqualTo(10);

        stock.reset();
        TestApi.Response retried = placeOrder(diner, key, List.of(line(thali, 2)));
        assertThat(retried.status()).as("no 30 s wait for the takeover").isEqualTo(201);
        assertThat(stockLeft()).isEqualTo(8);
    }

    @Test
    void aLostResponseIsRetriedWithoutReservingTwice() {
        String diner = seatDiner(table);
        String key = newKey();
        stock.fail(Failure.RESERVE_LOST_RESPONSE);

        assertThat(placeOrder(diner, key, List.of(line(thali, 3))).status()).isEqualTo(503);
        assertThat(stockLeft()).as("the catalog did reserve").isEqualTo(7);

        stock.reset();
        TestApi.Response retried = placeOrder(diner, key, List.of(line(thali, 3)));
        assertThat(retried.status()).isEqualTo(201);
        assertThat(stockLeft()).as("same order ID, same reservation").isEqualTo(7);
        assertThat(placeOrder(diner, key, List.of(line(thali, 3))).text("id")).isEqualTo(retried.text("id"));
    }

    @Test
    void stockHeldByAPlacementNobodyRetriesIsGivenBack() {
        String diner = seatDiner(table);
        String key = newKey();
        stock.fail(Failure.RESERVE_LOST_RESPONSE);
        assertThat(placeOrder(diner, key, List.of(line(thali, 4))).status()).isEqualTo(503);
        stock.reset();
        assertThat(stockLeft()).isEqualTo(6);

        clock.advance(Duration.ofMinutes(6));
        sweeper.sweepOnce();

        assertThat(stockLeft()).isEqualTo(10);
        assertThat(placeOrder(diner, key, List.of(line(thali, 4))).error()).isEqualTo("ORDER_NOT_PLACED");
    }

    @Test
    void aTableClosingMidPlacementWhileTheCatalogIsDownLeavesTheReleaseToTheSweeper() {
        String diner = seatDiner(table);
        String key = newKey();
        String session = api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();
        stock.afterReserve(() -> jdbc.update(
                "update ordering.table_sessions set status = 'CLOSED', closed_at = now() where id = ?::uuid", session));
        stock.fail(Failure.RELEASE_UNREACHABLE);

        TestApi.Response refused = placeOrder(diner, key, List.of(line(thali, 5)));

        assertThat(refused.error()).isEqualTo("TABLE_SESSION_CLOSED");
        assertThat(stockLeft()).as("could not be released yet").isEqualTo(5);
        assertThat(keyStatus(key)).as("kept for the sweeper").isEqualTo("PENDING");

        stock.reset();
        clock.advance(Duration.ofMinutes(6));
        sweeper.sweepOnce();
        assertThat(stockLeft()).isEqualTo(10);
        assertThat(keyStatus(key)).isEqualTo("ABANDONED");
    }

    private Integer stockLeft() {
        return jdbc.queryForObject("select stock from catalog.menu_items where id = ?", Integer.class, thali);
    }

    private String keyStatus(String key) {
        return jdbc.queryForObject("select status from ordering.idempotency_keys where idempotency_key = ?",
                String.class, key);
    }
}
