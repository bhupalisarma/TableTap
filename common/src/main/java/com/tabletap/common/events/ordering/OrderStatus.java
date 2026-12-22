package com.tabletap.common.events.ordering;

/**
 * Order lifecycle. {@code PLACED → ACCEPTED → PREPARING → READY → SERVED}, plus {@code REJECTED} (from
 * PLACED only) and {@code CANCELLED} (before PREPARING). The rules live in the ordering module.
 */
public enum OrderStatus {
    PLACED, ACCEPTED, PREPARING, READY, SERVED, REJECTED, CANCELLED;

    /** No further change is possible. */
    public boolean isFinal() {
        return this == SERVED || this == REJECTED || this == CANCELLED;
    }

    /** The order never went ahead: it is not billed and its stock is released. */
    public boolean isVoid() {
        return this == REJECTED || this == CANCELLED;
    }
}
