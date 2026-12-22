package com.tabletap.common.events.identity;

import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * An owner signed up and a restaurant ID was assigned. The catalog module creates the restaurant record
 * from this (Phase 2). The restaurant ID is in the envelope.
 */
@EventType(name = "RestaurantRegistered", version = 1)
public record RestaurantRegistered(String restaurantName, UUID ownerUserId) implements DomainEvent {
}
