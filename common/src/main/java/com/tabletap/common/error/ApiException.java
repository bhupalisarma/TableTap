package com.tabletap.common.error;

import java.util.Objects;

import org.springframework.http.HttpStatus;

/**
 * Thrown by modules for expected failures (not found, conflict, invalid state transition...). Mapped
 * to {@link ApiError} with the given status and code. The message is shown to the client, so it must
 * not include sensitive data.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final transient Object details;

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    /** @param details returned to the client as the error's {@code details} (must be JSON-serialisable) */
    public ApiException(HttpStatus status, String code, String message, Object details) {
        super(message);
        this.status = Objects.requireNonNull(status, "status");
        this.code = Objects.requireNonNull(code, "code");
        this.details = details;
    }

    public Object details() {
        return details;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
