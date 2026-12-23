package com.tabletap.identity.internal.staff;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.tabletap.common.security.Role;
import com.tabletap.common.tenant.RestaurantId;

/** A staff account (owner, kitchen or waiter). Belongs to exactly one restaurant. */
@Entity
@Table(schema = "identity", name = "staff_users")
public class StaffUser {

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false)
    private UUID restaurantId;

    @Column(nullable = false)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected StaffUser() {
    }

    public StaffUser(RestaurantId restaurantId, String email, String passwordHash, String displayName, Role role,
            Instant now) {
        if (!role.isStaff()) {
            throw new IllegalArgumentException("not a staff role: " + role);
        }
        this.id = UUID.randomUUID();
        this.restaurantId = restaurantId.value();
        this.email = email;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.role = role;
        this.active = true;
        this.createdAt = now;
    }

    public void deactivate() {
        this.active = false;
    }

    /** Same account, email, role and password; refresh tokens revoked at deactivation stay revoked. */
    public void reactivate() {
        this.active = true;
    }

    public UUID id() {
        return id;
    }

    public RestaurantId restaurantId() {
        return RestaurantId.of(restaurantId);
    }

    public String email() {
        return email;
    }

    public String passwordHash() {
        return passwordHash;
    }

    public String displayName() {
        return displayName;
    }

    public Role role() {
        return role;
    }

    public boolean active() {
        return active;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
