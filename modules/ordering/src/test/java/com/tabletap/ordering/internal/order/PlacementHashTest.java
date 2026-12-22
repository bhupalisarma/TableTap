package com.tabletap.ordering.internal.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class PlacementHashTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();

    @Test
    void theSameCartHasTheSameFingerprint() {
        assertThat(OrderPlacement.hash(List.of(new OrderPlacement.Line(a, 1, " spicy "))))
                .isEqualTo(OrderPlacement.hash(List.of(new OrderPlacement.Line(a, 1, "spicy"))));
        assertThat(OrderPlacement.hash(List.of(new OrderPlacement.Line(a, 1, null))))
                .isEqualTo(OrderPlacement.hash(List.of(new OrderPlacement.Line(a, 1, "  "))));
    }

    @Test
    void anyDifferenceChangesIt() {
        String base = OrderPlacement.hash(List.of(new OrderPlacement.Line(a, 1, null), new OrderPlacement.Line(b, 2, null)));
        assertThat(OrderPlacement.hash(List.of(new OrderPlacement.Line(a, 2, null), new OrderPlacement.Line(b, 2, null))))
                .isNotEqualTo(base);
        assertThat(OrderPlacement.hash(List.of(new OrderPlacement.Line(b, 2, null), new OrderPlacement.Line(a, 1, null))))
                .isNotEqualTo(base);
        assertThat(OrderPlacement.hash(List.of(new OrderPlacement.Line(a, 1, "x"), new OrderPlacement.Line(b, 2, null))))
                .isNotEqualTo(base);
    }
}
