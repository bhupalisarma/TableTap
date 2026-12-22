package com.tabletap.catalog.internal.menu;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Every query is scoped by restaurant. */
interface MenuItemRepository extends JpaRepository<MenuItem, UUID> {

    @Query("select i from MenuItem i where i.id = :id and i.restaurantId = :restaurantId and i.archived = false")
    Optional<MenuItem> findLive(UUID id, UUID restaurantId);

    /**
     * Locks the row, so stock reservations wait while the owner changes the item: availability before
     * and after the change is then exact, and the right event is published.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from MenuItem i where i.id = :id and i.restaurantId = :restaurantId and i.archived = false")
    Optional<MenuItem> findLiveForUpdate(UUID id, UUID restaurantId);

    @Query("select i from MenuItem i where i.restaurantId = :restaurantId and i.archived = false "
            + "and (:categoryId is null or i.categoryId = :categoryId)")
    Page<MenuItem> findLive(UUID restaurantId, UUID categoryId, Pageable pageable);

    @Query("select i from MenuItem i where i.restaurantId = :restaurantId and i.archived = false "
            + "order by i.position, lower(i.name)")
    List<MenuItem> findLiveOrdered(UUID restaurantId);

    @Query("select count(i) > 0 from MenuItem i where i.restaurantId = :restaurantId and i.archived = false "
            + "and i.categoryId = :categoryId")
    boolean categoryHasItems(UUID restaurantId, UUID categoryId);

    @Query("select count(i) > 0 from MenuItem i where i.restaurantId = :restaurantId and i.archived = false "
            + "and lower(i.name) = lower(:name) and i.id <> :exceptId")
    boolean nameTaken(UUID restaurantId, String name, UUID exceptId);
}
