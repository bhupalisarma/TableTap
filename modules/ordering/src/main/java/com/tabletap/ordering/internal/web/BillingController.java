package com.tabletap.ordering.internal.web;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.security.CurrentUser;
import com.tabletap.common.web.PageResponse;
import com.tabletap.ordering.internal.billing.Bill;
import com.tabletap.ordering.internal.billing.BillSplit;
import com.tabletap.ordering.internal.billing.Billing;
import com.tabletap.ordering.internal.session.TableSession;
import com.tabletap.ordering.internal.session.TableSessions;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Bills: diners ask for and split the bill; waiters see it and mark it paid at the counter. */
@RestController
@Tag(name = "Bills")
class BillingController {

    record ItemSharers(@NotNull Long orderItemId, @NotEmpty @Size(max = 50) List<@NotNull UUID> dinerIds) {
    }

    /**
     * @param ways     for EQUAL: how many equal shares (2–50)
     * @param sharedBy for BY_ITEMS: items shared by several diners (or paid by someone other than who
     *                 ordered them); items not listed are paid by whoever ordered them
     * @param version  the {@code splitVersion} the client last saw; a stale version gets 409 SPLIT_CHANGED
     *                 with the current split in {@code details}
     */
    record SplitBody(@NotNull BillSplit.Mode mode, @Min(2) @Max(50) Integer ways,
            @Size(max = 200) List<@Valid @NotNull ItemSharers> sharedBy, @NotNull @Min(0) Integer version) {

        Billing.SplitRequest toRequest() {
            Map<Long, List<UUID>> map = new LinkedHashMap<>();
            if (sharedBy != null) {
                sharedBy.forEach(s -> map.merge(s.orderItemId(), s.dinerIds(),
                        (a, b) -> java.util.stream.Stream.concat(a.stream(), b.stream()).toList()));
            }
            return new Billing.SplitRequest(mode, ways, sharedBy == null ? null : map, version);
        }
    }

    record DinerView(UUID id, String label, boolean me) {
    }

    record LineView(long orderItemId, UUID orderId, String name, int quantity, long unitPricePaise,
            long lineTotalPaise, UUID orderedBy, List<UUID> sharedBy) {
    }

    record ShareView(int position, String label, UUID dinerId, long amountPaise, boolean me) {
    }

    record BillView(UUID billId, UUID sessionId, UUID tableId, String tableLabel, Bill.Status status,
            boolean requested, Instant requestedAt, Instant paidAt, long totalPaise, long ordersInProgress,
            BillSplit.Mode splitMode, Integer splitWays, int splitVersion, List<DinerView> diners, List<LineView> lines,
            List<ShareView> shares) {

        static BillView of(Billing.Statement s, UUID viewer) {
            Bill bill = s.bill();
            TableSession session = s.session();
            return new BillView(bill == null ? null : bill.id(), session.id(), session.tableId(), session.tableLabel(),
                    bill == null ? Bill.Status.OPEN : bill.status(), bill != null && bill.requestedAt() != null,
                    bill == null ? null : bill.requestedAt(), bill == null ? null : bill.paidAt(),
                    bill != null && bill.isPaid() ? bill.totalPaise() : s.totalPaise(), s.ordersInProgress(),
                    s.splitMode(), bill == null ? null : bill.splitWays(), s.splitVersion(),
                    s.diners().stream().map(d -> new DinerView(d.id(), d.label(), d.id().equals(viewer))).toList(),
                    s.lines().stream().map(l -> new LineView(l.orderItemId(), l.orderId(), l.name(), l.quantity(),
                            l.unitPricePaise(), l.lineTotalPaise(), l.orderedBy(), l.sharedBy())).toList(),
                    s.shares().stream().map(sh -> new ShareView(sh.position(), sh.label(), sh.dinerId(),
                            sh.amountPaise(), sh.dinerId() != null && sh.dinerId().equals(viewer))).toList());
        }
    }

    record BillSummary(UUID billId, UUID sessionId, UUID tableId, String tableLabel, Bill.Status status,
            Instant requestedAt, Long totalPaise, Instant paidAt, Instant createdAt) {

        static BillSummary of(Bill b) {
            return new BillSummary(b.id(), b.sessionId(), b.tableId(), b.tableLabel(), b.status(), b.requestedAt(),
                    b.totalPaise(), b.paidAt(), b.createdAt());
        }
    }

    private final Billing billing;
    private final TableSessions sessions;
    private final CurrentUser currentUser;

    BillingController(Billing billing, TableSessions sessions, CurrentUser currentUser) {
        this.billing = billing;
        this.sessions = sessions;
        this.currentUser = currentUser;
    }

    // ---- diners ----

    @Operation(summary = "The table's bill as it stands, with the current split")
    @GetMapping("/api/v1/diner/bill")
    @PreAuthorize("hasRole('DINER')")
    BillView dinerBill() {
        AuthenticatedUser diner = currentUser.require();
        return BillView.of(billing.forDiner(diner), me(diner));
    }

    @Operation(summary = "Ask for the bill: the waiters are alerted once; asking again changes nothing")
    @PostMapping("/api/v1/diner/bill/request")
    @PreAuthorize("hasRole('DINER')")
    BillView requestBill() {
        AuthenticatedUser diner = currentUser.require();
        return BillView.of(billing.request(diner), me(diner));
    }

    @Operation(summary = "Choose how the table splits the bill: NONE, EQUAL (ways) or BY_ITEMS (sharedBy)")
    @PutMapping("/api/v1/diner/bill/split")
    @PreAuthorize("hasRole('DINER')")
    BillView dinerSplit(@Valid @RequestBody SplitBody body) {
        AuthenticatedUser diner = currentUser.require();
        return BillView.of(billing.splitForDiner(diner, body.toRequest()), me(diner));
    }

    // ---- staff ----

    @Operation(summary = "Bills, oldest first; filter by status, or only those a diner asked for")
    @GetMapping("/api/v1/bills")
    @PreAuthorize("hasAnyRole('WAITER', 'OWNER')")
    PageResponse<BillSummary> list(@RequestParam(required = false) Bill.Status status,
            @RequestParam(defaultValue = "false") boolean requested,
            @PageableDefault(size = 50, sort = "createdAt", direction = Sort.Direction.ASC) Pageable pageable) {
        return PageResponse.of(billing.list(currentUser.requireRestaurantId(), status, requested, pageable),
                BillSummary::of);
    }

    @Operation(summary = "A table session's bill")
    @GetMapping("/api/v1/table-sessions/{sessionId}/bill")
    @PreAuthorize("hasAnyRole('WAITER', 'OWNER')")
    BillView staffBill(@PathVariable UUID sessionId) {
        return BillView.of(billing.forStaff(currentUser.require(), sessionId), null);
    }

    @Operation(summary = "Set the split on the table's behalf")
    @PutMapping("/api/v1/table-sessions/{sessionId}/bill/split")
    @PreAuthorize("hasAnyRole('WAITER', 'OWNER')")
    BillView staffSplit(@PathVariable UUID sessionId, @Valid @RequestBody SplitBody body) {
        return BillView.of(billing.split(currentUser.require(), sessionId, body.toRequest()), null);
    }

    /** @param serveReadyOrders also mark the table's READY orders SERVED, in the same action */
    record PaidBody(Boolean serveReadyOrders) {
    }

    @Operation(summary = "Record that the table paid at the counter (no payment integration). Orders still with the "
            + "kitchen block it; READY orders block it unless serveReadyOrders is true, which marks them SERVED in "
            + "the same action. Closes the table session. Repeating it returns the paid bill "
            + "(header Idempotent-Replayed: true)")
    @PostMapping("/api/v1/table-sessions/{sessionId}/bill/paid")
    @PreAuthorize("hasAnyRole('WAITER', 'OWNER')")
    ResponseEntity<BillView> markPaid(@PathVariable UUID sessionId, @RequestBody(required = false) PaidBody body) {
        Billing.Payment payment = billing.markPaid(currentUser.require(), sessionId,
                body != null && Boolean.TRUE.equals(body.serveReadyOrders()));
        return ResponseEntity.ok().header("Idempotent-Replayed", String.valueOf(payment.replayed()))
                .body(BillView.of(payment.statement(), null));
    }

    private UUID me(AuthenticatedUser diner) {
        return sessions.requireSeat(diner, false).sessionDinerId();
    }
}
