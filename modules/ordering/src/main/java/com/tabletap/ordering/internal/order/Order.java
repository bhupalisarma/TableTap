package com.tabletap.ordering.internal.order;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.tenant.RestaurantId;

/** An order at a table session. Its ID doubles as the stock reservation ID in the catalog. */
@Entity
@Table(schema = "ordering", name = "orders")
public class Order {

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false, updatable = false)
    private UUID restaurantId;

    @Column(name = "session_id", nullable = false, updatable = false)
    private UUID sessionId;

    @Column(name = "session_diner_id", nullable = false, updatable = false)
    private UUID sessionDinerId;

    @Column(name = "diner_id", nullable = false, updatable = false)
    private UUID dinerId;

    /** 1, 2, 3... per restaurant, in placement order (DR-037). */
    @Column(name = "number", nullable = false, updatable = false)
    private long number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    @Column(name = "total_paise", nullable = false, updatable = false)
    private long totalPaise;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(cascade = CascadeType.PERSIST, fetch = FetchType.EAGER) // every view shows the lines; batch-fetched
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    @OrderBy("position")
    private List<OrderItem> items = new ArrayList<>();

    protected Order() {
    }

    Order(UUID id, long number, RestaurantId restaurantId, UUID sessionId, UUID sessionDinerId, UUID dinerId,
            List<OrderItem> items, Instant now) {
        this.id = id;
        this.number = number;
        this.restaurantId = restaurantId.value();
        this.sessionId = sessionId;
        this.sessionDinerId = sessionDinerId;
        this.dinerId = dinerId;
        this.status = OrderStatus.PLACED;
        this.items = new ArrayList<>(items);
        this.totalPaise = items.stream().mapToLong(OrderItem::lineTotalPaise).reduce(0, Math::addExact);
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID id() {
        return id;
    }

    public long number() {
        return number;
    }

    public RestaurantId restaurantId() {
        return RestaurantId.of(restaurantId);
    }

    public UUID sessionId() {
        return sessionId;
    }

    public UUID dinerId() {
        return dinerId;
    }

    public OrderStatus status() {
        return status;
    }

    public long totalPaise() {
        return totalPaise;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public List<OrderItem> items() {
        return List.copyOf(items);
    }

    /** Applies a transition already checked against {@link OrderStateMachine}. */
    void moveTo(OrderStatus to, Instant now) {
        if (!OrderStateMachine.canMove(status, to)) {
            throw new IllegalStateException(status + " -> " + to);
        }
        this.status = to;
        this.updatedAt = now;
    }
}
