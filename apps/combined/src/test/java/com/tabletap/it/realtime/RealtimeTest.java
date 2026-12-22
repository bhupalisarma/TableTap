package com.tabletap.it.realtime;

import static com.tabletap.it.support.StompTestClient.next;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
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
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.ordering.OrderPlaced;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.StompTestClient;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

/** Live updates over real WebSocket connections, and who may listen to what. */
class RealtimeTest extends ApiTestBase {

    private static final long WAIT = 5_000;
    private static final long QUIET = 700;

    @Autowired
    JwtEncoder jwtEncoder;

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
        BlockingQueue<JsonNode> kitchenFeed = connect(kitchen.accessToken()).subscribe(kitchenTopic());
        BlockingQueue<JsonNode> waiterFeed = connect(waiter.accessToken()).subscribe(waitersTopic());
        BlockingQueue<JsonNode> tableFeed = connect(diner).subscribe(tableTopic(table.id()));
        settle();

        String orderId = placeOrder(diner, newKey(), List.of(line(dal, 2))).text("id");

        JsonNode placed = next(kitchenFeed, "ORDER_PLACED", WAIT);
        assertThat(placed).as("kitchen hears the new order").isNotNull();
        assertThat(placed.get("eventId").asString()).isNotBlank();
        assertThat(placed.get("data").get("orderId").asString()).isEqualTo(orderId);
        assertThat(placed.get("data").get("tableLabel").asString()).isEqualTo("T3");
        assertThat(placed.get("data").get("lines").get(0).get("name").asString()).isEqualTo("Dal");
        assertThat(next(waiterFeed, "ORDER_PLACED", WAIT)).isNotNull();
        assertThat(next(tableFeed, "ORDER_PLACED", WAIT)).isNotNull();

        moveOrder(kitchen, orderId, "ACCEPTED");
        for (BlockingQueue<JsonNode> feed : List.of(kitchenFeed, waiterFeed, tableFeed)) {
            JsonNode changed = next(feed, "ORDER_STATUS_CHANGED", WAIT);
            assertThat(changed).isNotNull();
            assertThat(changed.get("data").get("from").asString()).isEqualTo("PLACED");
            assertThat(changed.get("data").get("to").asString()).isEqualTo("ACCEPTED");
        }
    }

    @Test
    void eachTableHearsOnlyItsOwnOrders() {
        Table other = createTable(owner, "T4");
        String dinerHere = seatDiner(table);
        String dinerThere = seatDiner(other);
        BlockingQueue<JsonNode> thereFeed = connect(dinerThere).subscribe(tableTopic(other.id()));
        settle();

        placeOrder(dinerHere, newKey(), List.of(line(dal, 1)));

        assertThat(next(thereFeed, "ORDER_PLACED", QUIET)).isNull();
    }

    @Test
    void everyoneAtTheRestaurantHearsAvailabilityChanges() {
        String diner = seatDiner(table);
        BlockingQueue<JsonNode> menuFeed = connect(diner).subscribe(menuTopic(owner));
        settle();

        api.put("/api/v1/menu/items/" + dal + "/availability", Map.of("available", false), kitchen.accessToken());

        JsonNode changed = next(menuFeed, "ITEM_AVAILABILITY_CHANGED", WAIT);
        assertThat(changed).isNotNull();
        assertThat(changed.get("data").get("itemId").asString()).isEqualTo(dal.toString());
        assertThat(changed.get("data").get("available").asBoolean()).isFalse();
    }

    @Test
    void aRedeliveredEventIsPushedOnce() throws InterruptedException {
        BlockingQueue<JsonNode> feed = connect(kitchen.accessToken()).subscribe(kitchenTopic());
        settle();
        var event = EventEnvelope.of(owner.restaurantId(), new OrderPlaced(UUID.randomUUID(), UUID.randomUUID(),
                table.id(), "T3", List.of(), 0), Clock.systemUTC());

        pushOrderPlaced.handle(event);
        pushOrderPlaced.handle(event);

        assertThat(StompTestClient.drain(feed, 1_000)).hasSize(1);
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
            c.subscribe(ok[1]);
            assertThat(c.awaitRefusal(QUIET)).as(ok[1]).isNull();
        }
    }

    @Test
    void aDinerWhoseTableCodeWasRotatedCannotSubscribe() {
        String diner = seatDiner(table);
        api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), owner.accessToken());

        assertRefused(diner, tableTopic(table.id()));
    }

    @Test
    void anExpiredConnectionStopsReceiving() throws InterruptedException {
        String shortLived = mint(kitchen, Instant.now().plusSeconds(2));
        BlockingQueue<JsonNode> feed = connect(shortLived).subscribe(kitchenTopic());
        String diner = seatDiner(table);
        settle();
        placeOrder(diner, newKey(), List.of(line(dal, 1)));
        assertThat(next(feed, "ORDER_PLACED", WAIT)).as("delivered while valid").isNotNull();

        Thread.sleep(2_500);
        placeOrder(diner, newKey(), List.of(line(dal, 1)));

        assertThat(next(feed, "ORDER_PLACED", 1_500)).as("dropped after expiry").isNull();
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

    /** Subscriptions are processed asynchronously; give them a moment before triggering events. */
    private static void settle() {
        try {
            Thread.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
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
