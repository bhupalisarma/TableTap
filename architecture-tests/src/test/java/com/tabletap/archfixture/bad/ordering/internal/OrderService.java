package com.tabletap.archfixture.bad.ordering.internal;

import com.tabletap.archfixture.bad.catalog.internal.MenuItemEntity;

/** Violation: ordering reaches into catalog's internals (its table). */
public class OrderService {
    MenuItemEntity item;
}
