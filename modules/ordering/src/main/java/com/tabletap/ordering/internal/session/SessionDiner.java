package com.tabletap.ordering.internal.session;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A diner's access token, bound to the one session it joined. Inserted with SQL (see TableSessions). */
@Entity
@Table(schema = "ordering", name = "session_diners")
public class SessionDiner {

    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false, updatable = false)
    private UUID restaurantId;

    @Column(name = "session_id", nullable = false, updatable = false)
    private UUID sessionId;

    @Column(name = "diner_id", nullable = false, updatable = false)
    private UUID dinerId;

    @Column(name = "token_id", nullable = false, updatable = false)
    private String tokenId;

    @Column(name = "table_generation", nullable = false, updatable = false)
    private long tableGeneration;

    @Column(name = "joined_at", nullable = false, updatable = false)
    private Instant joinedAt;

    protected SessionDiner() {
    }

    public UUID id() {
        return id;
    }

    public UUID restaurantId() {
        return restaurantId;
    }

    public UUID sessionId() {
        return sessionId;
    }

    public UUID dinerId() {
        return dinerId;
    }
}
