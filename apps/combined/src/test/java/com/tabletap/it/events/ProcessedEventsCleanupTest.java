package com.tabletap.it.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.common.persistence.ProcessedEvents;
import com.tabletap.common.persistence.ProcessedEventsCleanup;
import com.tabletap.common.persistence.ModuleSchema;
import com.tabletap.it.support.ApiTestBase;

/** The app's processed-events clean-up covers every module that keeps the table (DR-049). */
class ProcessedEventsCleanupTest extends ApiTestBase {

    private static final List<String> SCHEMAS = List.of("identity", "catalog", "ordering", "realtime", "notification");

    @Autowired
    ProcessedEventsCleanup cleanup;

    @Autowired
    ProcessedEvents processedEvents;

    @Test
    void recordsOlderThanSevenDaysAreDeletedInEveryModuleAndRecentOnesKept() {
        for (String schema : SCHEMAS) {
            jdbc.update("insert into " + schema + ".processed_events (consumer, event_id, processed_at) "
                    + "values ('cleanup-test', ?, now() - interval '8 days')", UUID.randomUUID());
            jdbc.update("insert into " + schema + ".processed_events (consumer, event_id, processed_at) "
                    + "values ('cleanup-test', ?, now() - interval '6 days')", UUID.randomUUID());
        }

        cleanup.runOnce();

        for (String schema : SCHEMAS) {
            assertThat(jdbc.queryForObject("select count(*) from " + schema + ".processed_events "
                    + "where consumer = 'cleanup-test' and processed_at < now() - interval '7 days'", Integer.class))
                    .as("old records in %s", schema).isZero();
            assertThat(jdbc.queryForObject("select count(*) from " + schema + ".processed_events "
                    + "where consumer = 'cleanup-test' and processed_at >= now() - interval '7 days'", Integer.class))
                    .as("recent records in %s", schema).isPositive();
        }
    }

    @Test
    void aDuplicateArrivingInsideTheWindowIsStillIgnoredAfterACleanup() {
        ModuleSchema catalog = new ModuleSchema("catalog");
        UUID eventId = UUID.randomUUID();
        assertThat(processedEvents.runOnce(catalog, "cleanup-test", eventId, () -> { })).isTrue();
        jdbc.update("update catalog.processed_events set processed_at = now() - interval '6 days 23 hours' "
                + "where consumer = 'cleanup-test' and event_id = ?", eventId);

        cleanup.runOnce();

        assertThat(processedEvents.runOnce(catalog, "cleanup-test", eventId, () -> {
            throw new AssertionError("a duplicate inside the window must not run again");
        })).isFalse();
    }

    @Test
    void theOldestRecordsAreFoundThroughAnIndex() {
        for (String schema : SCHEMAS) {
            assertThat(jdbc.queryForObject("select count(*) from pg_indexes where schemaname = ? "
                    + "and indexname = 'processed_events_processed_at_idx'", Integer.class, schema))
                    .as("index in %s", schema).isEqualTo(1);
        }
    }
}
