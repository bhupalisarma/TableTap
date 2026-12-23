package com.tabletap.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The single error body used by every endpoint and every service.
 *
 * @param error   stable, machine-readable code, e.g. {@code VALIDATION_FAILED}
 * @param message human-readable explanation; never contains internals such as stack traces or SQL
 * @param traceId correlates the response with server logs and traces
 * @param details optional, machine-readable context for a few errors (e.g. the current state after a
 *                conflicting update); omitted from the JSON when absent
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String error, String message, String traceId, Object details) {

    public ApiError(String error, String message, String traceId) {
        this(error, message, traceId, null);
    }
}
