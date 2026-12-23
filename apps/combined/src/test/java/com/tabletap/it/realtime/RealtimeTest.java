package com.tabletap.it.realtime;

import static com.tabletap.it.support.StompTestClient.next;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.ordering.BillSplitChanged;
import com.tabletap.common.events.ordering.OrderPlaced;
import com.tabletap.common.realtime.RealtimeBroadcaster;
import com.tabletap.common.realtime.RealtimeMessage;
import com.tabletap.common.realtime.RealtimeTopic;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.MutableClock;
import com.tabletap.it.support.StompTestClient;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

/** Live updates over real WebSocket connections, and who may listen to what. */
class RealtimeTest extends ApiTestBase {

    private static final long WAIT = 5_000;

    @Autowired
    JwtEncoder jwtEncoder;

    @Autowired
    SimpleBrokerMessageHandler broker;

    @Autowired
    MutableClock clock;

    @Autowired
    RealtimeBroadcaster broadcaster;

    @Autowired
    @Qualifier("pushBillSplitChanged")
    EventHandler<BillSplitChanged> pushBillSplitChanged;

    @Autowired
    @Qualifier("pushOrderPlaced")
    EventHandler<OrderPlaced> pushOrderPlaced;

    private final List<StompTestClient> clients = new java.util.ArrayList<>();
    private Staff owner;
    private Staff kitchen;
    private Staff waiter;
    private Table table;
    private UUID dal;

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        kitchen = inviteAndAccept(owner, "KITCHEN");
        waiter = inviteAndAccept(owner, "WAITER");
        table = createTable(owner, "T3");
        dal = createItem(owner, createCategory(owner, "Mains"), "Dal", 20_000, null);
    }

    @AfterEach
    void closeClients() {
        clients.forEach(StompTestClient::close);
    }

    @Test
    void kitchenWaitersAndTheTableSeeOrdersLive() {
        String diner = seatDiner(table);
        BlockingQueue<JsonNode> kitchenFeed = listen(kitchen.accessToken(), kitchenTopic());
        BlockingQueue<JsonNode> waiterFeed = listen(waiter.accessToken(), waitersTopic());
        BlockingQueue<JsonNode> tableFeed = listen(diner, tableTopic(table.id()));

        String orderId = placeOrder(diner, newKey(), List.of(line(dal, 2))).text("id");

        JsonNode placed = next(kitchenFeed, "ORDER_PLACED", WAIT);
        assertThat(placed).as("kitchen hears the new order").isNotNull();
        assertThat(placed.get("eventId").asString()).isNotBlank();
        assertThat(placed.get("data").get("orderId").asString()).isEqualTo(orderId);
        assertThat(placed.get("data").get("tableLabel").asString()).isEqualTo("T3");
        assertThat(placed.get("data").get("orderNumber").asLong()).as("the order's number").isEqualTo(1);
        assertThat(placed.get("data").get("lines").get(0).get("name").asString()).isEqualTo("Dal");
        assertThat(next(waiterFeed, "ORDER_PLACED", WAIT)).isNotNull();
        assertThat(next(tableFeed, "ORDER_PLACED", WAIT)).isNotNull();

        moveOrder(kitchen, orderId, "ACCEPTED");
        for (BlockingQueue<JsonNode> feed : List.of(kitchenFeed, waiterFeed, tableFeed)) {
            JsonNode changed = next(feed, "ORDER_STATUS_CHANGED", WAIT);
            assertThat(changed).isNotNull();
            assertThat(changed.get("data").get("from").asString()).isEqualTo("PLACED");
            assertThat(changed.get("data").get("to").asString()).isEqualTo("ACCEPTED");
            assertThat(changed.get("data").get("orderNumber").asLong()).isEqualTo(1);
        }
    }

    @Test
    void waitersAndTheTableHearAboutTheBill() {
        String diner = seatDiner(table);
        String orderId = placeOrder(diner, newKey(), List.of(line(dal, 1))).text("id");
        for (String step : List.of("ACCEPTED", "PREPARING", "READY")) {
            moveOrder(kitchen, orderId, step);
        }
        moveOrder(waiter, orderId, "SERVED");
        BlockingQueue<JsonNode> waiterFeed = listen(waiter.accessToken(), waitersTopic());
        BlockingQueue<JsonNode> tableFeed = listen(diner, tableTopic(table.id()));

        api.post("/api/v1/diner/bill/request", Map.of(), diner);
        JsonNode requested = next(waiterFeed, "BILL_REQUESTED", WAIT);
        assertThat(requested).isNotNull();
        assertThat(requested.get("data").get("tableLabel").asString()).isEqualTo("T3");
        assertThat(requested.get("data").get("totalPaise").asLong()).isEqualTo(20_000);

        String session = api.get("/api/v1/diner/session", diner).body().get("session").get("id").asString();
        api.post("/api/v1/table-sessions/" + session + "/bill/paid", Map.of(), waiter.accessToken());
        assertThat(next(tableFeed, "BILL_PAID", WAIT)).isNotNull();
        assertThat(next(waiterFeed, "BILL_PAID", WAIT)).isNotNull();
    }

    @Test
    void eachTableHearsOnlyItsOwnOrders() {
        Table other = createTable(owner, "T4");
        String dinerHere = seatDiner(table);
        String dinerThere = seatDiner(other);
        BlockingQueue<JsonNode> thereFeed = listen(dinerThere, tableTopic(other.id()));
        BlockingQueue<JsonNode> hereFeed = listen(dinerHere, tableTopic(table.id()));

        placeOrder(dinerHere, newKey(), List.of(line(dal, 1)));

        assertThat(next(hereFeed, "ORDER_PLACED", WAIT)).as("the event was pushed").isNotNull();
        StompTestClient.assertNothingArrives(thereFeed, m -> true, Duration.ofMillis(500));
    }

    @Test
    void everyoneAtTheRestaurantHearsAvailabilityChanges() {
        String diner = seatDiner(table);
        BlockingQueue<JsonNode> menuFeed = listen(diner, menuTopic(owner));

        api.put("/api/v1/menu/items/" + dal + "/availability", Map.of("available", false), kitchen.accessToken());

        JsonNode changed = next(menuFeed, "ITEM_AVAILABILITY_CHANGED", WAIT);
        assertThat(changed).isNotNull();
        assertThat(changed.get("data").get("itemId").asString()).isEqualTo(dal.toString());
        assertThat(changed.get("data").get("available").asBoolean()).isFalse();
    }

    @Test
    void aRedeliveredEventIsPushedOnce() {
        BlockingQueue<JsonNode> feed = listen(kitchen.accessToken(), kitchenTopic());
        var event = EventEnvelope.of(owner.restaurantId(), new OrderPlaced(UUID.randomUUID(), 1L, UUID.randomUUID(),
                table.id(), "T3", List.of(), 0), Clock.systemUTC());

        pushOrderPlaced.handle(event);
        pushOrderPlaced.handle(event);

        await().atMost(Duration.ofSeconds(5)).until(() -> feed.size() >= 1);
        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(3)).until(() -> feed.size() == 1);
    }

    @Test
    void connectionsWithoutAValidTokenAreRefused() {
        assertThat(connect(null).awaitRefusal(WAIT)).isNotNull();
        assertThat(connect("not-a-jwt").awaitRefusal(WAIT)).isNotNull();
    }

    @Test
    void subscriptionsAreLimitedByRoleTableAndRestaurant() {
        String diner = seatDiner(table);
        Table other = createTable(owner, "T9");
        Staff otherOwner = signUpOwner();

        assertRefused(diner, kitchenTopic());
        assertRefused(diner, waitersTopic());
        assertRefused(diner, tableTopic(other.id()));
        assertRefused(waiter.accessToken(), kitchenTopic());
        assertRefused(kitchen.accessToken(), waitersTopic());
        assertRefused(kitchen.accessToken(), tableTopic(table.id()));
        assertRefused(otherOwner.accessToken(), kitchenTopic());
        assertRefused(otherOwner.accessToken(), menuTopic(owner));
        assertRefused(owner.accessToken(), "/topic/restaurants/" + owner.restaurantId() + "/secrets");
        assertRefused(owner.accessToken(), "/topic/everything");

        // and the allowed ones stay connected
        for (String[] ok : new String[][] {{diner, tableTopic(table.id())}, {diner, menuTopic(owner)},
                {kitchen.accessToken(), kitchenTopic()}, {waiter.accessToken(), waitersTopic()},
                {waiter.accessToken(), tableTopic(table.id())}, {owner.accessToken(), kitchenTopic()}}) {
            StompTestClient c = connect(ok[0]);
            c.subscribeAndAwait(ok[1], broker); // fails if refused
            assertThat(c.connected()).as(ok[1]).isTrue();
        }
    }

    @Test
    void aDinerWhoseTableCodeWasRotatedCannotSubscribe() {
        String diner = seatDiner(table);
        api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), owner.accessToken());
        awaitTableChangeProcessed(table.id(), 2, false);

        assertRefused(diner, tableTopic(table.id()));
    }

    @Test
    void subscriptionsAreCheckedAgainstRealtimesOwnCopyOfTheTokenGeneration() {
        String diner = seatDiner(table);
        // As if a TableTokenRotated event had arrived, with catalog left unchanged: realtime alone decides.
        jdbc.update("""
                insert into realtime.table_token_generations (table_id, restaurant_id, token_generation, updated_at)
                values (?, ?, 2, now())""", table.id(), owner.restaurantId().value());

        assertRefused(diner, tableTopic(table.id()));
    }

    @Test
    void aDinerSubscribedBeforeARotationIsCutOffWhenTheEventIsProcessed() {
        String diner = seatDiner(table);
        String orderId = placeOrder(diner, newKey(), List.of(line(dal, 1))).text("id");
        StompTestClient dinerClient = connect(diner);
        BlockingQueue<JsonNode> dinerFeed = dinerClient.subscribeAndAwait(tableTopic(table.id()), broker);
        BlockingQueue<JsonNode> menuFeed = dinerClient.subscribe(menuTopic(owner));
        BlockingQueue<JsonNode> waiterFeed = listen(waiter.accessToken(), tableTopic(table.id()));
        BlockingQueue<JsonNode> kitchenFeed = listen(kitchen.accessToken(), kitchenTopic());

        String newCode = api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), owner.accessToken())
                .text("qrToken");
        awaitTableChangeProcessed(table.id(), 2, false);

        assertThat(dinerClient.awaitRefusal(WAIT)).as("closed once the event is processed, before any message")
                .contains("TABLE_ACCESS_REVOKED");
        await().atMost(Duration.ofSeconds(5)).alias("the server dropped the diner's subscriptions")
                .until(() -> StompTestClient.subscriberCount(broker, tableTopic(table.id())) == 1);
        moveOrder(kitchen, orderId, "ACCEPTED");
        api.put("/api/v1/menu/items/" + dal + "/availability", Map.of("available", false), owner.accessToken());
        assertThat(next(waiterFeed, "ORDER_STATUS_CHANGED", WAIT)).as("staff keep receiving").isNotNull();
        assertThat(next(kitchenFeed, "ORDER_STATUS_CHANGED", WAIT)).isNotNull();
        StompTestClient.assertNothingArrives(dinerFeed, m -> true, Duration.ofMillis(500));
        assertThat(menuFeed).as("no menu pushes either").isEmpty();

        // Signing in again with the new QR code works normally.
        String again = seatDiner(new Table(table.id(), table.label(), newCode));
        BlockingQueue<JsonNode> newFeed = listen(again, tableTopic(table.id()));
        moveOrder(kitchen, orderId, "PREPARING");
        JsonNode changed = next(newFeed, "ORDER_STATUS_CHANGED", WAIT);
        assertThat(changed).as("the new sign-in receives the table's messages").isNotNull();
        assertThat(changed.get("data").get("to").asString()).isEqualTo("PREPARING");
    }

    @Test
    void aDinerSubscribedBeforeTheTableWasRemovedIsCutOff() {
        // Signed in but not seated: the table has no open session, so it can be removed.
        String diner = signInDiner(table.token(), uniqueEmail("diner"));
        StompTestClient dinerClient = connect(diner);
        BlockingQueue<JsonNode> dinerFeed = dinerClient.subscribeAndAwait(tableTopic(table.id()), broker);
        BlockingQueue<JsonNode> ownerFeed = listen(owner.accessToken(), tableTopic(table.id()));

        assertThat(api.delete("/api/v1/tables/" + table.id(), owner.accessToken()).status()).isEqualTo(204);
        awaitTableChangeProcessed(table.id(), 0, true);

        assertThat(dinerClient.awaitRefusal(WAIT)).contains("TABLE_ACCESS_REVOKED");
        await().atMost(Duration.ofSeconds(5)).alias("only the owner is still subscribed")
                .until(() -> StompTestClient.subscriberCount(broker, tableTopic(table.id())) == 1);
        // A push for the table that arrives late still reaches staff, and not the diner.
        broadcaster.broadcast(new RealtimeMessage(RealtimeTopic.table(owner.restaurantId(), table.id()), "LATE_PUSH",
                Map.of("type", "LATE_PUSH", "data", Map.of())));
        assertThat(next(ownerFeed, "LATE_PUSH", WAIT)).as("staff keep receiving").isNotNull();
        StompTestClient.assertNothingArrives(dinerFeed, m -> true, Duration.ofMillis(500));
    }

    @Test
    void dinerConnectionsAreCheckedAgainOnEveryMessage() {
        String diner = seatDiner(table);
        String orderId = placeOrder(diner, newKey(), List.of(line(dal, 1))).text("id");
        StompTestClient dinerClient = connect(diner);
        BlockingQueue<JsonNode> dinerFeed = dinerClient.subscribeAndAwait(tableTopic(table.id()), broker);
        BlockingQueue<JsonNode> waiterFeed = listen(waiter.accessToken(), tableTopic(table.id()));
        // As if the event had been recorded but the connection not yet closed: only realtime's copy changes.
        jdbc.update("""
                insert into realtime.table_token_generations (table_id, restaurant_id, token_generation, updated_at)
                values (?, ?, 2, now())""", table.id(), owner.restaurantId().value());

        moveOrder(kitchen, orderId, "ACCEPTED");

        assertThat(next(waiterFeed, "ORDER_STATUS_CHANGED", WAIT)).as("the event was pushed").isNotNull();
        StompTestClient.assertNothingArrives(dinerFeed, m -> true, Duration.ofMillis(500));
        assertThat(dinerClient.awaitRefusal(WAIT)).as("closed at delivery").contains("TABLE_ACCESS_REVOKED");
    }

    @Test
    void aSplitChangeReachesEveryScreenAtTheTableAndNoOtherTable() {
        String asha = seatDiner(table);
        String ravi = seatDiner(table);
        Table other = createTable(owner, "T8");
        String elsewhere = seatDiner(other);
        placeOrder(asha, newKey(), List.of(line(dal, 3)));
        BlockingQueue<JsonNode> raviFeed = listen(ravi, tableTopic(table.id()));
        BlockingQueue<JsonNode> waiterFeed = listen(waiter.accessToken(), tableTopic(table.id()));
        BlockingQueue<JsonNode> otherTable = listen(elsewhere, tableTopic(other.id()));

        TestApi.Response split = api.put("/api/v1/diner/bill/split", Map.of("mode", "EQUAL", "ways", 3, "version", 0),
                asha);
        assertThat(split.status()).isEqualTo(200);

        JsonNode pushed = next(raviFeed, "BILL_SPLIT_CHANGED", WAIT);
        assertThat(pushed).as("the other diner at the table sees it without reloading").isNotNull();
        JsonNode data = pushed.get("data");
        assertThat(data.get("sessionId").asString()).isEqualTo(split.text("sessionId"));
        assertThat(data.get("splitVersion").asInt()).isEqualTo(1).isEqualTo(split.body().get("splitVersion").asInt());
        assertThat(data.get("splitMode").asString()).isEqualTo("EQUAL");
        assertThat(data.get("splitWays").asInt()).isEqualTo(3);
        assertThat(data.get("totalPaise").asLong()).isEqualTo(split.body().get("totalPaise").asLong());
        List<Long> pushedShares = new java.util.ArrayList<>();
        data.get("shares").forEach(sh -> pushedShares.add(sh.get("amountPaise").asLong()));
        List<Long> billShares = new java.util.ArrayList<>();
        split.body().get("shares").forEach(sh -> billShares.add(sh.get("amountPaise").asLong()));
        assertThat(pushedShares).as("the same shares as the bill endpoint").isEqualTo(billShares).hasSize(3);
        assertThat(data.get("sharedBy")).hasSize(1);
        assertThat(next(waiterFeed, "BILL_SPLIT_CHANGED", WAIT)).as("staff at the table see it too").isNotNull();
        StompTestClient.assertNothingArrives(otherTable, m -> true, Duration.ofMillis(500));
    }

    @Test
    void aStaleSplitWriteIsRefusedAndPublishesNothing() {
        String asha = seatDiner(table);
        String ravi = seatDiner(table);
        placeOrder(asha, newKey(), List.of(line(dal, 2)));
        assertThat(api.put("/api/v1/diner/bill/split", Map.of("mode", "EQUAL", "ways", 2, "version", 0), asha)
                .status()).isEqualTo(200);
        BlockingQueue<JsonNode> raviFeed = listen(ravi, tableTopic(table.id()));
        int eventsBefore = splitEvents();

        TestApi.Response stale = api.put("/api/v1/diner/bill/split", Map.of("mode", "EQUAL", "ways", 4, "version", 0),
                ravi);

        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.error()).isEqualTo("SPLIT_CHANGED");
        assertThat(splitEvents()).as("no event written").isEqualTo(eventsBefore);
        StompTestClient.assertNothingArrives(raviFeed, m -> "BILL_SPLIT_CHANGED".equals(m.get("type").asString()),
                Duration.ofMillis(500));
    }

    @Test
    void aRedeliveredSplitChangeIsPushedOnce() {
        String asha = seatDiner(table);
        placeOrder(asha, newKey(), List.of(line(dal, 2)));
        api.put("/api/v1/diner/bill/split", Map.of("mode", "EQUAL", "ways", 2, "version", 0), asha);
        await().atMost(Duration.ofSeconds(5)).until(() -> splitEvents() == 1);
        String envelope = jdbc.queryForObject(
                "select envelope::text from ordering.outbox_events where event_type = 'BillSplitChanged' "
                        + "and restaurant_id = ?", String.class, owner.restaurantId().value());
        EventEnvelope<BillSplitChanged> event = json.readValue(envelope,
                json.getTypeFactory().constructParametricType(EventEnvelope.class, BillSplitChanged.class));
        await().atMost(Duration.ofSeconds(5)).until(() -> processedSplitPushes(event.eventId()) == 1);
        BlockingQueue<JsonNode> feed = listen(waiter.accessToken(), tableTopic(table.id()));

        pushBillSplitChanged.handle(event);

        StompTestClient.assertNothingArrives(feed, m -> "BILL_SPLIT_CHANGED".equals(m.get("type").asString()),
                Duration.ofMillis(500));
    }

    private int splitEvents() {
        Integer count = jdbc.queryForObject("select count(*) from ordering.outbox_events "
                + "where event_type = 'BillSplitChanged' and restaurant_id = ?", Integer.class,
                owner.restaurantId().value());
        return count == null ? 0 : count;
    }

    private int processedSplitPushes(UUID eventId) {
        Integer count = jdbc.queryForObject("select count(*) from realtime.processed_events "
                + "where consumer = 'realtime.bill-split-changed' and event_id = ?", Integer.class, eventId);
        return count == null ? 0 : count;
    }

    @Test
    void anExpiredConnectionStopsReceiving() {
        BlockingQueue<JsonNode> expiring = listen(mint(kitchen, Instant.now().plusSeconds(60)), kitchenTopic());
        BlockingQueue<JsonNode> control = listen(owner.accessToken(), kitchenTopic());
        String diner = seatDiner(table);
        String first = placeOrder(diner, newKey(), List.of(line(dal, 1))).text("id");
        JsonNode delivered = next(expiring, "ORDER_PLACED", WAIT);
        assertThat(delivered).as("delivered while valid").isNotNull();
        assertThat(delivered.get("data").get("orderId").asString()).isEqualTo(first);
        assertThat(next(control, "ORDER_PLACED", WAIT)).isNotNull();

        clock.advance(Duration.ofMinutes(2)); // past the token's expiry, without waiting
        try {
            String second = placeOrder(diner, newKey(), List.of(line(dal, 1))).text("id");

            JsonNode toControl = next(control, "ORDER_PLACED", WAIT);
            assertThat(toControl).as("the event was pushed").isNotNull();
            assertThat(toControl.get("data").get("orderId").asString()).isEqualTo(second);
            StompTestClient.assertNothingArrives(expiring,
                    m -> second.equals(m.get("data").get("orderId").asString()), Duration.ofMillis(500));
        } finally {
            clock.reset();
        }
    }

    @Test
    void clientsCannotSendMessages() {
        StompTestClient c = connect(owner.accessToken());
        clientSession(c).send("/app/anything", "hi".getBytes());

        assertThat(c.awaitRefusal(WAIT)).isNotNull();
    }

    // ---- helpers ----

    private StompTestClient connect(String token) {
        StompTestClient c = StompTestClient.connect(port, token, json);
        clients.add(c);
        return c;
    }

    private void assertRefused(String token, String destination) {
        StompTestClient c = connect(token);
        assertThat(c.connected()).as("connected before subscribing").isTrue();
        c.subscribe(destination);
        assertThat(c.awaitRefusal(WAIT)).as("subscription to %s", destination).isNotNull();
    }

    /** Connects and subscribes, returning once the broker has registered the subscription. */
    private BlockingQueue<JsonNode> listen(String token, String destination) {
        return connect(token).subscribeAndAwait(destination, broker);
    }

    private String kitchenTopic() {
        return "/topic/restaurants/" + owner.restaurantId() + "/kitchen";
    }

    private String waitersTopic() {
        return "/topic/restaurants/" + owner.restaurantId() + "/waiters";
    }

    private String tableTopic(UUID tableId) {
        return "/topic/restaurants/" + owner.restaurantId() + "/tables/" + tableId;
    }

    private static String menuTopic(Staff owner) {
        return "/topic/restaurants/" + owner.restaurantId() + "/menu";
    }

    /** A real, correctly signed staff token with a chosen expiry. */
    private String mint(Staff staff, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("tabletap").audience(List.of("tabletap-api"))
                .subject(staff.userId().toString()).issuedAt(Instant.now()).expiresAt(expiresAt)
                .id(UUID.randomUUID().toString()).claim("rid", staff.restaurantId().toString())
                .claim("roles", List.of("KITCHEN")).claim("kind", "staff").build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }

    private static org.springframework.messaging.simp.stomp.StompSession clientSession(StompTestClient c) {
        try {
            var field = StompTestClient.class.getDeclaredField("session");
            field.setAccessible(true);
            return (org.springframework.messaging.simp.stomp.StompSession) field.get(c);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
