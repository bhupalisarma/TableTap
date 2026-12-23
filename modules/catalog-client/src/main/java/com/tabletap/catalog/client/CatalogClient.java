package com.tabletap.catalog.client;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.ReservationResult;
import com.tabletap.catalog.api.StockReservations;
import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.api.TableRef;
import com.tabletap.catalog.api.http.CatalogHttpContract.ReserveRequest;
import com.tabletap.catalog.api.http.CatalogHttpContract.Table;
import com.tabletap.catalog.api.http.CatalogHttpContract.TableLookup;
import com.tabletap.common.error.DependencyUnavailableException;
import com.tabletap.common.tenant.RestaurantId;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.retry.Retry;

/**
 * Catalog's API over HTTP: what services without the catalog module inject as {@link TableDirectory} and
 * {@link StockReservations}. Callers cannot tell it from the in-process implementation, except that it may
 * throw {@link DependencyUnavailableException} (503 to the client) when the catalog service is down, slow
 * or failing.
 * <p>
 * Each call: timeouts on the request; retried with backoff on I/O errors and 5xx (every operation is
 * idempotent); a circuit breaker that stops calling a failing catalog for a while so requests fail fast
 * instead of piling up. A 404 for a table is an answer (empty), not a failure.
 */
public class CatalogClient implements TableDirectory, StockReservations {

    static final String DEPENDENCY = "catalog";

    private final CatalogHttp http;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;

    CatalogClient(CatalogHttp http, CircuitBreaker circuitBreaker, Retry retry) {
        this.http = http;
        this.circuitBreaker = circuitBreaker;
        this.retry = retry;
    }

    @Override
    public Optional<TableRef> findByToken(String tableToken) {
        if (tableToken == null || tableToken.isBlank()) {
            return Optional.empty();
        }
        return call(() -> notFoundAsEmpty(() -> http.resolve(new TableLookup(tableToken))));
    }

    @Override
    public Optional<TableRef> findById(RestaurantId restaurantId, UUID tableId) {
        return call(() -> notFoundAsEmpty(() -> http.table(restaurantId.value(), tableId)));
    }

    @Override
    public ReservationResult reserve(RestaurantId restaurantId, UUID reservationId, List<ReservationLine> lines) {
        return call(() -> http.reserve(restaurantId.value(), reservationId, new ReserveRequest(lines)).toResult());
    }

    @Override
    public boolean release(RestaurantId restaurantId, UUID reservationId) {
        return call(() -> http.release(restaurantId.value(), reservationId).released());
    }

    public CircuitBreaker.State circuitState() {
        return circuitBreaker.getState();
    }

    private <T> T call(Supplier<T> request) {
        Supplier<T> guarded = Retry.decorateSupplier(retry, CircuitBreaker.decorateSupplier(circuitBreaker, request));
        try {
            return guarded.get();
        } catch (CallNotPermittedException | ResourceAccessException | HttpServerErrorException e) {
            throw new DependencyUnavailableException(DEPENDENCY, e);
        }
    }

    private static Optional<TableRef> notFoundAsEmpty(Supplier<Table> request) {
        try {
            return Optional.ofNullable(request.get()).map(Table::toRef);
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    /** Failures that say nothing about the request itself, so trying again may succeed. */
    static boolean transientFailure(Throwable e) {
        return e instanceof ResourceAccessException || e instanceof HttpServerErrorException;
    }
}
