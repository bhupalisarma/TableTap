package com.tabletap.ordering.internal.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.ordering.internal.order.Order;
import com.tabletap.ordering.internal.order.OrderItem;
import com.tabletap.ordering.internal.order.OrderPlacement;
import com.tabletap.ordering.internal.order.OrderStatusChange;
import com.tabletap.ordering.internal.session.TableSession;

/** Request and response bodies of the ordering endpoints. */
final class OrderingDtos {

    static final int MAX_LINES = 30;
    static final int MAX_QUANTITY = 20;
    static final int MAX_NOTE = 200;

    private OrderingDtos() {
    }

    /** The cart, sent when the diner places it. */
    record PlaceOrderRequest(@NotEmpty @Size(max = MAX_LINES) List<@NotNull @Valid LineRequest> lines) {

        List<OrderPlacement.Line> toLines() {
            return lines.stream().map(l -> new OrderPlacement.Line(l.itemId(), l.quantity(), l.note())).toList();
        }
    }

    record LineRequest(@NotNull UUID itemId, @NotNull @Min(1) @Max(MAX_QUANTITY) Integer quantity,
            @Size(max = MAX_NOTE) String note) {
    }

    record TransitionRequest(@NotNull OrderStatus status, @Size(max = MAX_NOTE) String reason) {
    }

    record CancelRequest(@Size(max = MAX_NOTE) String reason) {
    }

    record ItemView(UUID itemId, String name, long unitPricePaise, int quantity, String note, long lineTotalPaise) {

        static ItemView of(OrderItem i) {
            return new ItemView(i.itemId(), i.name(), i.unitPricePaise(), i.quantity(), i.note(), i.lineTotalPaise());
        }
    }

    record HistoryView(OrderStatus from, OrderStatus to, String actorRole, UUID actorId, String reason, Instant at) {

        static HistoryView of(OrderStatusChange h) {
            return new HistoryView(h.fromStatus(), h.toStatus(), h.actorRole(), h.actorId(), h.reason(), h.changedAt());
        }
    }

    /**
     * @param placedByMe diner views only: whether the caller placed it
     * @param history    staff detail view only
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    /** @param number the order's number at the restaurant: 1, 2, 3... in placement order */
    record OrderView(UUID id, long number, UUID sessionId, OrderStatus status, long totalPaise, Instant placedAt, Instant updatedAt,
            List<ItemView> items, Boolean placedByMe, List<HistoryView> history) {

        static OrderView forStaff(Order o) {
            return new OrderView(o.id(), o.number(), o.sessionId(), o.status(), o.totalPaise(), o.createdAt(), o.updatedAt(),
                    o.items().stream().map(ItemView::of).toList(), null, null);
        }

        static OrderView forStaff(Order o, List<OrderStatusChange> history) {
            return new OrderView(o.id(), o.number(), o.sessionId(), o.status(), o.totalPaise(), o.createdAt(), o.updatedAt(),
                    o.items().stream().map(ItemView::of).toList(), null, history.stream().map(HistoryView::of).toList());
        }

        static OrderView forDiner(Order o, UUID dinerId) {
            return new OrderView(o.id(), o.number(), o.sessionId(), o.status(), o.totalPaise(), o.createdAt(), o.updatedAt(),
                    o.items().stream().map(ItemView::of).toList(), o.dinerId().equals(dinerId), null);
        }
    }

    /**
     * Orders per status placed in [from, to) (DR-040); a null bound was left open.
     *
     * @param byStatus every status, zero if none
     */
    record OrderCounts(Instant from, Instant to, long total, Map<OrderStatus, Long> byStatus) {
    }

    record SessionView(UUID id, UUID tableId, String tableLabel, TableSession.Status status, Instant openedAt,
            Instant closedAt, long diners) {

        static SessionView of(TableSession s, long diners) {
            return new SessionView(s.id(), s.tableId(), s.tableLabel(), s.status(), s.openedAt(), s.closedAt(), diners);
        }
    }

    record SessionDetailView(SessionView session, List<OrderView> orders) {
    }
}
