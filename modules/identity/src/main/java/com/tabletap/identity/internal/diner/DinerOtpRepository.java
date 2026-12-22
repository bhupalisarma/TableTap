package com.tabletap.identity.internal.diner;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface DinerOtpRepository extends JpaRepository<DinerOtp, UUID> {

    Optional<DinerOtp> findFirstByRestaurantIdAndEmailOrderByCreatedAtDesc(UUID restaurantId, String email);

    /**
     * The most recent code for this diner and restaurant, row-locked: concurrent guesses are serialised,
     * so the attempt limit cannot be bypassed by sending guesses in parallel.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<DinerOtp> findFirstWithLockByRestaurantIdAndEmailOrderByCreatedAtDesc(UUID restaurantId, String email);

    List<DinerOtp> findByRestaurantIdAndEmailAndStatus(UUID restaurantId, String email, DinerOtp.Status status);
}
