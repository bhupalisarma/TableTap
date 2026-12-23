package com.tabletap.it.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.catalog.TableTokenRotated;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.Concurrently;
import com.tabletap.it.support.TestApi;

class TableSessionTest extends ApiTestBase {

    @Autowired
    private List<EventHandler<?>> handlers;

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
    void dinersAtOneTableShareItsOpenSession() {
        String first = seatDiner(table);
        String second = seatDiner(table);

        TestApi.Response a = api.get("/api/v1/diner/session", first);
        TestApi.Response b = api.get("/api/v1/diner/session", second);

        assertThat(a.body().get("session").get("id")).isEqualTo(b.body().get("session").get("id"));
        assertThat(a.body().get("session").get("diners").asInt()).isEqualTo(2);
        assertThat(a.body().get("session").get("tableLabel").asString()).isEqualTo("T1");
        assertThat(api.post("/api/v1/diner/session", Map.of(), first).body().get("session").get("id"))
                .as("joining again is harmless").isEqualTo(a.body().get("session").get("id"));
    }

    @Test
    void parallelFirstJoinsOpenExactlyOneSession() throws Exception {
        List<String> tokens = Concurrently.run(6, () -> signInDiner(table.token(), uniqueEmail("d")));
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();

        List<String> sessionIds = Concurrently.run(6, () -> api.post("/api/v1/diner/session", Map.of(),
                tokens.get(next.getAndIncrement())).body().get("session").get("id").asString());

        assertThat(sessionIds).containsOnly(sessionIds.getFirst());
        assertThat(jdbc.queryForObject("select count(*) from ordering.table_sessions where table_id = ?", Integer.class,
                table.id())).isEqualTo(1);
    }

    @Test
    void aDinerCannotOrderBeforeJoining() {
        String token = signInDiner(table.token(), uniqueEmail("d"));

        assertThat(placeOrder(token, newKey(), List.of(line(dal, 1))).error()).isEqualTo("SESSION_NOT_JOINED");
    }

    @Test
    void onceTheSessionClosesAValidTokenCanNoLongerOrderOrRejoin() {
        String diner = seatDiner(table);
        String sessionId = api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();

        TestApi.Response closed = api.post("/api/v1/table-sessions/" + sessionId + "/close", Map.of(), owner.accessToken());
        assertThat(closed.status()).isEqualTo(200);
        assertThat(closed.text("status")).isEqualTo("CLOSED");

        TestApi.Response order = placeOrder(diner, newKey(), List.of(line(dal, 1)));
        assertThat(order.status()).isEqualTo(409);
        assertThat(order.error()).isEqualTo("TABLE_SESSION_CLOSED");
        assertThat(api.post("/api/v1/diner/session", Map.of(), diner).error())
                .as("the same token cannot slip into the next party's session").isEqualTo("TABLE_SESSION_CLOSED");
        assertThat(api.get("/api/v1/diner/session", diner).body().get("session").get("status").asString())
                .as("closed sessions stay readable").isEqualTo("CLOSED");

        // Signing in again (a new token) joins a fresh session and can order.
        String again = seatDiner(table);
        assertThat(placeOrder(again, newKey(), List.of(line(dal, 1))).status()).isEqualTo(201);
        assertThat(api.get("/api/v1/diner/session", again).body().get("session").get("id").asString())
                .isNotEqualTo(sessionId);
    }

    @Test
    void rotatingTheQrTokenRevokesDinerTokensIssuedBefore() {
        String diner = seatDiner(table);
        assertThat(placeOrder(diner, newKey(), List.of(line(dal, 1))).status()).isEqualTo(201);

        TestApi.Response rotated = api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(),
                owner.accessToken());
        awaitTableChangeProcessed(table.id(), 2, false);

        TestApi.Response order = placeOrder(diner, newKey(), List.of(line(dal, 1)));
        assertThat(order.status()).isEqualTo(403);
        assertThat(order.error()).isEqualTo("TABLE_ACCESS_REVOKED");
        assertThat(api.get("/api/v1/diner/session", diner).error()).isEqualTo("TABLE_ACCESS_REVOKED");
        assertThat(api.post("/api/v1/diner/session", Map.of(), diner).error()).isEqualTo("TABLE_ACCESS_REVOKED");
        assertThat(api.get("/api/v1/menu", diner).status()).as("the token itself is still valid").isEqualTo(200);

        // Scanning the new code works, and joins the same (still open) session.
        String fresh = seatDiner(new Table(table.id(), table.label(), rotated.text("qrToken")));
        assertThat(placeOrder(fresh, newKey(), List.of(line(dal, 1))).status()).isEqualTo(201);
    }

    @Test
    void accessIsCheckedAgainstOrderingsOwnCopyOfTheTokenGeneration() {
        String diner = seatDiner(table);
        assertThat(placeOrder(diner, newKey(), List.of(line(dal, 1))).status()).isEqualTo(201);

        // As if a TableTokenRotated event had arrived, with catalog left unchanged: ordering alone decides.
        jdbc.update("""
                insert into ordering.table_token_generations (table_id, restaurant_id, token_generation, updated_at)
                values (?, ?, 2, now())""", table.id(), owner.restaurantId().value());

        assertThat(placeOrder(diner, newKey(), List.of(line(dal, 1))).error()).isEqualTo("TABLE_ACCESS_REVOKED");
        assertThat(api.get("/api/v1/diner/session", diner).error()).isEqualTo("TABLE_ACCESS_REVOKED");
    }

    @Test
    void anOlderTokenEventArrivingLateNeverRestoresAccess() {
        String diner = seatDiner(table);
        api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), owner.accessToken());
        api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), owner.accessToken());
        awaitTableChangeProcessed(table.id(), 3, false);

        // A stale generation-2 event, delivered late to ordering's real handler, must not lower the generation.
        EventHandler<?> handler = handlers.stream()
                .filter(h -> h.consumerName().equals("ordering.table-token-rotated")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        EventHandler<TableTokenRotated> rotated = (EventHandler<TableTokenRotated>) handler;
        rotated.handle(EventEnvelope.of(owner.restaurantId(),
                new TableTokenRotated(table.id(), 2, TableTokenRotated.Reason.ROTATED), Clock.systemUTC()));

        assertThat(jdbc.queryForObject("select token_generation from ordering.table_token_generations where table_id = ?",
                Long.class, table.id())).isEqualTo(3L);
        assertThat(api.get("/api/v1/diner/session", diner).error()).isEqualTo("TABLE_ACCESS_REVOKED");
    }

    @Test
    void removingTheTableRevokesItsDiners() {
        String diner = seatDiner(table);
        String sessionId = api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();
        // A table with an open session cannot be removed (DR-034): the session is closed first.
        api.post("/api/v1/table-sessions/" + sessionId + "/close", Map.of(), owner.accessToken());
        await().atMost(Duration.ofSeconds(10)).until(() -> api.delete("/api/v1/tables/" + table.id(),
                owner.accessToken()).status() == 204);
        awaitTableChangeProcessed(table.id(), 1, true);

        assertThat(api.get("/api/v1/diner/session", diner).error()).isEqualTo("TABLE_ACCESS_REVOKED");
        assertThat(placeOrder(diner, newKey(), List.of(line(dal, 1))).error()).isEqualTo("TABLE_ACCESS_REVOKED");
    }

    @Test
    void aSessionWithOrdersClosesOnlyWhenNothingIsLeftToPay() {
        String diner = seatDiner(table);
        String orderId = placeOrder(diner, newKey(), List.of(line(dal, 1))).text("id");
        String sessionId = api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();

        TestApi.Response refused = api.post("/api/v1/table-sessions/" + sessionId + "/close", Map.of(),
                owner.accessToken());
        assertThat(refused.error()).isEqualTo("SESSION_HAS_ORDERS");

        api.post("/api/v1/diner/orders/" + orderId + "/cancel", Map.of(), diner);
        assertThat(api.post("/api/v1/table-sessions/" + sessionId + "/close", Map.of(), owner.accessToken()).status())
                .isEqualTo(200);
        assertThat(api.post("/api/v1/table-sessions/" + sessionId + "/close", Map.of(), owner.accessToken()).error())
                .isEqualTo("TABLE_SESSION_CLOSED");
    }

    @Test
    void staffSeeSessionsButOnlyWaitersAndOwnersCloseThem() {
        String diner = seatDiner(table);
        String sessionId = api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");

        TestApi.Response open = api.get("/api/v1/table-sessions?status=OPEN", kitchen.accessToken());
        assertThat(open.body().get("items").get(0).get("id").asString()).isEqualTo(sessionId);
        assertThat(api.post("/api/v1/table-sessions/" + sessionId + "/close", Map.of(), kitchen.accessToken()).status())
                .isEqualTo(403);
        assertThat(api.get("/api/v1/table-sessions", diner).status()).isEqualTo(403);
    }
}
