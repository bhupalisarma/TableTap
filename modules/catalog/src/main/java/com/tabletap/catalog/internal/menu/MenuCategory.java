package com.tabletap.catalog.internal.menu;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.tabletap.common.tenant.RestaurantId;

/** A section of the menu ("Starters"). Removed categories are archived, not deleted. */
@Entity
@Table(schema = "catalog", name = "menu_categories")
public class MenuCategory {

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false, updatable = false)
    private UUID restaurantId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private int position;

    @Column(nullable = false)
    private boolean archived;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected MenuCategory() {
    }

    MenuCategory(RestaurantId restaurantId, String name, int position, Instant now) {
        this.id = UUID.randomUUID();
        this.restaurantId = restaurantId.value();
        this.name = name;
        this.position = position;
        this.createdAt = now;
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public int position() {
        return position;
    }

    void update(String name, int position) {
        this.name = name;
        this.position = position;
    }

    void archive() {
        this.archived = true;
    }
}
