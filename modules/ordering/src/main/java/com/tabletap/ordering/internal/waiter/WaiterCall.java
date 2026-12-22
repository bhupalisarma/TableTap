package com.tabletap.ordering.internal.waiter;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A diner's "call waiter" request. Inserted with SQL (see WaiterCalls), acknowledged through the ORM. */
@Entity
@Table(schema = "ordering", name = "waiter_calls")
public class WaiterCall {

    public enum Status { OPEN, ACKNOWLEDGED, CANCELLED }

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

    @Column(updatable = false)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    @Column(name = "acknowledged_by")
    private UUID acknowledgedBy;

    protected WaiterCall() {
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

    public String note() {
        return note;
    }

    public Status status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant acknowledgedAt() {
        return acknowledgedAt;
    }

    public UUID acknowledgedBy() {
        return acknowledgedBy;
    }

    void acknowledge(UUID by, Instant now) {
        this.status = Status.ACKNOWLEDGED;
        this.acknowledgedBy = by;
        this.acknowledgedAt = now;
    }
}
