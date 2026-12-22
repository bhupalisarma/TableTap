package com.tabletap.catalog.internal.restaurant;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A restaurant: the tenant. Created when identity announces a sign-up; the ID comes from identity. */
@Entity
@Table(schema = "catalog", name = "restaurants")
public class Restaurant {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private UUID ownerUserId;

    /** Maintained only by {@link MenuVersions}' atomic increment, never written through the ORM. */
    @Column(name = "menu_version", insertable = false, updatable = false)
    private long menuVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Restaurant() {
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public UUID ownerUserId() {
        return ownerUserId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public void rename(String name, Instant now) {
        this.name = name;
        this.updatedAt = now;
    }
}
