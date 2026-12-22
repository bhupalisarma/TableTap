package com.tabletap.common.tenant;

/**
 * The restaurant the current request acts for. Derived from the authenticated token only, never from
 * request parameters supplied by the client. Implemented with the security setup in Phase 1.
 */
public interface TenantContext {

    /** @throws IllegalStateException if the current request has no authenticated tenant */
    RestaurantId requireRestaurantId();
}
