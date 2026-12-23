package com.tabletap.catalog.client;

import java.util.UUID;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.annotation.PutExchange;

import com.tabletap.catalog.api.http.CatalogHttpContract;
import com.tabletap.catalog.api.http.CatalogHttpContract.ReleaseResponse;
import com.tabletap.catalog.api.http.CatalogHttpContract.ReserveRequest;
import com.tabletap.catalog.api.http.CatalogHttpContract.ReserveResponse;
import com.tabletap.catalog.api.http.CatalogHttpContract.Table;
import com.tabletap.catalog.api.http.CatalogHttpContract.TableLookup;

/** HTTP interface client for {@link CatalogHttpContract}; Spring generates the implementation. */
interface CatalogHttp {

    @PostExchange(CatalogHttpContract.RESOLVE_TABLE)
    Table resolve(@RequestBody TableLookup lookup);

    @GetExchange(CatalogHttpContract.TABLE)
    Table table(@PathVariable UUID restaurantId, @PathVariable UUID tableId);

    @PutExchange(CatalogHttpContract.RESERVATION)
    ReserveResponse reserve(@PathVariable UUID restaurantId, @PathVariable UUID reservationId,
            @RequestBody ReserveRequest request);

    @PostExchange(CatalogHttpContract.RELEASE)
    ReleaseResponse release(@PathVariable UUID restaurantId, @PathVariable UUID reservationId);
}
