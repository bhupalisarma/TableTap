package com.tabletap.common.persistence.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventBusUnavailableException;
import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.testsupport.EmbeddedPostgresInitializer;

import tools.jackson.databind.json.JsonMapper;

/** The outbox against real PostgreSQL: atomic with the business transaction, ordered, retried, parked. */
class OutboxRelayTest {

    private static final String SCHEMA = "outbox_test";

    private final DataSource dataSource = EmbeddedPostgresInitializer.dataSource();
    private final JdbcTemplate jdbc = new JdbcTemplate(dataSource);
    private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    private final List<EventEnvelope<? extends DomainEvent>> published = new CopyOnWriteArrayList<>();
    private final AtomicInteger failuresLeft = new AtomicInteger();
    private final AtomicInteger outagesLeft = new AtomicInteger();
    private final EventPublisher publisher = event -> {
        if (outagesLeft.getAndDecrement() > 0) {
            throw new EventBusUnavailableException("broker unreachable", new java.io.IOException("refused"));
        }
        if (failuresLeft.getAndDecrement() > 0) {
            throw new IllegalStateException("broker down");
        }
        published.add(event);
    };
    private final OutboxProperties properties = new OutboxProperties(Duration.ofMillis(100), 2, 3, Duration.ofHours(1));
    private OutboxRelay relay;
    private ModuleOutbox outbox;

    @BeforeEach
    void setUp() {
        jdbc.execute("drop schema if exists " + SCHEMA + " cascade");
        jdbc.execute("create schema " + SCHEMA);
        jdbc.execute("""
                create table outbox_test.outbox_events (
                    id bigint generated always as identity primary key, event_id uuid not null unique,
                    event_type text not null, event_version integer not null, restaurant_id uuid not null,
                    envelope jsonb not null, occurred_at timestamptz not null, published_at timestamptz,
                    attempts integer not null default 0, last_error text)""");
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        relay = new OutboxRelay(beans.getBeanProvider(ModuleOutbox.class), publisher, tx, JsonMapper.builder().build(),
                properties, Clock.systemUTC());
        outbox = relay.outboxFor(SCHEMA, jdbc);
        beans.addBean("outbox", outbox);
    }

    @AfterEach
    void tearDown() {
        relay.stop();
    }

    private EventEnvelope<RestaurantRegistered> event(String name) {
        return EventEnvelope.of(RestaurantId.of(UUID.randomUUID()), new RestaurantRegistered(name, UUID.randomUUID()),
                Clock.systemUTC());
    }

    private void appendCommitted(EventEnvelope<? extends DomainEvent> event) {
        tx.executeWithoutResult(s -> outbox.append(event));
    }

    @Test
    void refusesToAppendOutsideATransaction() {
        assertThatThrownBy(() -> outbox.append(event("x"))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void eventsOfARolledBackTransactionAreNeverPublished() {
        tx.executeWithoutResult(status -> {
            outbox.append(event("rolled back"));
            status.setRollbackOnly();
        });

        relay.relayAll();

        assertThat(published).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from outbox_test.outbox_events", Integer.class)).isZero();
    }

    @Test
    void publishesCommittedEventsInOrderAcrossBatchesAndMarksThem() {
        List<EventEnvelope<RestaurantRegistered>> events = List.of(event("a"), event("b"), event("c"), event("d"), event("e"));
        events.forEach(this::appendCommitted);

        relay.relayAll();

        assertThat(published).extracting(EventEnvelope::eventId)
                .containsExactlyElementsOf(events.stream().map(EventEnvelope::eventId).toList());
        assertThat(published.getFirst()).isEqualTo(events.getFirst());
        assertThat(jdbc.queryForObject("select count(*) from outbox_test.outbox_events where published_at is null",
                Integer.class)).isZero();
    }

    @Test
    void aFailedPublishIsRetriedLaterWithoutBreakingOrder() {
        var first = event("first");
        var second = event("second");
        appendCommitted(first);
        appendCommitted(second);
        failuresLeft.set(1);

        relay.relayAll();
        assertThat(published).isEmpty();
        assertThat(jdbc.queryForObject("select attempts from outbox_test.outbox_events where event_id = ?",
                Integer.class, first.eventId())).isEqualTo(1);

        relay.relayAll();
        assertThat(published).extracting(EventEnvelope::eventId).containsExactly(first.eventId(), second.eventId());
    }

    @Test
    void anEventThatKeepsFailingIsParkedAndNoLongerBlocks() {
        var poison = event("poison");
        var next = event("next");
        appendCommitted(poison);
        appendCommitted(next);
        failuresLeft.set(properties.maxAttempts());

        for (int i = 0; i < properties.maxAttempts() + 1; i++) {
            relay.relayAll();
        }

        assertThat(published).extracting(EventEnvelope::eventId).containsExactly(next.eventId());
        assertThat(jdbc.queryForObject("select attempts from outbox_test.outbox_events where event_id = ?",
                Integer.class, poison.eventId())).isEqualTo(properties.maxAttempts());
    }

    @Test
    void anOutageOfTheBusNeverParksEventsHoweverLongItLasts() {
        var first = event("first");
        var second = event("second");
        appendCommitted(first);
        appendCommitted(second);
        outagesLeft.set(properties.maxAttempts() * 3);

        for (int i = 0; i < properties.maxAttempts() * 3; i++) {
            relay.relayAll();
        }
        assertThat(published).isEmpty();
        assertThat(jdbc.queryForObject("select attempts from outbox_test.outbox_events where event_id = ?",
                Integer.class, first.eventId())).as("an outage spends no attempts").isZero();

        relay.relayAll();
        assertThat(published).extracting(EventEnvelope::eventId).containsExactly(first.eventId(), second.eventId());
    }

    @Test
    void aCommitWakesTheRelayWithoutWaitingForThePoll() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        OutboxRelay slowPoll = new OutboxRelay(beans.getBeanProvider(ModuleOutbox.class), publisher, tx,
                JsonMapper.builder().build(), new OutboxProperties(Duration.ofHours(1), 10, 3, Duration.ofHours(1)),
                Clock.systemUTC());
        ModuleOutbox woken = slowPoll.outboxFor(SCHEMA, jdbc);
        beans.addBean("outbox", woken);
        slowPoll.start();
        try {
            var event = event("now");
            tx.executeWithoutResult(s -> woken.append(event));

            await().atMost(Duration.ofSeconds(5)).until(() -> published.stream()
                    .anyMatch(e -> e.eventId().equals(event.eventId())));
        } finally {
            slowPoll.stop();
        }
    }

    /** A relay without idle polling (combined mode, DR-055), reading through a connection-counting data source. */
    private record IdleRelay(OutboxRelay relay, ModuleOutbox outbox, AtomicInteger connections) {
    }

    private IdleRelay idleRelay(Duration pollInterval) {
        AtomicInteger connections = new AtomicInteger();
        DataSource counting = new org.springframework.jdbc.datasource.DelegatingDataSource(dataSource) {
            @Override
            public java.sql.Connection getConnection() throws java.sql.SQLException {
                connections.incrementAndGet();
                return super.getConnection();
            }
        };
        JdbcTemplate countingJdbc = new JdbcTemplate(counting);
        TransactionTemplate countingTx = new TransactionTemplate(new DataSourceTransactionManager(counting));
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        OutboxRelay idle = new OutboxRelay(beans.getBeanProvider(ModuleOutbox.class), publisher, countingTx,
                JsonMapper.builder().build(), new OutboxProperties(pollInterval, 10, 5, Duration.ofHours(1), false),
                Clock.systemUTC());
        ModuleOutbox idleOutbox = idle.outboxFor(SCHEMA, countingJdbc);
        beans.addBean("outbox", idleOutbox);
        return new IdleRelay(idle, idleOutbox, connections);
    }

    @Test
    void withoutIdlePollingAnIdleFallbackCheckDoesNotTouchTheDatabase() {
        IdleRelay idle = idleRelay(Duration.ofHours(1));
        assertThat(idle.relay().pollIfNeeded()).as("the first check after a start always runs").isTrue();
        assertThat(idle.relay().hasWorkLeft()).isFalse();
        int before = idle.connections().get();

        for (int i = 0; i < 20; i++) {
            assertThat(idle.relay().pollIfNeeded()).isFalse();
        }

        assertThat(idle.connections()).hasValue(before);
    }

    @Test
    void anEventAppendedSinceTheLastRunMakesTheFallbackCheckRun() {
        IdleRelay idle = idleRelay(Duration.ofHours(1));
        idle.relay().pollIfNeeded();
        var event = event("appended");
        tx.executeWithoutResult(s -> idle.outbox().append(event));   // not started: no immediate relay here

        assertThat(idle.relay().pollIfNeeded()).isTrue();

        assertThat(published).extracting(EventEnvelope::eventId).contains(event.eventId());
        assertThat(idle.relay().pollIfNeeded()).as("nothing new since").isFalse();
    }

    @Test
    void anEventWhoseImmediateRelayFailedIsRetriedUntilDelivered() {
        IdleRelay idle = idleRelay(Duration.ofSeconds(5));
        idle.relay().start();
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> !idle.relay().hasWorkLeft());
            failuresLeft.set(2);   // the immediate relay and the first retry fail
            var event = event("flaky");
            tx.executeWithoutResult(s -> idle.outbox().append(event));

            await().atMost(Duration.ofSeconds(10)).until(() -> published.stream()
                    .anyMatch(e -> e.eventId().equals(event.eventId())));
            assertThat(jdbc.queryForObject("select attempts from outbox_test.outbox_events where event_id = ?",
                    Integer.class, event.eventId())).isEqualTo(2);
            await().atMost(Duration.ofSeconds(5)).until(() -> !idle.relay().hasWorkLeft());

            int settled = idle.connections().get();
            assertThat(idle.relay().pollIfNeeded()).isFalse();
            assertThat(idle.connections()).as("idle again").hasValue(settled);
        } finally {
            idle.relay().stop();
        }
    }

    @Test
    void eventsLeftByAPreviousProcessAreRelayedAtStart() {
        var leftOver = event("left over");
        appendCommitted(leftOver);   // committed by "another" relay that never ran
        IdleRelay idle = idleRelay(Duration.ofHours(1));

        idle.relay().start();
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> published.stream()
                    .anyMatch(e -> e.eventId().equals(leftOver.eventId())));
        } finally {
            idle.relay().stop();
        }
    }
}
