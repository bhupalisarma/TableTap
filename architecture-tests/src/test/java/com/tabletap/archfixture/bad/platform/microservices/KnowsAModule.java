package com.tabletap.archfixture.bad.platform.microservices;

import com.tabletap.archfixture.bad.ordering.internal.OrderService;

/** Violates: a platform implementation depending on a business module. */
public class KnowsAModule {

    OrderService orders;
}
