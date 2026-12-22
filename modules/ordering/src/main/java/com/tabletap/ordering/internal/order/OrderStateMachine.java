package com.tabletap.ordering.internal.order;

import static com.tabletap.common.events.ordering.OrderStatus.ACCEPTED;
import static com.tabletap.common.events.ordering.OrderStatus.CANCELLED;
import static com.tabletap.common.events.ordering.OrderStatus.PLACED;
import static com.tabletap.common.events.ordering.OrderStatus.PREPARING;
import static com.tabletap.common.events.ordering.OrderStatus.READY;
import static com.tabletap.common.events.ordering.OrderStatus.REJECTED;
import static com.tabletap.common.events.ordering.OrderStatus.SERVED;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.security.Role;

/**
 * The order lifecycle, as data. {@code PLACED → ACCEPTED → PREPARING → READY → SERVED}; {@code REJECTED}
 * only from PLACED; {@code CANCELLED} only before PREPARING.
 */
public final class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> NEXT = Map.of(
            PLACED, EnumSet.of(ACCEPTED, REJECTED, CANCELLED),
            ACCEPTED, EnumSet.of(PREPARING, CANCELLED),
            PREPARING, EnumSet.of(READY),
            READY, EnumSet.of(SERVED),
            SERVED, EnumSet.noneOf(OrderStatus.class),
            REJECTED, EnumSet.noneOf(OrderStatus.class),
            CANCELLED, EnumSet.noneOf(OrderStatus.class));

    /**
     * Who may move an order into each state. The kitchen runs preparation (and may turn an order down);
     * the waiter serves; a diner may cancel only their own order. The owner may do any of it.
     */
    private static final Map<OrderStatus, Set<Role>> WHO = Map.of(
            ACCEPTED, EnumSet.of(Role.KITCHEN, Role.OWNER),
            PREPARING, EnumSet.of(Role.KITCHEN, Role.OWNER),
            READY, EnumSet.of(Role.KITCHEN, Role.OWNER),
            REJECTED, EnumSet.of(Role.KITCHEN, Role.OWNER),
            SERVED, EnumSet.of(Role.WAITER, Role.OWNER),
            CANCELLED, EnumSet.of(Role.DINER, Role.WAITER, Role.OWNER));

    private OrderStateMachine() {
    }

    public static boolean canMove(OrderStatus from, OrderStatus to) {
        return NEXT.get(from).contains(to);
    }

    public static boolean mayMoveTo(Role role, OrderStatus to) {
        return WHO.getOrDefault(to, Set.of()).contains(role);
    }
}
