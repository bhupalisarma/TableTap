package com.tabletap.catalog.internal.menu;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.tabletap.common.tenant.RestaurantId;

/**
 * A dish or drink. Prices are in paise. Stock is optional: {@code null} means not tracked.
 *
 * <p>Stock is mapped read-only. It is changed only by conditional SQL updates ({@link StockService}),
 * so saving an item edited through the ORM can never overwrite a concurrent reservation's decrement.
 */
@Entity
@Table(schema = "catalog", name = "menu_items")
public class MenuItem {

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false, updatable = false)
    private UUID restaurantId;

    @Column(name = "category_id", nullable = false)
    private UUID categoryId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "price_paise", nullable = false)
    private long pricePaise;

    @Column(nullable = false)
    private boolean available;

    /** Vegetarian; null when not stated. */
    private Boolean veg;

    @Column(insertable = true, updatable = false)
    private Integer stock;

    @Column(nullable = false)
    private boolean archived;

    @Column(nullable = false)
    private int position;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MenuItem() {
    }

    MenuItem(RestaurantId restaurantId, UUID categoryId, Details details, boolean available, Integer stock, Instant now) {
        this.id = UUID.randomUUID();
        this.restaurantId = restaurantId.value();
        this.available = available;
        this.stock = stock;
        this.createdAt = now;
        apply(categoryId, details, now);
    }

    /** The fields an owner edits together. */
    record Details(String name, String description, long pricePaise, int position) {
    }

    public UUID id() {
        return id;
    }

    public UUID categoryId() {
        return categoryId;
    }

    public String name() {
        return name;
    }

    public String description() {
        return description;
    }

    public long pricePaise() {
        return pricePaise;
    }

    /** The owner's switch, independent of stock. */
    public boolean available() {
        return available;
    }

    public Boolean veg() {
        return veg;
    }

    public Integer stock() {
        return stock;
    }

    public boolean archived() {
        return archived;
    }

    public int position() {
        return position;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    /** Whether diners can order it right now. */
    public boolean orderable() {
        return orderable(available, archived, stock);
    }

    static boolean orderable(boolean available, boolean archived, Integer stock) {
        return available && !archived && (stock == null || stock > 0);
    }

    void apply(UUID categoryId, Details details, Instant now) {
        this.categoryId = categoryId;
        this.name = details.name();
        this.description = details.description();
        this.pricePaise = details.pricePaise();
        this.position = details.position();
        this.updatedAt = now;
    }

    void setVeg(Boolean veg, Instant now) {
        this.veg = veg;
        this.updatedAt = now;
    }

    void setAvailable(boolean available, Instant now) {
        this.available = available;
        this.updatedAt = now;
    }

    void archive(Instant now) {
        this.archived = true;
        this.updatedAt = now;
    }
}
