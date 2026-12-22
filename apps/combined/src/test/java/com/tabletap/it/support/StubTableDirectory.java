package com.tabletap.it.support;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.api.TableRef;
import com.tabletap.common.tenant.RestaurantId;

/** Stands in for the catalog module's table lookup until Phase 2 implements it. */
public class StubTableDirectory implements TableDirectory {

    private final Map<String, TableRef> tables = new ConcurrentHashMap<>();

    /** @return the new table's QR token */
    public String addTable(RestaurantId restaurantId, String label) {
        String token = "tbl_" + UUID.randomUUID().toString().replace("-", "");
        tables.put(token, new TableRef(restaurantId, UUID.randomUUID(), label));
        return token;
    }

    public TableRef table(String token) {
        return tables.get(token);
    }

    @Override
    public Optional<TableRef> findByToken(String tableToken) {
        return Optional.ofNullable(tables.get(tableToken));
    }
}
