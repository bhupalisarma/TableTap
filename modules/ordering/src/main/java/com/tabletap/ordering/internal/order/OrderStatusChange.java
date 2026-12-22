package com.tabletap.ordering.internal.order;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.tabletap.common.events.ordering.OrderStatus;

/** One entry of an order's history: who moved it where, and when. Never changed. */
@Entity
@Table(schema = "ordering", name = "order_status_history")
public class OrderStatusChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "restaurant_id", nullable = false, updatable = false)
    private UUID restaurantId;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", updatable = false)
    private OrderStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, updatable = false)
    private OrderStatus toStatus;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private UUID actorId;

    @Column(name = "actor_role", nullable = false, updatable = false)
    private String actorRole;

    @Column(updatable = false)
    private String reason;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;

    protected OrderStatusChange() {
    }

    OrderStatusChange(UUID restaurantId, UUID orderId, OrderStatus from, OrderStatus to, UUID actorId, String actorRole,
            String reason, Instant at) {
        this.restaurantId = restaurantId;
        this.orderId = orderId;
        this.fromStatus = from;
        this.toStatus = to;
        this.actorId = actorId;
        this.actorRole = actorRole;
        this.reason = reason;
        this.changedAt = at;
    }

    public OrderStatus fromStatus() {
        return fromStatus;
    }

    public OrderStatus toStatus() {
        return toStatus;
    }

    public UUID actorId() {
        return actorId;
    }

    public String actorRole() {
        return actorRole;
    }

    public String reason() {
        return reason;
    }

    public Instant changedAt() {
        return changedAt;
    }
}
