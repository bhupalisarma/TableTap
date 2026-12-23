package com.tabletap.catalog.api.http;

import java.util.List;
import java.util.UUID;

import com.tabletap.catalog.api.ReservationLine;
import com.tabletap.catalog.api.ReservationResult;
import com.tabletap.catalog.api.ReservedLine;
import com.tabletap.catalog.api.TableRef;
import com.tabletap.common.tenant.RestaurantId;

/**
 * The wire form of {@link com.tabletap.catalog.api.TableDirectory} and
 * {@link com.tabletap.catalog.api.StockReservations} between services (microservices mode). The catalog
 * service serves these paths; other services call them through the catalog client. Both sides compile
 * against this class, so they cannot drift apart. Every operation is safe to retry.
 *
 * <ul>
 * <li>{@code POST {@value #RESOLVE_TABLE}}: body {@link TableLookup}; 200 {@link Table} or 404. The token goes
 * in the body, not the path, so it never appears in access logs.</li>
 * <li>{@code GET {@value #TABLE}}: 200 {@link Table} or 404</li>
 * <li>{@code PUT {@value #RESERVATION}}: body {@link ReserveRequest}; 200 {@link ReserveResponse}
 * (idempotent per reservation ID)</li>
 * <li>{@code POST {@value #RELEASE}}: 200 {@link ReleaseResponse} (idempotent)</li>
 * </ul>
 */
public final class CatalogHttpContract {

    public static final String BASE = "/internal/v1/catalog";
    public static final String RESOLVE_TABLE = BASE + "/tables/resolve";
    public static final String TABLE = BASE + "/restaurants/{restaurantId}/tables/{tableId}";
    public static final String RESERVATION = BASE + "/restaurants/{restaurantId}/reservations/{reservationId}";
    public static final String RELEASE = RESERVATION + "/release";

    private CatalogHttpContract() {
    }

    public record TableLookup(String token) {
    }

    public record Table(UUID restaurantId, UUID tableId, String label, long tokenGeneration) {

        public static Table of(TableRef ref) {
            return new Table(ref.restaurantId().value(), ref.tableId(), ref.label(), ref.tokenGeneration());
        }

        public TableRef toRef() {
            return new TableRef(RestaurantId.of(restaurantId), tableId, label, tokenGeneration);
        }
    }

    public record ReserveRequest(List<ReservationLine> lines) {
    }

    /** Exactly one of the two shapes: {@code RESERVED} with lines, or {@code REJECTED} with a reason. */
    public record ReserveResponse(Outcome outcome, UUID reservationId, List<ReservedLine> lines,
            ReservationResult.Reason reason, List<UUID> itemIds) {

        public enum Outcome { RESERVED, REJECTED }

        public static ReserveResponse of(ReservationResult result) {
            return switch (result) {
                case ReservationResult.Reserved r -> new ReserveResponse(Outcome.RESERVED, r.reservationId(), r.lines(),
                        null, List.of());
                case ReservationResult.Rejected r -> new ReserveResponse(Outcome.REJECTED, null, List.of(), r.reason(),
                        r.itemIds());
            };
        }

        public ReservationResult toResult() {
            return switch (outcome) {
                case RESERVED -> new ReservationResult.Reserved(reservationId, lines);
                case REJECTED -> new ReservationResult.Rejected(reason, itemIds == null ? List.of() : itemIds);
            };
        }
    }

    public record ReleaseResponse(boolean released) {
    }
}
