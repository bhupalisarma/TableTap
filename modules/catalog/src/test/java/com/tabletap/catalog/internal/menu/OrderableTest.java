package com.tabletap.catalog.internal.menu;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrderableTest {

    @Test
    void anItemIsOrderableWhenSwitchedOnNotRemovedAndInStockIfTracked() {
        assertThat(MenuItem.orderable(true, false, null)).as("untracked").isTrue();
        assertThat(MenuItem.orderable(true, false, 1)).isTrue();
        assertThat(MenuItem.orderable(true, false, 0)).as("sold out").isFalse();
        assertThat(MenuItem.orderable(false, false, 5)).as("switched off").isFalse();
        assertThat(MenuItem.orderable(true, true, 5)).as("removed").isFalse();
    }
}
