package com.tabletap.catalog.internal.table;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.tabletap.common.tenant.RestaurantId;

/** A table in a restaurant, with the token printed in its QR code. */
@Entity
@Table(schema = "catalog", name = "tables")
public class DiningTable {

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false, updatable = false)
    private UUID restaurantId;

    @Column(nullable = false)
    private String label;

    @Column(name = "qr_token", nullable = false)
    private String qrToken;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "token_rotated_at", nullable = false)
    private Instant tokenRotatedAt;

    @Column(name = "token_generation", nullable = false)
    private long tokenGeneration;

    protected DiningTable() {
    }

    DiningTable(RestaurantId restaurantId, String label, String qrToken, Instant now) {
        this.id = UUID.randomUUID();
        this.restaurantId = restaurantId.value();
        this.label = label;
        this.qrToken = qrToken;
        this.active = true;
        this.createdAt = now;
        this.tokenRotatedAt = now;
        this.tokenGeneration = 1;
    }

    public UUID id() {
        return id;
    }

    public RestaurantId restaurantId() {
        return RestaurantId.of(restaurantId);
    }

    public String label() {
        return label;
    }

    public String qrToken() {
        return qrToken;
    }

    public boolean active() {
        return active;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant tokenRotatedAt() {
        return tokenRotatedAt;
    }

    /** Starts at 1; incremented by every rotation. */
    public long tokenGeneration() {
        return tokenGeneration;
    }

    void relabel(String label) {
        this.label = label;
    }

    /** The old token stops working immediately: QR codes printed with it lead nowhere. */
    void rotateToken(String newToken, Instant now) {
        this.qrToken = newToken;
        this.tokenRotatedAt = now;
        this.tokenGeneration++;
    }

    /** Removed tables keep their row (history) but their QR code stops working. */
    void deactivate() {
        this.active = false;
    }
}
