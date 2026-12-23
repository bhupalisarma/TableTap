package com.tabletap.ordering.internal.billing;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.tabletap.common.security.AuthenticatedUser;

/** A table session's bill. Created with SQL (see Billing); changed through the ORM under the session lock. */
@Entity
@Table(schema = "ordering", name = "bills")
public class Bill {

    public enum Status { OPEN, PAID }

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false, updatable = false)
    private UUID restaurantId;

    @Column(name = "session_id", nullable = false, updatable = false)
    private UUID sessionId;

    @Column(name = "table_id", nullable = false, updatable = false)
    private UUID tableId;

    @Column(name = "table_label", nullable = false, updatable = false)
    private String tableLabel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Enumerated(EnumType.STRING)
    @Column(name = "split_mode", nullable = false)
    private BillSplit.Mode splitMode;

    @Column(name = "split_ways")
    private Integer splitWays;

    @Column(name = "split_version", nullable = false)
    private int splitVersion;

    @Column(name = "requested_at")
    private Instant requestedAt;

    @Column(name = "requested_by_role")
    private String requestedByRole;

    @Column(name = "total_paise")
    private Long totalPaise;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "paid_by")
    private UUID paidBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Bill() {
    }

    public UUID id() {
        return id;
    }

    public UUID sessionId() {
        return sessionId;
    }

    public UUID tableId() {
        return tableId;
    }

    public String tableLabel() {
        return tableLabel;
    }

    public Status status() {
        return status;
    }

    public boolean isPaid() {
        return status == Status.PAID;
    }

    public BillSplit.Mode splitMode() {
        return splitMode;
    }

    public Integer splitWays() {
        return splitWays;
    }

    /** Increases with every split change; clients send the version they saw (optimistic concurrency). */
    public int splitVersion() {
        return splitVersion;
    }

    public Instant requestedAt() {
        return requestedAt;
    }

    public Long totalPaise() {
        return totalPaise;
    }

    public Instant paidAt() {
        return paidAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    /** @return true the first time only */
    boolean markRequested(AuthenticatedUser by, Instant now) {
        if (requestedAt != null) {
            return false;
        }
        requestedAt = now;
        requestedByRole = by.role().name();
        return true;
    }

    void split(BillSplit.Mode mode, Integer ways) {
        this.splitMode = mode;
        this.splitWays = mode == BillSplit.Mode.EQUAL ? ways : null;
        this.splitVersion++;
    }

    void markPaid(long total, AuthenticatedUser by, Instant now) {
        status = Status.PAID;
        totalPaise = total;
        paidAt = now;
        paidBy = by.subjectId();
    }
}
