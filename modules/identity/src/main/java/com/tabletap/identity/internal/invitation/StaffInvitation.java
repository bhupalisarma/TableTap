package com.tabletap.identity.internal.invitation;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.tabletap.common.security.Role;

/** An invitation for someone to join a restaurant's staff with a given role. Single use. */
@Entity
@Table(schema = "identity", name = "staff_invitations")
public class StaffInvitation {

    public enum Status { PENDING, ACCEPTED, REVOKED }

    /** What clients see: a pending invitation past its expiry shows as EXPIRED. */
    public enum DisplayStatus { PENDING, ACCEPTED, REVOKED, EXPIRED }

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false)
    private UUID restaurantId;

    @Column(nullable = false)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(name = "token_hash", nullable = false)
    private String tokenHash;

    @Column(name = "invited_by", nullable = false)
    private UUID invitedBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    protected StaffInvitation() {
    }

    StaffInvitation(UUID restaurantId, String email, Role role, String tokenHash, UUID invitedBy, Instant now,
            Instant expiresAt) {
        if (role != Role.KITCHEN && role != Role.WAITER) {
            throw new IllegalArgumentException("Only KITCHEN or WAITER can be invited");
        }
        this.id = UUID.randomUUID();
        this.restaurantId = restaurantId;
        this.email = email;
        this.role = role;
        this.tokenHash = tokenHash;
        this.invitedBy = invitedBy;
        this.status = Status.PENDING;
        this.createdAt = now;
        this.expiresAt = expiresAt;
    }

    boolean isUsable(Instant now) {
        return status == Status.PENDING && now.isBefore(expiresAt);
    }

    void accept(Instant now) {
        this.status = Status.ACCEPTED;
        this.acceptedAt = now;
    }

    void revoke() {
        this.status = Status.REVOKED;
    }

    public DisplayStatus displayStatus(Instant now) {
        if (status == Status.PENDING && !now.isBefore(expiresAt)) {
            return DisplayStatus.EXPIRED;
        }
        return DisplayStatus.valueOf(status.name());
    }

    public UUID id() {
        return id;
    }

    public UUID restaurantId() {
        return restaurantId;
    }

    public String email() {
        return email;
    }

    public Role role() {
        return role;
    }

    public Status status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant expiresAt() {
        return expiresAt;
    }
}
