package com.tabletap.ordering.internal.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.security.Role;

class OrderStateMachineTest {

    @Test
    void exactlyTheBriefsTransitionsAreAllowed() {
        Set<String> allowed = new java.util.TreeSet<>();
        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                if (OrderStateMachine.canMove(from, to)) {
                    allowed.add(from + "->" + to);
                }
            }
        }
        assertThat(allowed).containsExactlyInAnyOrder(
                "PLACED->ACCEPTED", "ACCEPTED->PREPARING", "PREPARING->READY", "READY->SERVED",
                "PLACED->REJECTED", "PLACED->CANCELLED", "ACCEPTED->CANCELLED");
    }

    @Test
    void finalStatesGoNowhere() {
        for (OrderStatus done : EnumSet.of(OrderStatus.SERVED, OrderStatus.REJECTED, OrderStatus.CANCELLED)) {
            assertThat(done.isFinal()).isTrue();
            for (OrderStatus to : OrderStatus.values()) {
                assertThat(OrderStateMachine.canMove(done, to)).isFalse();
            }
        }
    }

    @Test
    void rolesMatchTheirJobs() {
        assertThat(OrderStateMachine.mayMoveTo(Role.KITCHEN, OrderStatus.ACCEPTED)).isTrue();
        assertThat(OrderStateMachine.mayMoveTo(Role.KITCHEN, OrderStatus.REJECTED)).isTrue();
        assertThat(OrderStateMachine.mayMoveTo(Role.KITCHEN, OrderStatus.SERVED)).isFalse();
        assertThat(OrderStateMachine.mayMoveTo(Role.KITCHEN, OrderStatus.CANCELLED)).isFalse();
        assertThat(OrderStateMachine.mayMoveTo(Role.WAITER, OrderStatus.SERVED)).isTrue();
        assertThat(OrderStateMachine.mayMoveTo(Role.WAITER, OrderStatus.ACCEPTED)).isFalse();
        assertThat(OrderStateMachine.mayMoveTo(Role.DINER, OrderStatus.CANCELLED)).isTrue();
        assertThat(OrderStateMachine.mayMoveTo(Role.DINER, OrderStatus.ACCEPTED)).isFalse();
        for (OrderStatus to : OrderStatus.values()) {
            assertThat(OrderStateMachine.mayMoveTo(Role.OWNER, to)).isEqualTo(to != OrderStatus.PLACED);
            assertThat(OrderStateMachine.mayMoveTo(Role.KITCHEN, OrderStatus.PLACED)).isFalse();
        }
    }
}
