package com.tabletap.ordering.internal.web;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.security.CurrentUser;
import com.tabletap.ordering.internal.order.OrderPlacement;
import com.tabletap.ordering.internal.order.OrderService;
import com.tabletap.ordering.internal.session.DinerSeat;
import com.tabletap.ordering.internal.session.TableSessions;
import com.tabletap.ordering.internal.web.OrderingDtos.CancelRequest;
import com.tabletap.ordering.internal.web.OrderingDtos.OrderView;
import com.tabletap.ordering.internal.web.OrderingDtos.PlaceOrderRequest;
import com.tabletap.ordering.internal.web.OrderingDtos.SessionDetailView;
import com.tabletap.ordering.internal.web.OrderingDtos.SessionView;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The diner's side: join the table's session, order, follow and cancel orders. The table comes from the
 * diner's token; every call checks that the table's QR code has not been rotated since sign-in.
 */
@RestController
@RequestMapping("/api/v1/diner")
@Tag(name = "Diner ordering")
@PreAuthorize("hasRole('DINER')")
class DinerOrderingController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final TableSessions sessions;
    private final OrderPlacement placement;
    private final OrderService orders;
    private final CurrentUser currentUser;

    DinerOrderingController(TableSessions sessions, OrderPlacement placement, OrderService orders,
            CurrentUser currentUser) {
        this.sessions = sessions;
        this.placement = placement;
        this.orders = orders;
        this.currentUser = currentUser;
    }

    @Operation(summary = "Join the table's open session (opens one if needed); repeatable")
    @PostMapping("/session")
    SessionDetailView join() {
        AuthenticatedUser diner = currentUser.require();
        return detail(diner, sessions.join(diner));
    }

    @Operation(summary = "The diner's table session and all of its orders")
    @GetMapping("/session")
    SessionDetailView session() {
        AuthenticatedUser diner = currentUser.require();
        return detail(diner, sessions.requireSeat(diner, false));
    }

    @Operation(summary = "Place the cart as an order. Requires an Idempotency-Key header: a retry with the same "
            + "key returns the original order (header Idempotent-Replayed: true) and never orders twice")
    @PostMapping("/orders")
    ResponseEntity<OrderView> place(@RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @Valid @RequestBody PlaceOrderRequest request) {
        AuthenticatedUser diner = currentUser.require();
        OrderPlacement.Result result = placement.place(diner, idempotencyKey, request.toLines());
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Idempotent-Replayed", Boolean.toString(result.replayed()))
                .body(OrderView.forDiner(result.order(), diner.subjectId()));
    }

    @Operation(summary = "Cancel one of your own orders (only before the kitchen starts preparing it)")
    @PostMapping("/orders/{orderId}/cancel")
    OrderView cancel(@PathVariable UUID orderId, @Valid @RequestBody(required = false) CancelRequest request) {
        AuthenticatedUser diner = currentUser.require();
        return OrderView.forDiner(orders.transition(diner, orderId, OrderStatus.CANCELLED,
                request == null ? null : request.reason()), diner.subjectId());
    }

    private SessionDetailView detail(AuthenticatedUser diner, DinerSeat seat) {
        return new SessionDetailView(SessionView.of(seat.session(), sessions.dinerCount(seat.session().id())),
                orders.forSession(seat.restaurantId(), seat.session().id()).stream()
                        .map(o -> OrderView.forDiner(o, diner.subjectId())).toList());
    }
}
