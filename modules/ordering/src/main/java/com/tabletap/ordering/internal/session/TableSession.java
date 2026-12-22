package com.tabletap.ordering.internal.session;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.tenant.RestaurantId;

/** A party's visit to a table. Created by the first diner to join; inserted with SQL (see TableSessions). */
@Entity
@Table(schema = "ordering", name = "table_sessions")
public class TableSession {

    public enum Status { OPEN, CLOSED }

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false, updatable = false)
    private UUID restaurantId;

    @Column(name = "table_id", nullable = false, updatable = false)
    private UUID tableId;

    @Column(name = "table_label", nullable = false, updatable = false)
    private String tableLabel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "closed_by")
    private UUID closedBy;

    @Column(name = "closed_by_role")
    private String closedByRole;

    protected TableSession() {
    }

    public UUID id() {
        return id;
    }

    public RestaurantId restaurantId() {
        return RestaurantId.of(restaurantId);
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

    public boolean isOpen() {
        return status == Status.OPEN;
    }

    public Instant openedAt() {
        return openedAt;
    }

    public Instant closedAt() {
        return closedAt;
    }

    void close(AuthenticatedUser by, Instant now) {
        this.status = Status.CLOSED;
        this.closedAt = now;
        this.closedBy = by.subjectId();
        this.closedByRole = by.role().name();
    }
}
