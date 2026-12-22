package com.tabletap.common.tenant;

import java.util.Objects;
import java.util.UUID;

/** Identifies a tenant. Every read and write is scoped by one. */
public record RestaurantId(UUID value) {

    public RestaurantId {
        Objects.requireNonNull(value, "value");
    }

    public static RestaurantId of(UUID value) {
        return new RestaurantId(value);
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
