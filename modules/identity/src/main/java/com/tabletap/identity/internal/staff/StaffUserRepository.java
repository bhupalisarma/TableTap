package com.tabletap.identity.internal.staff;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Every tenant-scoped query takes the restaurant ID; lookups by ID alone are not offered. */
public interface StaffUserRepository extends JpaRepository<StaffUser, UUID> {

    Optional<StaffUser> findByEmail(String email);

    boolean existsByEmail(String email);

    Optional<StaffUser> findByIdAndRestaurantId(UUID id, UUID restaurantId);

    Page<StaffUser> findByRestaurantId(UUID restaurantId, Pageable pageable);

    /** Locks the row until the transaction ends, so concurrent changes to one account run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from StaffUser u where u.id = :id and u.restaurantId = :restaurantId")
    Optional<StaffUser> findForUpdate(UUID id, UUID restaurantId);

    boolean existsByRestaurantIdAndEmailAndActiveTrue(UUID restaurantId, String email);

    boolean existsByRestaurantIdAndEmailAndActiveFalse(UUID restaurantId, String email);
}
