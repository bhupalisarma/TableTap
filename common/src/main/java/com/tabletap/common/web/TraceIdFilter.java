package com.tabletap.common.web;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Makes sure every request has a trace ID in the logging MDC and in the {@value TraceIds#HEADER}
 * response header. If tracing (Micrometer, Phase 8) already set one, it is reused; otherwise a W3C-style
 * 32-hex-character ID is generated. Runs early, so security errors carry the ID too, and also on the
 * error dispatch, which reuses the original request's ID.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class TraceIdFilter extends OncePerRequestFilter {

    static final String ATTRIBUTE = TraceIdFilter.class.getName() + ".traceId";
    private static final SecureRandom RANDOM = new SecureRandom();

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = (String) request.getAttribute(ATTRIBUTE);
        if (traceId == null) {
            traceId = MDC.get(TraceIds.MDC_KEY);
        }
        if (traceId == null) {
            traceId = newTraceId();
        }
        request.setAttribute(ATTRIBUTE, traceId);
        response.setHeader(TraceIds.HEADER, traceId);

        boolean weSetIt = MDC.get(TraceIds.MDC_KEY) == null;
        if (weSetIt) {
            MDC.put(TraceIds.MDC_KEY, traceId);
        }
        try {
            chain.doFilter(request, response);
        } finally {
            if (weSetIt) {
                MDC.remove(TraceIds.MDC_KEY);
            }
        }
    }

    private static String newTraceId() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
