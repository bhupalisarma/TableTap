package com.tabletap.it.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.ordering.TableSessionClosed;
import com.tabletap.common.events.ordering.TableSessionOpened;
import com.tabletap.common.persistence.outbox.OutboxRelay;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

/** A table with an open session cannot be removed (DR-034). */
class TableRemovalTest extends ApiTestBase {

    @Autowired
    @Qualifier("catalogTableSessionOpened")
    EventHandler<TableSessionOpened> opened;

    @Autowired
    @Qualifier("catalogTableSessionClosed")
    EventHandler<TableSessionClosed> closed;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    OutboxRelay relay;

    private Staff owner;
    private Staff waiter;
    private Staff kitchen;
    private Table table;
    private UUID dal;

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
        waiter = inviteAndAccept(owner, "WAITER");
        kitchen = inviteAndAccept(owner, "KITCHEN");
        table = createTable(owner, "T1");
        dal = createItem(owner, createCategory(owner, "Mains"), "Dal", 20_000, null);
    }

    @Test
    void aTableWithAnOpenSessionCannotBeRemoved() {
        String diner = seatDiner(table);
        awaitOpenSessionsInCatalog(table.id(), 1);

        TestApi.Response removal = remove(table, owner);

        assertThat(removal.status()).isEqualTo(409);
        assertThat(removal.error()).isEqualTo("TABLE_HAS_OPEN_SESSION");
        assertThat(api.get("/api/v1/tables/" + table.id(), owner.accessToken()).status()).as("still there")
                .isEqualTo(200);
        assertThat(api.get("/api/v1/diner/session", diner).status()).as("the diners keep their table").isEqualTo(200);
    }

    @Test
    void removalIsAllowedOnceTheBillIsPaidAndTheSessionCloses() {
        String diner = seatDiner(table);
        String orderId = placeOrder(diner, newKey(), List.of(line(dal, 1))).text("id");
        awaitOpenSessionsInCatalog(table.id(), 1);
        assertThat(remove(table, owner).status()).isEqualTo(409);

        for (String step : List.of("ACCEPTED", "PREPARING", "READY")) {
            moveOrder(kitchen, orderId, step);
        }
        moveOrder(waiter, orderId, "SERVED");
        assertThat(api.post("/api/v1/table-sessions/" + sessionOf(diner) + "/bill/paid", Map.of(),
                waiter.accessToken()).status()).isEqualTo(200);
        awaitOpenSessionsInCatalog(table.id(), 0);

        assertThat(remove(table, owner).status()).isEqualTo(204);
    }

    @Test
    void removalIsAllowedOnceStaffCloseASessionWithNothingToPay() {
        String diner = seatDiner(table);
        awaitOpenSessionsInCatalog(table.id(), 1);

        assertThat(api.post("/api/v1/table-sessions/" + sessionOf(diner) + "/close", Map.of(), waiter.accessToken())
                .status()).isEqualTo(200);
        awaitOpenSessionsInCatalog(table.id(), 0);

        assertThat(remove(table, owner).status()).isEqualTo(204);
    }

    @Test
    void theQrCodeCanStillBeRotatedWithAnOpenSession() {
        seatDiner(table);
        awaitOpenSessionsInCatalog(table.id(), 1);

        assertThat(api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), owner.accessToken()).status())
                .isEqualTo(200);
    }

    @Test
    void anotherRestaurantsOwnerGetsNotFoundAndChangesNothing() {
        seatDiner(table);
        awaitOpenSessionsInCatalog(table.id(), 1);
        Staff otherOwner = signUpOwner();
        Table theirs = createTable(otherOwner, "T1");

        TestApi.Response removal = remove(table, otherOwner);

        assertThat(removal.status()).as("not 409: whether the table has a session is not revealed").isEqualTo(404);
        assertThat(removal.error()).isEqualTo("TABLE_NOT_FOUND");
        assertThat(api.get("/api/v1/tables/" + table.id(), owner.accessToken()).status()).isEqualTo(200);
        assertThat(remove(theirs, otherOwner).status()).as("A's open session does not block B's table").isEqualTo(204);
    }

    @Test
    void aSessionOpenedBeforeItsEventArrivesDoesNotBlockRemovalAndCanStillBeSettled() {
        String diner = seatDiner(table);
        String orderId = placeOrder(diner, newKey(), List.of(line(dal, 1))).text("id");
        awaitOpenSessionsInCatalog(table.id(), 1);
        // The race (DR-034): as if TableSessionOpened had not reached catalog yet when the owner removed the table.
        jdbc.update("delete from catalog.open_table_sessions where table_id = ?", table.id());

        assertThat(remove(table, owner).status()).isEqualTo(204);
        awaitTableChangeProcessed(table.id(), 0, true);

        TestApi.Response diners = api.get("/api/v1/diner/bill", diner);
        assertThat(diners.error()).as("the diners lose the table, as for any removal").isEqualTo("TABLE_ACCESS_REVOKED");
        for (String step : List.of("ACCEPTED", "PREPARING", "READY")) {
            moveOrder(kitchen, orderId, step);
        }
        moveOrder(waiter, orderId, "SERVED");
        TestApi.Response paid = api.post("/api/v1/table-sessions/" + sessionOfOrder(orderId) + "/bill/paid", Map.of(),
                waiter.accessToken());
        assertThat(paid.status()).as("staff can still settle the bill").isEqualTo(200);
        assertThat(api.get("/api/v1/table-sessions/" + sessionOfOrder(orderId), waiter.accessToken()).body()
                .get("session").get("status").asString()).isEqualTo("CLOSED");
    }

    @Test
    void sessionEventsAreAppliedOnceAndACloseIsNeverUndone() {
        UUID session = UUID.randomUUID();
        var open = EventEnvelope.of(owner.restaurantId(), new TableSessionOpened(session, table.id()), Clock.systemUTC());
        var close = EventEnvelope.of(owner.restaurantId(), new TableSessionClosed(session, table.id()), Clock.systemUTC());

        opened.handle(open);
        opened.handle(open);
        assertThat(openSessionsInCatalog(table.id())).isEqualTo(1);
        closed.handle(close);
        opened.handle(EventEnvelope.of(owner.restaurantId(), new TableSessionOpened(session, table.id()),
                Clock.systemUTC()));

        assertThat(openSessionsInCatalog(table.id())).as("an open arriving after its close changes nothing")
                .isZero();
        assertThat(remove(table, owner).status()).isEqualTo(204);
    }

    @Test
    void sessionsAlreadyOpenWhenTheEventWasIntroducedAreAnnouncedByTheMigration() throws Exception {
        // Sessions opened before Phase 6.7: ordering has them, catalog was never told. Two, so each must get
        // its own event ID.
        UUID session = UUID.randomUUID();
        Table second = createTable(owner, "T2");
        for (Object[] row : List.of(new Object[] {session, table.id()}, new Object[] {UUID.randomUUID(), second.id()})) {
            jdbc.update("""
                    insert into ordering.table_sessions (id, restaurant_id, table_id, table_label, status, opened_at)
                    values (?, ?, ?, 'T', 'OPEN', now())""", row[0], owner.restaurantId().value(), row[1]);
        }
        assertThat(openSessionsInCatalog(table.id())).isZero();

        // Run ordering's V7 migration again, as Flyway did, in ordering's schema.
        String sql = new String(new ClassPathResource("db/migration/ordering/V7__announce_open_sessions.sql")
                .getContentAsByteArray(), StandardCharsets.UTF_8);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.execute("set local search_path to ordering");
            jdbc.execute(sql);
        });
        relay.wakeUp();

        // The hand-built envelope is published and read like any other event.
        awaitOpenSessionsInCatalog(table.id(), 1);
        awaitOpenSessionsInCatalog(second.id(), 1);
        assertThat(remove(table, owner).error()).isEqualTo("TABLE_HAS_OPEN_SESSION");
        assertThat(remove(second, owner).error()).isEqualTo("TABLE_HAS_OPEN_SESSION");
        assertThat(jdbc.queryForObject("""
                select count(*) from ordering.outbox_events
                where event_type = 'TableSessionOpened' and (envelope -> 'payload' ->> 'sessionId')::uuid = ?""",
                Integer.class, session))
                .as("announced once").isEqualTo(1);
    }

    private TestApi.Response remove(Table t, Staff by) {
        return api.delete("/api/v1/tables/" + t.id(), by.accessToken());
    }

    private String sessionOf(String dinerToken) {
        return api.get("/api/v1/diner/session", dinerToken).body().get("session").get("id").asString();
    }

    /** The session of an order, read by staff (for diners who lost the table). */
    private String sessionOfOrder(String orderId) {
        return api.get("/api/v1/orders/" + orderId, waiter.accessToken()).text("sessionId");
    }

    private int openSessionsInCatalog(UUID tableId) {
        Integer count = jdbc.queryForObject(
                "select count(*) from catalog.open_table_sessions where table_id = ? and not closed", Integer.class,
                tableId);
        return count == null ? 0 : count;
    }

    private void awaitOpenSessionsInCatalog(UUID tableId, int expected) {
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20))
                .until(() -> openSessionsInCatalog(tableId) == expected);
    }
}
