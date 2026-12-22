package com.tabletap.ordering.internal.session;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface SessionDinerRepository extends JpaRepository<SessionDiner, UUID> {

    Optional<SessionDiner> findByTokenId(String tokenId);

    @Query("select count(d) from SessionDiner d where d.sessionId = :sessionId")
    long countBySession(UUID sessionId);
}
