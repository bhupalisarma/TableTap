package com.tabletap.catalog.internal.web;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.catalog.api.StockReservations;
import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.api.http.CatalogHttpContract;
import com.tabletap.catalog.api.http.CatalogHttpContract.ReleaseResponse;
import com.tabletap.catalog.api.http.CatalogHttpContract.ReserveRequest;
import com.tabletap.catalog.api.http.CatalogHttpContract.ReserveResponse;
import com.tabletap.catalog.api.http.CatalogHttpContract.Table;
import com.tabletap.catalog.api.http.CatalogHttpContract.TableLookup;
import com.tabletap.common.tenant.RestaurantId;

import io.swagger.v3.oas.annotations.Hidden;

/**
 * Catalog's API for other services ({@link CatalogHttpContract}). Guarded by the service token
 * ({@code /internal/**}); not part of the public API documentation.
 */
@Hidden
@RestController
class InternalCatalogController {

    private final TableDirectory tables;
    private final StockReservations stock;

    InternalCatalogController(TableDirectory tables, StockReservations stock) {
        this.tables = tables;
        this.stock = stock;
    }

    @PostMapping(CatalogHttpContract.RESOLVE_TABLE)
    ResponseEntity<Table> resolve(@RequestBody TableLookup lookup) {
        if (lookup == null || lookup.token() == null) {
            return ResponseEntity.notFound().build();
        }
        return tables.findByToken(lookup.token()).map(t -> ResponseEntity.ok(Table.of(t)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping(CatalogHttpContract.TABLE)
    ResponseEntity<Table> table(@PathVariable UUID restaurantId, @PathVariable UUID tableId) {
        return tables.findById(RestaurantId.of(restaurantId), tableId).map(t -> ResponseEntity.ok(Table.of(t)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping(CatalogHttpContract.RESERVATION)
    ReserveResponse reserve(@PathVariable UUID restaurantId, @PathVariable UUID reservationId,
            @RequestBody ReserveRequest request) {
        return ReserveResponse.of(stock.reserve(RestaurantId.of(restaurantId), reservationId, request.lines()));
    }

    @PostMapping(CatalogHttpContract.RELEASE)
    ReleaseResponse release(@PathVariable UUID restaurantId, @PathVariable UUID reservationId) {
        return new ReleaseResponse(stock.release(RestaurantId.of(restaurantId), reservationId));
    }
}
