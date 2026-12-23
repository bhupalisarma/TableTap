package com.tabletap.it.realtime;

import static com.tabletap.it.support.StompTestClient.next;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;

import com.tabletap.common.events.ordering.WaiterCalled;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.Concurrently;
import com.tabletap.it.support.StompTestClient;
import com.tabletap.it.support.TestApi;
import com.tabletap.it.support.RecordingEventHandler;

import tools.jackson.databind.JsonNode;

/** "Call waiter": the diner calls, waiters are alerted live, one waiter acknowledges, the table is told. */
class WaiterCallTest extends ApiTestBase {

    @Autowired
    RecordingEventHandler<WaiterCalled> waiterCalledEvents;

    @Autowired
    SimpleBrokerMessageHandler broker;

    private final List<StompTestClient> clients = new java.util.ArrayList<>();
    private Staff owner;
    private Staff waiter;
    private Table table;

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        waiter = inviteAndAccept(owner, "WAITER");
        table = createTable(owner, "T7");
    }

    @AfterEach
    void closeClients() {
        clients.forEach(StompTestClient::close);
    }

    @Test
    void aCallAlertsWaitersLiveAndTheAcknowledgementReachesTheTable() {
        String diner = seatDiner(table);
        BlockingQueue<JsonNode> waiterFeed = connect(waiter.accessToken())
                .subscribeAndAwait("/topic/restaurants/" + owner.restaurantId() + "/waiters", broker);
        BlockingQueue<JsonNode> tableFeed = connect(diner)
                .subscribeAndAwait("/topic/restaurants/" + owner.restaurantId() + "/tables/" + table.id(), broker);

        TestApi.Response call = api.post("/api/v1/diner/waiter-calls", Map.of("note", "  more water  "), diner);
        assertThat(call.status()).isEqualTo(201);
        assertThat(call.text("status")).isEqualTo("OPEN");
        assertThat(call.text("note")).isEqualTo("more water");
        String callId = call.text("id");

        JsonNode alert = next(waiterFeed, "WAITER_CALLED", 5_000);
        assertThat(alert).isNotNull();
        assertThat(alert.get("data").get("callId").asString()).isEqualTo(callId);
        assertThat(alert.get("data").get("tableLabel").asString()).isEqualTo("T7");

        TestApi.Response open = api.get("/api/v1/waiter-calls?status=OPEN", waiter.accessToken());
        assertThat(open.body().get("items")).hasSize(1);

        TestApi.Response ack = api.post("/api/v1/waiter-calls/" + callId + "/acknowledge", Map.of(), waiter.accessToken());
        assertThat(ack.status()).isEqualTo(200);
        assertThat(ack.text("status")).isEqualTo("ACKNOWLEDGED");
        assertThat(next(tableFeed, "WAITER_CALL_ACKNOWLEDGED", 5_000)).as("the table is told").isNotNull();
        assertThat(next(waiterFeed, "WAITER_CALL_ACKNOWLEDGED", 5_000)).as("other waiters' alerts clear").isNotNull();

        assertThat(api.post("/api/v1/waiter-calls/" + callId + "/acknowledge", Map.of(), waiter.accessToken()).error())
                .isEqualTo("WAITER_CALL_NOT_OPEN");
        assertThat(api.get("/api/v1/diner/waiter-calls/open", diner).status()).isEqualTo(204);
    }

    @Test
    void callingAgainWhileACallIsOpenDoesNotAlertAgain() {
        String diner = seatDiner(table);
        String friend = seatDiner(table);
        String first = api.post("/api/v1/diner/waiter-calls", Map.of(), diner).text("id");

        TestApi.Response again = api.post("/api/v1/diner/waiter-calls", Map.of(), friend);

        assertThat(again.status()).isEqualTo(200);
        assertThat(again.text("id")).isEqualTo(first);
        assertThat(api.get("/api/v1/diner/waiter-calls/open", friend).text("id")).isEqualTo(first);
        assertThat(waiterCalledEvents.received()).filteredOn(e -> e.payload().callId().toString().equals(first)).hasSize(1);
    }

    @Test
    void simultaneousCallsFromOneTableOpenOneCall() throws Exception {
        String diner = seatDiner(table);
        List<TestApi.Response> responses = Concurrently.run(8,
                () -> api.post("/api/v1/diner/waiter-calls", Map.of(), diner));

        assertThat(responses).extracting(TestApi.Response::status).containsOnly(200, 201);
        assertThat(responses).extracting(r -> r.text("id")).containsOnly(responses.get(0).text("id"));
        assertThat(jdbc.queryForObject("select count(*) from ordering.waiter_calls where table_id = ?", Integer.class,
                table.id())).isEqualTo(1);
    }

    @Test
    void newCallsAreRateLimitedPerTable() {
        String diner = seatDiner(table);
        for (int i = 0; i < 3; i++) {
            String id = api.post("/api/v1/diner/waiter-calls", Map.of(), diner).text("id");
            assertThat(api.post("/api/v1/waiter-calls/" + id + "/acknowledge", Map.of(), waiter.accessToken()).status())
                    .isEqualTo(200);
        }

        TestApi.Response fourth = api.post("/api/v1/diner/waiter-calls", Map.of(), diner);

        assertThat(fourth.status()).isEqualTo(429);
        assertThat(fourth.headers().firstValue("Retry-After")).isPresent();
        // another table is not affected
        String elsewhere = seatDiner(createTable(owner, "T8"));
        assertThat(api.post("/api/v1/diner/waiter-calls", Map.of(), elsewhere).status()).isEqualTo(201);
    }

    @Test
    void onlyFloorStaffSeeAndAcknowledgeCallsAndOnlyDinersCall() {
        String diner = seatDiner(table);
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");
        String id = api.post("/api/v1/diner/waiter-calls", Map.of(), diner).text("id");

        assertThat(api.get("/api/v1/waiter-calls", kitchen.accessToken()).status()).isEqualTo(403);
        assertThat(api.post("/api/v1/waiter-calls/" + id + "/acknowledge", Map.of(), kitchen.accessToken()).status())
                .isEqualTo(403);
        assertThat(api.post("/api/v1/waiter-calls/" + id + "/acknowledge", Map.of(), diner).status()).isEqualTo(403);
        assertThat(api.post("/api/v1/diner/waiter-calls", Map.of(), waiter.accessToken()).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/waiter-calls", owner.accessToken()).body().get("items")).hasSize(1);
    }

    @Test
    void anotherRestaurantCannotSeeOrAcknowledgeTheCall() {
        String diner = seatDiner(table);
        String id = api.post("/api/v1/diner/waiter-calls", Map.of(), diner).text("id");
        Staff otherOwner = signUpOwner();
        Staff otherWaiter = inviteAndAccept(otherOwner, "WAITER");

        assertThat(api.get("/api/v1/waiter-calls", otherWaiter.accessToken()).body().get("items")).isEmpty();
        assertThat(api.post("/api/v1/waiter-calls/" + id + "/acknowledge", Map.of(), otherWaiter.accessToken()).error())
                .isEqualTo("WAITER_CALL_NOT_FOUND");
        assertThat(jdbc.queryForObject("select status from ordering.waiter_calls where id = ?::uuid", String.class, id))
                .isEqualTo("OPEN");
    }

    @Test
    void closedOrRevokedTablesCannotCallAndClosingWithdrawsOpenCalls() {
        String diner = seatDiner(table);
        String id = api.post("/api/v1/diner/waiter-calls", Map.of(), diner).text("id");
        String sessionId = api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();

        assertThat(api.post("/api/v1/table-sessions/" + sessionId + "/close", Map.of(), waiter.accessToken()).status())
                .isEqualTo(200);

        assertThat(jdbc.queryForObject("select status from ordering.waiter_calls where id = ?::uuid", String.class, id))
                .isEqualTo("CANCELLED");
        assertThat(api.post("/api/v1/diner/waiter-calls", Map.of(), diner).error()).isEqualTo("TABLE_SESSION_CLOSED");

        String next = seatDiner(table);
        api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), owner.accessToken());
        awaitTableChangeProcessed(table.id(), 2, false);
        assertThat(api.post("/api/v1/diner/waiter-calls", Map.of(), next).error()).isEqualTo("TABLE_ACCESS_REVOKED");
    }

    private StompTestClient connect(String token) {
        StompTestClient c = StompTestClient.connect(port, token, json);
        clients.add(c);
        return c;
    }
}
