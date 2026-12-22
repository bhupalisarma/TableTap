package com.tabletap.common.security;

import java.util.List;

/**
 * Lets a module declare request paths that need no authentication (e.g. login, OTP request). Every
 * other path requires an authenticated caller. Declare as a Spring bean.
 */
@FunctionalInterface
public interface PublicEndpoints {

    /** Spring path patterns, e.g. {@code /api/v1/auth/login}. */
    List<String> patterns();
}
