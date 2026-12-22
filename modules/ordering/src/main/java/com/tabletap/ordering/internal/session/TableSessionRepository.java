package com.tabletap.ordering.internal.session;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Every query is scoped by restaurant. */
public interface TableSessionRepository extends JpaRepository<TableSession, UUID> {

    Optional<TableSession> findByIdAndRestaurantId(UUID id, UUID restaurantId);

    /** Closing takes this lock; placing an order takes the shared one, so the two never interleave. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TableSession s where s.id = :id and s.restaurantId = :restaurantId")
    Optional<TableSession> findForUpdate(UUID id, UUID restaurantId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select s from TableSession s where s.id = :id and s.restaurantId = :restaurantId")
    Optional<TableSession> findForShare(UUID id, UUID restaurantId);

    @Query("select s from TableSession s where s.restaurantId = :restaurantId and (:status is null or s.status = :status)")
    Page<TableSession> findAll(UUID restaurantId, TableSession.Status status, Pageable pageable);
}
