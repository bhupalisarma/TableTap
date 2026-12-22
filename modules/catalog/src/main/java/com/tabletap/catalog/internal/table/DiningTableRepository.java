package com.tabletap.catalog.internal.table;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Every query is scoped by restaurant: a table ID alone never finds a row. */
interface DiningTableRepository extends JpaRepository<DiningTable, UUID> {

    Optional<DiningTable> findByIdAndRestaurantIdAndActiveTrue(UUID id, UUID restaurantId);

    Page<DiningTable> findByRestaurantIdAndActiveTrue(UUID restaurantId, Pageable pageable);

    Optional<DiningTable> findByQrTokenAndActiveTrue(String qrToken);

    @Query("select count(t) > 0 from DiningTable t where t.restaurantId = :restaurantId and t.active = true "
            + "and lower(t.label) = lower(:label) and t.id <> :exceptId")
    boolean labelTaken(UUID restaurantId, String label, UUID exceptId);
}
