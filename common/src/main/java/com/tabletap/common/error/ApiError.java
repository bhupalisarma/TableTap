package com.tabletap.common.error;

/**
 * The single error body used by every endpoint and every service.
 *
 * @param error   stable, machine-readable code, e.g. {@code VALIDATION_FAILED}
 * @param message human-readable explanation; never contains internals such as stack traces or SQL
 * @param traceId correlates the response with server logs and traces
 */
public record ApiError(String error, String message, String traceId) {
}
