package com.tabletap.realtime.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.catalog.TableTokenRotated;
import com.tabletap.common.persistence.ProcessedEvents;
import com.tabletap.common.realtime.RealtimeBroadcaster;
import com.tabletap.common.realtime.RealtimeMessage;
import com.tabletap.common.realtime.RealtimeTopic;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.realtime.RealtimeModule;

/**
 * Realtime's copy of each table's latest QR token generation, from catalog's {@link TableTokenRotated}
 * events. A diner's token records the generation it was issued for; once a newer generation (or the table's
 * removal) has been processed here, that diner can no longer subscribe to the table's topics. No call to
 * catalog is made.
 * <p>
 * Between the rotation and the event being processed, older tokens still work: the delay is the outbox
 * relay's (and, in microservices mode, the broker's). Recorded as a design decision.
 */
@Component("realtimeTableTokenGenerations")
class TableTokenGenerations implements EventHandler<TableTokenRotated> {

    private static final Logger log = LoggerFactory.getLogger(TableTokenGenerations.class);

    private final JdbcTemplate jdbc;
    private final ProcessedEvents processed;
    private final RealtimeBroadcaster broadcaster;
    private final Clock clock;

    TableTokenGenerations(JdbcTemplate jdbc, ProcessedEvents processed, RealtimeBroadcaster broadcaster, Clock clock) {
        this.jdbc = jdbc;
        this.processed = processed;
        this.broadcaster = broadcaster;
        this.clock = clock;
    }

    @Override
    public Class<TableTokenRotated> eventClass() {
        return TableTokenRotated.class;
    }

    @Override
    public String consumerName() {
        return "realtime.table-token-rotated";
    }

    @Override
    public void handle(EventEnvelope<TableTokenRotated> event) {
        TableTokenRotated change = event.payload();
        processed.runOnce(RealtimeModule.SCHEMA_REF, consumerName(), event.eventId(), () -> jdbc.update("""
                insert into realtime.table_token_generations
                    (table_id, restaurant_id, token_generation, removed, updated_at)
                values (?, ?, ?, ?, ?)
                on conflict (table_id) do update set
                    token_generation = greatest(table_token_generations.token_generation, excluded.token_generation),
                    removed = table_token_generations.removed or excluded.removed,
                    updated_at = excluded.updated_at""",
                change.tableId(), event.restaurantId(), change.tokenGeneration(),
                change.reason() == TableTokenRotated.Reason.TABLE_REMOVED, Timestamp.from(clock.instant())));
        log.info("Table {} token generation now {} ({})", change.tableId(), change.tokenGeneration(), change.reason());
        // After the commit above, so every instance's check sees the new generation. Also on a redelivery:
        // closing is driven by the stored generation, so repeating it closes nothing twice.
        broadcaster.broadcast(new RealtimeMessage(RealtimeTopic.table(RestaurantId.of(event.restaurantId()),
                change.tableId()), TableAccessRevoked.TYPE, new TableAccessRevoked(change.tableId())));
    }

    /** False if the diner's table was removed, or its token rotated past the diner's generation. */
    boolean stillValid(AuthenticatedUser diner) {
        if (diner.tableId().isEmpty() || diner.tableGeneration().isEmpty()) {
            return false;
        }
        List<Boolean> revoked = jdbc.queryForList("""
                select removed or token_generation > ? from realtime.table_token_generations
                where table_id = ? and restaurant_id = ?""",
                Boolean.class, diner.tableGeneration().get(), diner.tableId().get(), diner.restaurantId().value());
        return revoked.isEmpty() || !revoked.getFirst();
    }
}
