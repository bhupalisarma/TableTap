package com.tabletap.it.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.ClassUtils;

import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.events.ordering.OrderPlaced;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.RecordingEventHandler;
import com.tabletap.it.support.TestApi;

/**
 * Combined mode leaves the database alone while the app is idle, so Neon can scale to zero, and still does all
 * its background work after activity (DR-055). Timers are shortened so the idle window covers many runs.
 */
@TestPropertySource(properties = {
        "tabletap.outbox.poll-interval=200ms",
        "tabletap.ordering.sweep-interval-ms=200",
        "tabletap.ordering.pending-takeover-after=1s",
        "tabletap.ordering.abandon-after=2s",
        "tabletap.processed-events.interval=200ms"})
@Import(IdleDatabaseTest.Instruments.class)
class IdleDatabaseTest extends ApiTestBase {

    /** Every connection taken from the app's data source, by the thread that took it. */
    static final List<String> CONNECTIONS = new CopyOnWriteArrayList<>();
    /** The event type whose next publish fails once, as a broken immediate relay would. */
    static final AtomicReference<String> FAIL_NEXT = new AtomicReference<>();

    @TestConfiguration(proxyBeanMethods = false)
    static class Instruments {

        @Bean
        static BeanPostProcessor countConnectionsAndBreakPublishing() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (bean instanceof DataSource ds && !(bean instanceof DelegatingDataSource)) {
                        return new DelegatingDataSource(ds) {
                            @Override
                            public Connection getConnection() throws SQLException {
                                CONNECTIONS.add(Thread.currentThread().getName());
                                return super.getConnection();
                            }
                        };
                    }
                    if (bean instanceof EventPublisher) {
                        return Proxy.newProxyInstance(bean.getClass().getClassLoader(),
                                ClassUtils.getAllInterfaces(bean), (proxy, method, args) -> {
                                    if (method.getName().equals("publish") && args != null && args.length == 1
                                            && args[0] instanceof com.tabletap.common.events.EventEnvelope<?> e
                                            && failNow(e.type())) {
                                        throw new IllegalStateException("immediate relay failed (test)");
                                    }
                                    try {
                                        return method.invoke(bean, args);
                                    } catch (InvocationTargetException ex) {
                                        throw ex.getCause();
                                    }
                                });
                    }
                    return bean;
                }
            };
        }
    }

    /** True once for the type set in {@link #FAIL_NEXT} (compared by value, then cleared). */
    static boolean failNow(String type) {
        String wanted = FAIL_NEXT.get();
        return wanted != null && wanted.equals(type) && FAIL_NEXT.compareAndSet(wanted, null);
    }

    @Autowired
    RecordingEventHandler<OrderPlaced> placedEvents;

    /** Waits until no connection was taken for a second, then watches a quiet window. */
    private List<String> connectionsWhileIdle(Duration window) throws InterruptedException {
        long settleBy = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (true) {
            int before = CONNECTIONS.size();
            Thread.sleep(1000);
            if (CONNECTIONS.size() == before) {
                break;
            }
            if (System.nanoTime() > settleBy) {
                StringBuilder why = new StringBuilder();
                for (String schema : List.of("identity", "catalog", "ordering")) {
                    why.append(schema).append(" recent=").append(jdbc.queryForList("select event_type, attempts, "
                            + "published_at is null as pending from " + schema + ".outbox_events where occurred_at > "
                            + "now() - interval '10 seconds' or published_at is null")).append("; ");
                }
                for (String schema : List.of("identity", "catalog", "ordering", "realtime", "notification")) {
                    why.append(schema).append(" processed=").append(jdbc.queryForList("select consumer, count(*) "
                            + "from " + schema + ".processed_events where processed_at > now() - interval '10 seconds' "
                            + "group by 1")).append("; ");
                }
                throw new AssertionError("still taking connections after 30 s, by "
                        + CONNECTIONS.subList(before, CONNECTIONS.size()).stream().distinct().toList() + ": " + why);
            }
        }
        int start = CONNECTIONS.size();
        // A hosted health check and the keep-alive ping arrive while idle: neither may touch the database.
        long end = System.nanoTime() + window.toNanos();
        while (System.nanoTime() < end) {
            assertThat(api.get("/actuator/health/readiness", null).status()).isEqualTo(200);
            assertThat(api.getBytes("/keepalive", null).statusCode()).isEqualTo(200);
            Thread.sleep(250);
        }
        return List.copyOf(CONNECTIONS.subList(start, CONNECTIONS.size()));
    }

    @Test
    void anIdleAppNeverQueriesTheDatabaseAndAfterActivityEveryJobStillDoesItsWork() throws Exception {
        // 1. Idle: 3 seconds is about 15 runs of each timer, and none may take a connection.
        assertThat(connectionsWhileIdle(Duration.ofSeconds(3))).as("connections taken while idle").isEmpty();

        // 2. Activity, with work waiting for every job.
        Staff owner = signUpOwner();
        Table table = createTable(owner, "T1");
        UUID dal = createItem(owner, createCategory(owner, "Mains"), "Dal", 20_000, 10);
        String diner = seatDiner(table);
        UUID oldRecord = UUID.randomUUID();
        jdbc.update("insert into catalog.processed_events (consumer, event_id, processed_at) "
                + "values ('idle-test', ?, now() - interval '8 days')", oldRecord);

        // An order whose immediate relay fails: the outbox's fallback must still deliver it
        FAIL_NEXT.set("OrderPlaced");
        TestApi.Response placed = placeOrder(diner, newKey(), List.of(line(dal, 1)));
        assertThat(placed.status()).isEqualTo(201);
        String orderId = placed.text("id");
        await().atMost(Duration.ofSeconds(15)).until(() -> placedEvents.received().stream()
                .anyMatch(e -> e.payload().orderId().toString().equals(orderId)));
        assertThat(FAIL_NEXT.get()).as("the failure happened").isNull();
        assertThat(jdbc.queryForObject("select attempts from ordering.outbox_events where envelope->'payload'->>'orderId' = ?",
                Integer.class, orderId)).isEqualTo(1);

        // A placement that died after reserving: the sweeper must abandon it
        Map<String, Object> reference = jdbc.queryForMap("select session_diner_id, restaurant_id, request_hash "
                + "from ordering.idempotency_keys where order_id = ?::uuid", orderId);
        Timestamp longAgo = Timestamp.from(Instant.now().minus(Duration.ofMinutes(10)));
        jdbc.update("""
                insert into ordering.idempotency_keys (session_diner_id, idempotency_key, restaurant_id, request_hash,
                    order_id, status, created_at, updated_at) values (?, 'key-idle-abandoned', ?, ?, ?, 'PENDING', ?, ?)""",
                reference.get("session_diner_id"), reference.get("restaurant_id"), reference.get("request_hash"),
                UUID.randomUUID(), longAgo, longAgo);
        await().atMost(Duration.ofSeconds(10)).until(() -> "ABANDONED".equals(jdbc.queryForObject(
                "select status from ordering.idempotency_keys where idempotency_key = 'key-idle-abandoned'", String.class)));

        // The processed-events clean-up ran after new records and removed the expired one
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "select count(*) from catalog.processed_events where event_id = ?", Integer.class, oldRecord) == 0);

        // 3. Idle again once the sweeper's watch window (2 s + two sweeps) has passed.
        assertThat(connectionsWhileIdle(Duration.ofSeconds(3))).as("connections taken while idle again").isEmpty();
    }
}
