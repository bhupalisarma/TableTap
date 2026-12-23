package com.tabletap.common.error;

import org.springframework.http.HttpStatus;

/**
 * Another service this request needs did not answer in time, failed, or is being given a break by a
 * circuit breaker. The request may be retried shortly. Never thrown in combined mode, where every module
 * runs in-process; business code may still handle it, without knowing the run mode.
 */
public class DependencyUnavailableException extends ApiException {

    /** Clients are asked to wait this long before retrying. */
    public static final int RETRY_AFTER_SECONDS = 2;

    private final String dependency;

    public DependencyUnavailableException(String dependency, Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, ErrorCodes.SERVICE_UNAVAILABLE,
                "A service this request needs is temporarily unavailable; please try again shortly");
        initCause(cause);
        this.dependency = dependency;
    }

    /** Which dependency failed, for logs (never shown to clients). */
    public String dependency() {
        return dependency;
    }
}
