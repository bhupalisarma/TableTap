package com.tabletap.identity.internal.staff;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Every tenant-scoped query takes the restaurant ID; lookups by ID alone are not offered. */
public interface StaffUserRepository extends JpaRepository<StaffUser, UUID> {

    Optional<StaffUser> findByEmail(String email);

    boolean existsByEmail(String email);

    Optional<StaffUser> findByIdAndRestaurantId(UUID id, UUID restaurantId);

    Page<StaffUser> findByRestaurantId(UUID restaurantId, Pageable pageable);

    boolean existsByRestaurantIdAndEmailAndActiveTrue(UUID restaurantId, String email);
}
