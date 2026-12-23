package com.tabletap.catalog.internal.table;

import java.time.Clock;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.internal.CatalogErrors;
import com.tabletap.catalog.internal.restaurant.RestaurantService;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.catalog.TableTokenRotated;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.tenant.RestaurantId;

/** Tables and their QR tokens. Every method takes the caller's restaurant, from their token. */
@Service
public class TableService {

    private static final UUID NONE = new UUID(0, 0);

    private final DiningTableRepository tables;
    private final RestaurantService restaurants;
    private final ModuleOutbox outbox;
    private final OpenTableSessions openSessions;
    private final Clock clock;

    TableService(DiningTableRepository tables, RestaurantService restaurants,
            @Qualifier("catalogOutbox") ModuleOutbox catalogOutbox, OpenTableSessions openSessions, Clock clock) {
        this.tables = tables;
        this.restaurants = restaurants;
        this.outbox = catalogOutbox;
        this.openSessions = openSessions;
        this.clock = clock;
    }

    @Transactional
    public DiningTable create(RestaurantId restaurantId, String label) {
        restaurants.requireExists(restaurantId);
        String clean = label.strip();
        if (tables.labelTaken(restaurantId.value(), clean, NONE)) {
            throw CatalogErrors.tableLabelTaken();
        }
        try {
            return tables.saveAndFlush(new DiningTable(restaurantId, clean, TableTokens.generate(), clock.instant()));
        } catch (DataIntegrityViolationException e) {
            throw CatalogErrors.tableLabelTaken(); // lost a race with a concurrent create of the same label
        }
    }

    @Transactional(readOnly = true)
    public Page<DiningTable> list(RestaurantId restaurantId, Pageable pageable) {
        return tables.findByRestaurantIdAndActiveTrue(restaurantId.value(), pageable);
    }

    @Transactional(readOnly = true)
    public DiningTable get(RestaurantId restaurantId, UUID tableId) {
        return find(restaurantId, tableId);
    }

    @Transactional
    public DiningTable relabel(RestaurantId restaurantId, UUID tableId, String label) {
        DiningTable table = find(restaurantId, tableId);
        String clean = label.strip();
        if (tables.labelTaken(restaurantId.value(), clean, tableId)) {
            throw CatalogErrors.tableLabelTaken();
        }
        table.relabel(clean);
        try {
            return tables.saveAndFlush(table);
        } catch (DataIntegrityViolationException e) {
            throw CatalogErrors.tableLabelTaken();
        }
    }

    @Transactional
    public DiningTable rotateToken(RestaurantId restaurantId, UUID tableId) {
        DiningTable table = find(restaurantId, tableId);
        table.rotateToken(TableTokens.generate(), clock.instant());
        announce(restaurantId, table, TableTokenRotated.Reason.ROTATED);
        return table;
    }

    /**
     * Removes a table, unless it has an open session (409 TABLE_HAS_OPEN_SESSION): the owner settles the bill
     * first. Checked against catalog's copy kept from ordering's session events, under the table's row lock.
     */
    @Transactional
    public void remove(RestaurantId restaurantId, UUID tableId) {
        DiningTable table = tables.findActiveForUpdate(tableId, restaurantId.value())
                .orElseThrow(CatalogErrors::tableNotFound);
        if (openSessions.hasOpenSession(restaurantId, tableId)) {
            throw CatalogErrors.tableHasOpenSession();
        }
        table.deactivate();
        announce(restaurantId, table, TableTokenRotated.Reason.TABLE_REMOVED);
    }

    /** In the same transaction as the change (outbox): ordering and realtime revoke older diner tokens. */
    private void announce(RestaurantId restaurantId, DiningTable table, TableTokenRotated.Reason reason) {
        outbox.append(EventEnvelope.of(restaurantId,
                new TableTokenRotated(table.id(), table.tokenGeneration(), reason), clock));
    }

    private DiningTable find(RestaurantId restaurantId, UUID tableId) {
        return tables.findByIdAndRestaurantIdAndActiveTrue(tableId, restaurantId.value())
                .orElseThrow(CatalogErrors::tableNotFound);
    }
}
