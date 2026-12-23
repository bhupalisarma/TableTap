package com.tabletap.archfixture.bad.catalog.client;

import com.tabletap.archfixture.bad.catalog.internal.MenuItemEntity;

/** Violates: a client using its module's internals. */
public class LeakyClient {

    MenuItemEntity item;
}
