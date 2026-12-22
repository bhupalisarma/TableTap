package com.tabletap.catalog.internal.table;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.api.TableRef;
import com.tabletap.common.tenant.RestaurantId;

/** Combined-mode implementation of the catalog's {@link TableDirectory} contract. */
@Component
class CatalogTableDirectory implements TableDirectory {

    private final DiningTableRepository tables;

    CatalogTableDirectory(DiningTableRepository tables) {
        this.tables = tables;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TableRef> findByToken(String tableToken) {
        if (!TableTokens.wellFormed(tableToken)) {
            return Optional.empty();
        }
        return tables.findByQrTokenAndActiveTrue(tableToken).map(CatalogTableDirectory::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TableRef> findById(RestaurantId restaurantId, UUID tableId) {
        return tables.findByIdAndRestaurantIdAndActiveTrue(tableId, restaurantId.value()).map(CatalogTableDirectory::ref);
    }

    private static TableRef ref(DiningTable t) {
        return new TableRef(t.restaurantId(), t.id(), t.label(), t.tokenGeneration());
    }
}
