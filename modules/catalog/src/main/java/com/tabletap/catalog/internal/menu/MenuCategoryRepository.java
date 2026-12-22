package com.tabletap.catalog.internal.menu;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Every query is scoped by restaurant. */
interface MenuCategoryRepository extends JpaRepository<MenuCategory, UUID> {

    @Query("select c from MenuCategory c where c.id = :id and c.restaurantId = :restaurantId and c.archived = false")
    Optional<MenuCategory> findLive(UUID id, UUID restaurantId);

    @Query("select c from MenuCategory c where c.restaurantId = :restaurantId and c.archived = false")
    Page<MenuCategory> findLive(UUID restaurantId, Pageable pageable);

    @Query("select c from MenuCategory c where c.restaurantId = :restaurantId and c.archived = false "
            + "order by c.position, lower(c.name)")
    List<MenuCategory> findLiveOrdered(UUID restaurantId);

    @Query("select count(c) > 0 from MenuCategory c where c.restaurantId = :restaurantId and c.archived = false "
            + "and lower(c.name) = lower(:name) and c.id <> :exceptId")
    boolean nameTaken(UUID restaurantId, String name, UUID exceptId);
}
