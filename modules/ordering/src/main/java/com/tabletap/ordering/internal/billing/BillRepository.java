package com.tabletap.ordering.internal.billing;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Every query is scoped by restaurant. */
interface BillRepository extends JpaRepository<Bill, UUID> {

    Optional<Bill> findBySessionIdAndRestaurantId(UUID sessionId, UUID restaurantId);

    @Query("""
            select b from Bill b where b.restaurantId = :restaurantId
            and (:status is null or b.status = :status) and (:requested = false or b.requestedAt is not null)""")
    Page<Bill> search(UUID restaurantId, Bill.Status status, boolean requested, Pageable pageable);
}
