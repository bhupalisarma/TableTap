package com.tabletap.it.support;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.ReservationResult;
import com.tabletap.catalog.api.StockReservations;
import com.tabletap.common.error.DependencyUnavailableException;
import com.tabletap.common.tenant.RestaurantId;

/**
 * The real stock reservations, with switchable failures that imitate a remote catalog (microservices mode)
 * being down or timing out. Off by default; a test that switches one on must {@link #reset()}.
 */
public final class SwitchableStockReservations implements StockReservations {

    public enum Failure {
        NONE,
        /** Fails before reaching the catalog: nothing reserved. */
        RESERVE_UNREACHABLE,
        /** Reserves, then fails as if the response was lost (a timeout after the work was done). */
        RESERVE_LOST_RESPONSE,
        /** Release fails without releasing. */
        RELEASE_UNREACHABLE
    }

    private final StockReservations real;
    private final AtomicReference<Failure> failure = new AtomicReference<>(Failure.NONE);
    private final AtomicReference<Runnable> afterReserve = new AtomicReference<>(() -> { });

    public SwitchableStockReservations(StockReservations real) {
        this.real = real;
    }

    public void fail(Failure mode) {
        failure.set(mode);
    }

    /** Runs after each successful reservation (e.g. to close the session in between). */
    public void afterReserve(Runnable action) {
        afterReserve.set(action);
    }

    public void reset() {
        failure.set(Failure.NONE);
        afterReserve.set(() -> { });
    }

    @Override
    public ReservationResult reserve(RestaurantId restaurantId, UUID reservationId, List<ReservationLine> lines) {
        if (failure.get() == Failure.RESERVE_UNREACHABLE) {
            throw unavailable();
        }
        ReservationResult result = real.reserve(restaurantId, reservationId, lines);
        afterReserve.get().run();
        if (failure.get() == Failure.RESERVE_LOST_RESPONSE) {
            throw unavailable();
        }
        return result;
    }

    @Override
    public boolean release(RestaurantId restaurantId, UUID reservationId) {
        if (failure.get() == Failure.RELEASE_UNREACHABLE) {
            throw unavailable();
        }
        return real.release(restaurantId, reservationId);
    }

    private static DependencyUnavailableException unavailable() {
        return new DependencyUnavailableException("catalog", new java.io.IOException("simulated outage"));
    }
}
