package com.tabletap.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import com.tabletap.testsupport.EmbeddedPostgresInitializer;

class ProcessedEventsTest {

    private static final ModuleSchema SCHEMA = new ModuleSchema("processed_test");

    private final DataSource dataSource = EmbeddedPostgresInitializer.dataSource();
    private final JdbcTemplate jdbc = new JdbcTemplate(dataSource);
    private final ProcessedEvents processed = new ProcessedEvents(jdbc, new DataSourceTransactionManager(dataSource));

    @BeforeEach
    void setUp() {
        jdbc.execute("drop schema if exists processed_test cascade");
        jdbc.execute("create schema processed_test");
        jdbc.execute("""
                create table processed_test.processed_events (consumer text not null, event_id uuid not null,
                    processed_at timestamptz not null default now(), primary key (consumer, event_id))""");
    }

    @Test
    void runsAnEventOncePerConsumer() {
        UUID eventId = UUID.randomUUID();
        AtomicInteger runs = new AtomicInteger();

        assertThat(processed.runOnce(SCHEMA, "a", eventId, runs::incrementAndGet)).isTrue();
        assertThat(processed.runOnce(SCHEMA, "a", eventId, runs::incrementAndGet)).isFalse();
        assertThat(processed.runOnce(SCHEMA, "b", eventId, runs::incrementAndGet)).as("other consumer").isTrue();

        assertThat(runs).hasValue(2);
    }

    @Test
    void aFailedActionIsNotRecordedSoRedeliveryRetriesIt() {
        UUID eventId = UUID.randomUUID();
        try {
            processed.runOnce(SCHEMA, "a", eventId, () -> {
                throw new IllegalStateException("smtp down");
            });
        } catch (IllegalStateException expected) {
            // retried by the bus
        }

        assertThat(processed.isProcessed(SCHEMA, "a", eventId)).isFalse();
        AtomicInteger runs = new AtomicInteger();
        assertThat(processed.runOnce(SCHEMA, "a", eventId, runs::incrementAndGet)).isTrue();
        assertThat(runs).hasValue(1);
    }

    @Test
    void concurrentDuplicateDeliveriesRunTheActionOnce() throws Exception {
        UUID eventId = UUID.randomUUID();
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return processed.runOnce(SCHEMA, "a", eventId, runs::incrementAndGet);
                }));
            }
            go.countDown();
            for (Future<Boolean> r : results) {
                r.get();
            }
        }
        assertThat(runs).hasValue(1);
    }

    @Test
    void deletesRecordsOlderThanTheRetentionInBatchesAndKeepsRecentOnes() {
        for (int i = 0; i < 25; i++) {
            jdbc.update("insert into processed_test.processed_events (consumer, event_id, processed_at) "
                    + "values ('a', ?, now() - interval '8 days')", UUID.randomUUID());
        }
        for (int i = 0; i < 3; i++) {
            jdbc.update("insert into processed_test.processed_events (consumer, event_id, processed_at) "
                    + "values ('a', ?, now() - interval '1 day')", UUID.randomUUID());
        }

        int deleted = processed.deleteOlderThan(SCHEMA, java.time.Duration.ofDays(7), 10);   // 3 batches: 10, 10, 5

        assertThat(deleted).isEqualTo(25);
        assertThat(jdbc.queryForObject("select count(*) from processed_test.processed_events", Integer.class))
                .isEqualTo(3);
    }

    @Test
    void aDuplicateInsideTheRetentionWindowIsStillIgnoredAfterACleanup() {
        UUID eventId = UUID.randomUUID();
        AtomicInteger runs = new AtomicInteger();
        processed.runOnce(SCHEMA, "a", eventId, runs::incrementAndGet);

        processed.deleteOlderThan(SCHEMA, java.time.Duration.ofDays(7), 10);

        assertThat(processed.runOnce(SCHEMA, "a", eventId, runs::incrementAndGet)).isFalse();
        assertThat(runs).hasValue(1);
    }

    @Test
    void theRetentionMustOutlastRedeliveriesSoItIsAtLeastADay() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ProcessedEventsProperties(
                        java.time.Duration.ofHours(12), 1000, java.time.Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at least");
        assertThat(new ProcessedEventsProperties(java.time.Duration.ofDays(7), 1000, java.time.Duration.ofHours(1))
                .retention()).isEqualTo(java.time.Duration.ofDays(7));
    }

    @Test
    void theCleanupSkipsTheDatabaseWhenNothingWasRecordedSinceItsLastRun() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("schema", SCHEMA);
        ProcessedEventsCleanup cleanup = new ProcessedEventsCleanup(processed, beans.getBeanProvider(ModuleSchema.class),
                new ProcessedEventsProperties(java.time.Duration.ofDays(7), 10, java.time.Duration.ofHours(1)));
        jdbc.update("insert into processed_test.processed_events (consumer, event_id, processed_at) "
                + "values ('a', ?, now() - interval '8 days')", UUID.randomUUID());

        assertThat(cleanup.runIfNeeded()).as("first run after a start").isTrue();
        assertThat(jdbc.queryForObject("select count(*) from processed_test.processed_events", Integer.class)).isZero();
        assertThat(cleanup.runIfNeeded()).as("nothing recorded since: no query").isFalse();

        processed.runOnce(SCHEMA, "a", UUID.randomUUID(), () -> { });
        assertThat(cleanup.runIfNeeded()).as("a new record: runs again").isTrue();
        assertThat(cleanup.runIfNeeded()).isFalse();
    }
}
