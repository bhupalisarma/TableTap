package com.tabletap.ordering.internal.order;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.tabletap.common.events.ordering.OrderStatus;

/** Every query is scoped by restaurant. */
interface OrderRepository extends JpaRepository<Order, UUID> {

    Optional<Order> findByIdAndRestaurantId(UUID id, UUID restaurantId);

    /** Transitions lock the order, so two people acting at once are applied one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id and o.restaurantId = :restaurantId")
    Optional<Order> findForUpdate(UUID id, UUID restaurantId);

    /** Placed in [from, to): from inclusive, to exclusive. */
    @Query("select o from Order o where o.restaurantId = :restaurantId and o.status in :statuses "
            + "and (:sessionId is null or o.sessionId = :sessionId) "
            + "and o.createdAt >= :from and o.createdAt < :to")
    Page<Order> search(UUID restaurantId, Collection<OrderStatus> statuses, UUID sessionId, Instant from, Instant to,
            Pageable pageable);

    /** Orders per status placed in [from, to), as [status, count] pairs; statuses with none are left out. */
    @Query("select o.status, count(o) from Order o where o.restaurantId = :restaurantId "
            + "and o.createdAt >= :from and o.createdAt < :to group by o.status")
    List<Object[]> countByStatus(UUID restaurantId, Instant from, Instant to);

    @Query("select o from Order o where o.restaurantId = :restaurantId and o.sessionId = :sessionId order by o.createdAt")
    List<Order> findBySession(UUID restaurantId, UUID sessionId);
}
