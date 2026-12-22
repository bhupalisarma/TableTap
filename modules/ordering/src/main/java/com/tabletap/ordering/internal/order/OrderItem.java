package com.tabletap.ordering.internal.order;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One line of an order, with the name and price copied at placement. */
@Entity
@Table(schema = "ordering", name = "order_items")
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(nullable = false, updatable = false)
    private String name;

    @Column(name = "unit_price_paise", nullable = false, updatable = false)
    private long unitPricePaise;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Column(updatable = false)
    private String note;

    @Column(name = "line_total_paise", nullable = false, updatable = false)
    private long lineTotalPaise;

    @Column(nullable = false, updatable = false)
    private int position;

    protected OrderItem() {
    }

    OrderItem(UUID itemId, String name, long unitPricePaise, int quantity, String note, int position) {
        this.itemId = itemId;
        this.name = name;
        this.unitPricePaise = unitPricePaise;
        this.quantity = quantity;
        this.note = note;
        this.lineTotalPaise = Math.multiplyExact(unitPricePaise, quantity);
        this.position = position;
    }

    public UUID itemId() {
        return itemId;
    }

    public String name() {
        return name;
    }

    public long unitPricePaise() {
        return unitPricePaise;
    }

    public int quantity() {
        return quantity;
    }

    public String note() {
        return note;
    }

    public long lineTotalPaise() {
        return lineTotalPaise;
    }
}
