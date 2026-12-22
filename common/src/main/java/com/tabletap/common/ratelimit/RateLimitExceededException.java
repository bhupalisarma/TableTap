package com.tabletap.common.ratelimit;

import java.time.Duration;

import org.springframework.http.HttpStatus;

import com.tabletap.common.error.ApiException;
import com.tabletap.common.error.ErrorCodes;

/** Answered with 429 and a {@code Retry-After} header (whole seconds, rounded up). */
public class RateLimitExceededException extends ApiException {

    private final Duration retryAfter;

    public RateLimitExceededException(Duration retryAfter) {
        this(ErrorCodes.RATE_LIMITED, "Too many requests; try again later", retryAfter);
    }

    public RateLimitExceededException(String code, String message, Duration retryAfter) {
        super(HttpStatus.TOO_MANY_REQUESTS, code, message);
        this.retryAfter = retryAfter;
    }

    public long retryAfterSeconds() {
        long seconds = retryAfter.toSeconds() + (retryAfter.toNanosPart() > 0 ? 1 : 0);
        return Math.max(1, seconds);
    }
}
