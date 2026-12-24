package com.tabletap.platform.microservices;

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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventSubscriptions.Subscription;
import com.tabletap.common.events.EventUnroutableException;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.persistence.outbox.OutboxProperties;
import com.tabletap.common.persistence.outbox.OutboxRelay;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.testsupport.EmbeddedPostgresInitializer;

import tools.jackson.databind.json.JsonMapper;

/**
 * DR-036 against a real broker: an event published before its consumer's service has ever started still
 * arrives, and a publish that no queue receives stays in the outbox and is tried again instead of being lost.
 * Each "service" has its own connection, as separate processes would.
 */
@Tag("containers")
class LostEventsContainerTest {

    private static final String SCHEMA = "lost_events_test";

    private final JsonMapper json = JsonMapper.builder().build();
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final MicroservicesProperties.Events settings = new MicroservicesProperties.Events(
            "tabletap.test.lost." + run, 3, Duration.ofMillis(50), 2.0, Duration.ofMillis(200), 1, Duration.ofSeconds(5));
    private final String consumerName = "consumer-" + run;
    /** The system's subscriptions in this test: one consumer, of RestaurantRegistered. */
    private final List<Subscription> allSubscriptions = List.of(new Subscription(consumerName, RestaurantRegistered.class));
    private final List<CachingConnectionFactory> factories = new CopyOnWriteArrayList<>();
    private RabbitEventConsumers consumers;
    private RabbitAdmin cleanup;

    class Recording implements EventHandler<RestaurantRegistered> {
        final List<EventEnvelope<RestaurantRegistered>> received = new CopyOnWriteArrayList<>();

        @Override
        public Class<RestaurantRegistered> eventClass() {
            return RestaurantRegistered.class;
        }

        @Override
        public void handle(EventEnvelope<RestaurantRegistered> event) {
            received.add(event);
        }

        @Override
        public String consumerName() {
            return consumerName;
        }
    }

    @BeforeEach
    void setUp() {
        cleanup = new RabbitAdmin(connection());
    }

    @AfterEach
    void tearDown() {
        if (consumers != null) {
            consumers.stop();
        }
        cleanup.deleteQueue(RabbitTopology.queue(consumerName));
        cleanup.deleteQueue(RabbitTopology.deadLetterQueue(consumerName));
        cleanup.deleteExchange(settings.exchange());
        cleanup.deleteExchange(RabbitTopology.deadLetterExchange(settings.exchange()));
        factories.forEach(CachingConnectionFactory::destroy);
    }

    private CachingConnectionFactory connection() {
        CachingConnectionFactory factory = TestBrokers.rabbitConnectionFactory();
        factories.add(factory);
        return factory;
    }

    private EventEnvelope<RestaurantRegistered> event(String name) {
        return EventEnvelope.of(RestaurantId.of(UUID.randomUUID()), new RestaurantRegistered(name, UUID.randomUUID()),
                Clock.systemUTC());
    }

    /** A service starting: declares the whole system's topology, as MicroservicesModeConfiguration does. */
    private RabbitEventBus startService(CachingConnectionFactory factory, Declarables topology) {
        RabbitAdmin admin = new RabbitAdmin(factory);
        RabbitTopology.declareNow(admin, topology);
        return new RabbitEventBus(new RabbitTemplate(factory), json, settings, () -> RabbitTopology.declareNow(admin, topology));
    }

    @Test
    void anEventPublishedBeforeItsConsumersServiceHasEverStartedStillArrives() {
        // The publishing service starts first and publishes; the consuming service does not exist yet.
        RabbitEventBus publisher = startService(connection(), RabbitTopology.declarables(allSubscriptions, settings.exchange()));
        var early = event("published before the consumer started");
        publisher.publish(early);

        // Later, the consuming service starts for the first time.
        Recording handler = new Recording();
        CachingConnectionFactory consumerConnection = connection();
        startService(consumerConnection, RabbitTopology.declarables(allSubscriptions, settings.exchange()));
        consumers = new RabbitEventConsumers(() -> List.of(handler), consumerConnection, json, settings);
        consumers.start();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(handler.received).containsExactly(early));
    }

    @Test
    void withoutTheConsumersQueueAPublishIsReportedUnroutableNotSilentlyDropped() {
        // Only the exchanges: what a publisher that declared just its own consumers (none) used to have.
        RabbitEventBus publisher = startService(connection(), RabbitTopology.declarables(List.of(), settings.exchange()));

        assertThatThrownBy(() -> publisher.publish(event("nowhere to go"))).isInstanceOf(EventUnroutableException.class);
    }

    @Test
    void anUnroutableEventStaysInTheOutboxAndIsDeliveredOnceItsQueueIsBack() {
        DataSource dataSource = EmbeddedPostgresInitializer.dataSource();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        jdbc.execute("drop schema if exists " + SCHEMA + " cascade");
        jdbc.execute("create schema " + SCHEMA);
        jdbc.execute("""
                create table lost_events_test.outbox_events (
                    id bigint generated always as identity primary key, event_id uuid not null unique,
                    event_type text not null, event_version integer not null, restaurant_id uuid not null,
                    envelope jsonb not null, occurred_at timestamptz not null, published_at timestamptz,
                    attempts integer not null default 0, last_error text)""");

        // The publisher's topology is incomplete: the consumer's queue was deleted after it was declared.
        CachingConnectionFactory factory = connection();
        RabbitAdmin admin = new RabbitAdmin(factory);
        Declarables full = RabbitTopology.declarables(allSubscriptions, settings.exchange());
        RabbitTopology.declareNow(admin, full);
        admin.deleteQueue(RabbitTopology.queue(consumerName));
        AtomicInteger redeclares = new AtomicInteger();
        RabbitEventBus bus = new RabbitEventBus(new RabbitTemplate(factory), json, settings, redeclares::incrementAndGet);

        OutboxProperties properties = new OutboxProperties(Duration.ofSeconds(60), 10, 3, Duration.ofHours(1));
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        OutboxRelay relay = new OutboxRelay(beans.getBeanProvider(ModuleOutbox.class), bus, tx, json, properties,
                Clock.systemUTC());
        ModuleOutbox outbox = relay.outboxFor(SCHEMA, jdbc);
        beans.addBean("outbox", outbox);
        var event = event("kept for retry");
        tx.executeWithoutResult(s -> outbox.append(event));

        // More runs than maxAttempts: the event is neither marked published nor parked.
        for (int i = 0; i < properties.maxAttempts() + 2; i++) {
            relay.relayAll();
        }
        assertThat(jdbc.queryForMap("select published_at, attempts from lost_events_test.outbox_events"))
                .containsEntry("published_at", null).containsEntry("attempts", 0);
        assertThat(redeclares).as("the bus asks for the topology again after each return")
                .hasValue(properties.maxAttempts() + 2);

        // The queue is back (the redeclare succeeds); the next run delivers the waiting event.
        RabbitTopology.declareNow(admin, full);
        relay.relayAll();
        assertThat(jdbc.queryForObject("select published_at is not null from lost_events_test.outbox_events",
                Boolean.class)).isTrue();
        Recording handler = new Recording();
        consumers = new RabbitEventConsumers(() -> List.of(handler), connection(), json, settings);
        consumers.start();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(handler.received).containsExactly(event));
        jdbc.execute("drop schema " + SCHEMA + " cascade");
    }

    @Test
    void theBusRedeclaresTheTopologyItselfSoTheNextAttemptSucceeds() {
        CachingConnectionFactory factory = connection();
        RabbitAdmin admin = new RabbitAdmin(factory);
        Declarables full = RabbitTopology.declarables(allSubscriptions, settings.exchange());
        RabbitTopology.declareNow(admin, full);
        admin.deleteQueue(RabbitTopology.queue(consumerName));
        RabbitEventBus bus = new RabbitEventBus(new RabbitTemplate(factory), json, settings,
                () -> RabbitTopology.declareNow(admin, full));
        var event = event("self-healing");

        assertThatThrownBy(() -> bus.publish(event)).isInstanceOf(EventUnroutableException.class);
        bus.publish(event);

        Recording handler = new Recording();
        consumers = new RabbitEventConsumers(() -> List.of(handler), connection(), json, settings);
        consumers.start();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(handler.received).containsExactly(event));
    }
}
