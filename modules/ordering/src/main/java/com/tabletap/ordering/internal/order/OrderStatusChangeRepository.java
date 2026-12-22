package com.tabletap.ordering.internal.order;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface OrderStatusChangeRepository extends JpaRepository<OrderStatusChange, Long> {

    @Query("select h from OrderStatusChange h where h.orderId = :orderId and h.restaurantId = :restaurantId order by h.id")
    List<OrderStatusChange> history(UUID orderId, UUID restaurantId);
}
