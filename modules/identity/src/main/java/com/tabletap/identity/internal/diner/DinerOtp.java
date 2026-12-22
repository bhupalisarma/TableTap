package com.tabletap.identity.internal.diner;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A one-time code sent to a diner, valid for one table. Holds the rules: it expires, it is single use,
 * and it locks after too many wrong guesses.
 */
@Entity
@Table(schema = "identity", name = "diner_otps")
public class DinerOtp {

    public enum Status { PENDING, VERIFIED, LOCKED, SUPERSEDED }

    public enum Outcome { VERIFIED, WRONG_CODE, EXPIRED, LOCKED, NOT_PENDING }

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false)
    private UUID restaurantId;

    @Column(name = "table_id", nullable = false)
    private UUID tableId;

    @Column(nullable = false)
    private String email;

    @Column(name = "code_hash", nullable = false)
    private String codeHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected DinerOtp() {
    }

    /** The hash is computed from the ID, so the ID is chosen first. */
    DinerOtp(UUID id, UUID restaurantId, UUID tableId, String email, String codeHash, Instant now, Instant expiresAt) {
        this.id = id;
        this.restaurantId = restaurantId;
        this.tableId = tableId;
        this.email = email;
        this.codeHash = codeHash;
        this.status = Status.PENDING;
        this.attempts = 0;
        this.createdAt = now;
        this.expiresAt = expiresAt;
    }

    /**
     * Checks a guess. A wrong guess counts towards {@code maxAttempts}; reaching it locks the code for
     * good, even if the right code is sent afterwards.
     *
     * @param presentedHash hash of the guess, computed with this OTP's ID
     */
    Outcome verify(String presentedHash, Instant now, int maxAttempts) {
        switch (status) {
            case LOCKED -> {
                return Outcome.LOCKED;
            }
            case VERIFIED, SUPERSEDED -> {
                return Outcome.NOT_PENDING;
            }
            case PENDING -> {
                // checked below
            }
        }
        if (!now.isBefore(expiresAt)) {
            return Outcome.EXPIRED;
        }
        if (OtpCodes.matches(codeHash, presentedHash)) {
            status = Status.VERIFIED;
            return Outcome.VERIFIED;
        }
        attempts++;
        if (attempts >= maxAttempts) {
            status = Status.LOCKED;
            return Outcome.LOCKED;
        }
        return Outcome.WRONG_CODE;
    }

    void supersede() {
        if (status == Status.PENDING) {
            status = Status.SUPERSEDED;
        }
    }

    UUID id() {
        return id;
    }

    UUID tableId() {
        return tableId;
    }

    Status status() {
        return status;
    }

    int attempts() {
        return attempts;
    }

    Instant createdAt() {
        return createdAt;
    }

    Instant expiresAt() {
        return expiresAt;
    }
}
