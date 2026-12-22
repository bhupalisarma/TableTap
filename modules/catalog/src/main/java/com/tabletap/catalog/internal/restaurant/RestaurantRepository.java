package com.tabletap.catalog.internal.restaurant;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RestaurantRepository extends JpaRepository<Restaurant, UUID> {
}
