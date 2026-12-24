package com.tabletap.common.web;

import org.slf4j.MDC;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Access to the trace ID of the current request, as placed in the logging MDC. */
public final class TraceIds {

    /** MDC key used by Micrometer Tracing and by {@link TraceIdFilter}. */
    public static final String MDC_KEY = "traceId";

    /** Response header carrying the trace ID, so clients can quote it in bug reports. */
    public static final String HEADER = "X-Trace-Id";

    private TraceIds() {
    }

    /**
     * The current request's trace ID, as {@link TraceIdFilter} gave it to the request (so an error rendered on
     * the /error dispatch, where tracing may have started a new trace, still names the request's own); else
     * the one in the logging MDC; {@code "none"} outside a request.
     */
    public static String current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request
                && request.getAttribute(TraceIdFilter.ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) instanceof String id) {
            return id;
        }
        String id = MDC.get(MDC_KEY);
        return id != null ? id : "none";
    }
}
