package com.tabletap.archfixture.bad.ordering.api;

import com.tabletap.archfixture.bad.ordering.internal.OrderEntity;

/** Violation: the public API exposes an internal type. */
public record OrderView(OrderEntity entity) {
}
