package com.tabletap.common.web;

import org.slf4j.MDC;

/** Access to the trace ID of the current request, as placed in the logging MDC. */
public final class TraceIds {

    /** MDC key used by Micrometer Tracing and by {@link TraceIdFilter}. */
    public static final String MDC_KEY = "traceId";

    /** Response header carrying the trace ID, so clients can quote it in bug reports. */
    public static final String HEADER = "X-Trace-Id";

    private TraceIds() {
    }

    /** The current trace ID, or {@code "none"} outside a request. */
    public static String current() {
        String id = MDC.get(MDC_KEY);
        return id != null ? id : "none";
    }
}
