package com.tabletap.common.events.catalog;

import java.util.Objects;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A restaurant's name, as catalog holds it: sent when catalog creates the restaurant and whenever the owner
 * renames it. Identity keeps a copy, to name the inviting restaurant on invitation screens without reading
 * catalog's data. The restaurant ID is in the envelope.
 *
 * @param version increases with every change (catalog's menu version of the restaurant at the time): a copy
 *                keeps the name with the highest version, so a late event never brings back an old name
 */
@EventType(name = "RestaurantNamed", version = 1)
public record RestaurantNamed(String name, long version) implements DomainEvent {

    public RestaurantNamed {
        Objects.requireNonNull(name, "name");
    }
}
