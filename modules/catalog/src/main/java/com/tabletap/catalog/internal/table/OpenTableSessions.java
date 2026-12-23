package com.tabletap.catalog.internal.table;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Consumer;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tabletap.catalog.CatalogModule;
import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.ordering.TableSessionClosed;
import com.tabletap.common.events.ordering.TableSessionOpened;
import com.tabletap.common.persistence.ProcessedEvents;
import com.tabletap.common.tenant.RestaurantId;

/**
 * Catalog's copy of which tables have an open session, kept from ordering's TableSessionOpened and
 * TableSessionClosed events, so a table with an open session can be refused removal (DR-034).
 *
 * <p>Each handler locks the table's row first, as {@link TableService#remove} does, so within catalog a removal
 * and an arriving "opened" event run one after the other. A session that opens while its event is still on its
 * way is not seen; DR-034 records that window and what happens then.
 */
@Configuration(proxyBeanMethods = false)
class OpenTableSessions {

    private final JdbcTemplate jdbc;
    private final ProcessedEvents processed;
    private final Clock clock;

    OpenTableSessions(JdbcTemplate jdbc, ProcessedEvents processed, Clock clock) {
        this.jdbc = jdbc;
        this.processed = processed;
        this.clock = clock;
    }

    /** True if the table has a session that is open, as far as the events received so far tell. */
    boolean hasOpenSession(RestaurantId restaurantId, UUID tableId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from catalog.open_table_sessions
                               where table_id = ? and restaurant_id = ? and not closed)""",
                Boolean.class, tableId, restaurantId.value()));
    }

    @Bean
    EventHandler<TableSessionOpened> catalogTableSessionOpened() {
        return handler(TableSessionOpened.class, "catalog.table-session-opened", e -> {
            lockTable(e.payload().tableId());
            jdbc.update("""
                    insert into catalog.open_table_sessions (session_id, table_id, restaurant_id, closed, updated_at)
                    values (?, ?, ?, false, ?)
                    on conflict (session_id) do nothing""",
                    e.payload().sessionId(), e.payload().tableId(), e.restaurantId(), Timestamp.from(clock.instant()));
        });
    }

    @Bean
    EventHandler<TableSessionClosed> catalogTableSessionClosed() {
        return handler(TableSessionClosed.class, "catalog.table-session-closed", e -> {
            lockTable(e.payload().tableId());
            jdbc.update("""
                    insert into catalog.open_table_sessions (session_id, table_id, restaurant_id, closed, updated_at)
                    values (?, ?, ?, true, ?)
                    on conflict (session_id) do update set closed = true, updated_at = excluded.updated_at""",
                    e.payload().sessionId(), e.payload().tableId(), e.restaurantId(), Timestamp.from(clock.instant()));
        });
    }

    private void lockTable(UUID tableId) {
        jdbc.query("select id from catalog.tables where id = ? for update", rs -> { }, tableId);
    }

    private <T extends DomainEvent> EventHandler<T> handler(Class<T> type, String consumer,
            Consumer<EventEnvelope<T>> action) {
        return new EventHandler<>() {
            @Override
            public Class<T> eventClass() {
                return type;
            }

            @Override
            public String consumerName() {
                return consumer;
            }

            @Override
            public void handle(EventEnvelope<T> event) {
                processed.runOnce(CatalogModule.SCHEMA_REF, consumer, event.eventId(), () -> action.accept(event));
            }
        };
    }
}
