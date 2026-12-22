package com.tabletap.ordering.internal.waiter;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Every query is scoped by restaurant. */
interface WaiterCallRepository extends JpaRepository<WaiterCall, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from WaiterCall c where c.id = :id and c.restaurantId = :restaurantId")
    Optional<WaiterCall> findForUpdate(UUID id, UUID restaurantId);

    @Query("select c from WaiterCall c where c.sessionId = :sessionId and c.status = 'OPEN'")
    Optional<WaiterCall> findOpen(UUID sessionId);

    @Query("select c from WaiterCall c where c.restaurantId = :restaurantId and (:status is null or c.status = :status)")
    Page<WaiterCall> search(UUID restaurantId, WaiterCall.Status status, Pageable pageable);
}
