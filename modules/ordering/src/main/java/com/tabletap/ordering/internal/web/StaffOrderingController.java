package com.tabletap.ordering.internal.web;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.security.CurrentUser;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.common.web.PageResponse;
import com.tabletap.ordering.internal.order.OrderService;
import com.tabletap.ordering.internal.session.TableSession;
import com.tabletap.ordering.internal.session.TableSessions;
import com.tabletap.ordering.internal.web.OrderingDtos.OrderCounts;
import com.tabletap.ordering.internal.web.OrderingDtos.OrderView;
import com.tabletap.ordering.internal.web.OrderingDtos.SessionDetailView;
import com.tabletap.ordering.internal.web.OrderingDtos.SessionView;
import com.tabletap.ordering.internal.web.OrderingDtos.TransitionRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** The staff side: orders through their states, and table sessions. The restaurant comes from the token. */
@RestController
@Tag(name = "Orders")
@PreAuthorize("hasAnyRole('OWNER', 'KITCHEN', 'WAITER')")
class StaffOrderingController {

    private final OrderService orders;
    private final TableSessions sessions;
    private final CurrentUser currentUser;

    StaffOrderingController(OrderService orders, TableSessions sessions, CurrentUser currentUser) {
        this.orders = orders;
        this.sessions = sessions;
        this.currentUser = currentUser;
    }

    @Operation(summary = "Orders, oldest first; filter by status (repeatable), table session, and placement time "
            + "(from inclusive, to exclusive; ISO-8601 instants)")
    @GetMapping("/api/v1/orders")
    PageResponse<OrderView> list(@RequestParam(required = false) Set<OrderStatus> status,
            @RequestParam(required = false) UUID sessionId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @PageableDefault(size = 50, sort = "createdAt", direction = Sort.Direction.ASC) Pageable pageable) {
        return PageResponse.of(orders.search(restaurant(), status, sessionId, from, to, pageable),
                OrderView::forStaff);
    }

    @Operation(summary = "How many orders of each status were placed in a time range (from inclusive, to exclusive; "
            + "ISO-8601 instants). Every status is listed, zero if none")
    @GetMapping("/api/v1/orders/counts")
    OrderCounts counts(@RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
        Map<OrderStatus, Long> byStatus = orders.countByStatus(restaurant(), from, to);
        return new OrderCounts(from, to, byStatus.values().stream().mapToLong(Long::longValue).sum(), byStatus);
    }

    @Operation(summary = "One order with its full status history")
    @GetMapping("/api/v1/orders/{orderId}")
    OrderView get(@PathVariable UUID orderId) {
        OrderService.OrderWithHistory found = orders.get(restaurant(), orderId);
        return OrderView.forStaff(found.order(), found.history());
    }

    @Operation(summary = "Move an order to its next state. Kitchen: ACCEPTED, PREPARING, READY, REJECTED; "
            + "waiter: SERVED, CANCELLED; owner: any. Invalid transitions answer 409 INVALID_TRANSITION")
    @PostMapping("/api/v1/orders/{orderId}/status")
    OrderView transition(@PathVariable UUID orderId, @Valid @RequestBody TransitionRequest request) {
        return OrderView.forStaff(orders.transition(currentUser.require(), orderId, request.status(), request.reason()));
    }

    @Operation(summary = "Table sessions, newest first; filter by status")
    @GetMapping("/api/v1/table-sessions")
    PageResponse<SessionView> sessions(@RequestParam(required = false) TableSession.Status status,
            @PageableDefault(size = 50, sort = "openedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return PageResponse.of(sessions.list(restaurant(), status, pageable),
                s -> SessionView.of(s, sessions.dinerCount(s.id())));
    }

    @Operation(summary = "One table session with its orders")
    @GetMapping("/api/v1/table-sessions/{sessionId}")
    SessionDetailView session(@PathVariable UUID sessionId) {
        TableSession session = sessions.get(restaurant(), sessionId);
        return new SessionDetailView(SessionView.of(session, sessions.dinerCount(sessionId)),
                orders.forSession(restaurant(), sessionId).stream().map(OrderView::forStaff).toList());
    }

    @Operation(summary = "Close a session that has nothing to pay for (sessions with orders close when the bill is paid)")
    @PostMapping("/api/v1/table-sessions/{sessionId}/close")
    @PreAuthorize("hasAnyRole('OWNER', 'WAITER')")
    SessionView close(@PathVariable UUID sessionId) {
        TableSession closed = sessions.closeWithoutBill(currentUser.require(), sessionId);
        return SessionView.of(closed, sessions.dinerCount(sessionId));
    }

    private RestaurantId restaurant() {
        return currentUser.requireRestaurantId();
    }
}
