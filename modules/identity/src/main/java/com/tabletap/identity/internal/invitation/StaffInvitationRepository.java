package com.tabletap.identity.internal.invitation;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface StaffInvitationRepository extends JpaRepository<StaffInvitation, UUID> {

    Optional<StaffInvitation> findByTokenHash(String tokenHash);

    /** Row lock, so an invitation can be accepted only once even under concurrent requests. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from StaffInvitation i where i.tokenHash = :hash")
    Optional<StaffInvitation> findByTokenHashForUpdate(@Param("hash") String hash);

    Optional<StaffInvitation> findByIdAndRestaurantId(UUID id, UUID restaurantId);

    Optional<StaffInvitation> findByRestaurantIdAndEmailAndStatus(UUID restaurantId, String email,
            StaffInvitation.Status status);

    Page<StaffInvitation> findByRestaurantId(UUID restaurantId, Pageable pageable);
}
