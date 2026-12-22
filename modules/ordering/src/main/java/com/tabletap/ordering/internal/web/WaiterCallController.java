package com.tabletap.ordering.internal.web;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.security.CurrentUser;
import com.tabletap.common.web.PageResponse;
import com.tabletap.ordering.internal.waiter.WaiterCall;
import com.tabletap.ordering.internal.waiter.WaiterCalls;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** "Call waiter": diners call, waiters see and acknowledge. */
@RestController
@Tag(name = "Waiter calls")
class WaiterCallController {

    record CallRequest(@Size(max = 100) String note) {
    }

    record CallView(UUID id, UUID sessionId, UUID tableId, String tableLabel, String note, WaiterCall.Status status,
            Instant createdAt, Instant acknowledgedAt) {

        static CallView of(WaiterCall c) {
            return new CallView(c.id(), c.sessionId(), c.tableId(), c.tableLabel(), c.note(), c.status(), c.createdAt(),
                    c.acknowledgedAt());
        }
    }

    private final WaiterCalls calls;
    private final CurrentUser currentUser;

    WaiterCallController(WaiterCalls calls, CurrentUser currentUser) {
        this.calls = calls;
        this.currentUser = currentUser;
    }

    @Operation(summary = "Call a waiter to the table. While a call is open, calling again returns it (200) "
            + "instead of alerting again; new calls are rate-limited per table")
    @PostMapping("/api/v1/diner/waiter-calls")
    @PreAuthorize("hasRole('DINER')")
    ResponseEntity<CallView> call(@Valid @RequestBody(required = false) CallRequest request) {
        WaiterCalls.Result result = calls.call(currentUser.require(), request == null ? null : request.note());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(CallView.of(result.call()));
    }

    @Operation(summary = "The table's open waiter call (204 if none)")
    @GetMapping("/api/v1/diner/waiter-calls/open")
    @PreAuthorize("hasRole('DINER')")
    ResponseEntity<CallView> open() {
        return calls.openFor(currentUser.require()).map(c -> ResponseEntity.ok(CallView.of(c)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "Waiter calls, oldest first; filter by status")
    @GetMapping("/api/v1/waiter-calls")
    @PreAuthorize("hasAnyRole('WAITER', 'OWNER')")
    PageResponse<CallView> list(@RequestParam(required = false) WaiterCall.Status status,
            @PageableDefault(size = 50, sort = "createdAt", direction = Sort.Direction.ASC) Pageable pageable) {
        return PageResponse.of(calls.list(currentUser.requireRestaurantId(), status, pageable), CallView::of);
    }

    @Operation(summary = "Acknowledge a call: the table is told someone is coming")
    @PostMapping("/api/v1/waiter-calls/{callId}/acknowledge")
    @PreAuthorize("hasAnyRole('WAITER', 'OWNER')")
    CallView acknowledge(@PathVariable UUID callId) {
        return CallView.of(calls.acknowledge(currentUser.require(), callId));
    }
}
