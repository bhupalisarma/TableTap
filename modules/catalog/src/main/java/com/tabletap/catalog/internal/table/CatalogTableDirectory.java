package com.tabletap.catalog.internal.table;

import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.api.TableRef;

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
        return tables.findByQrTokenAndActiveTrue(tableToken)
                .map(t -> new TableRef(t.restaurantId(), t.id(), t.label()));
    }
}
