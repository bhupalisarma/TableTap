package com.tabletap.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.DispatcherType;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TraceIdFilterTest {

    private final TraceIdFilter filter = new TraceIdFilter();

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void generatesAnIdVisibleInMdcAndHeaderThenCleansUp() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest(), response,
                new MockFilterChain(new jakarta.servlet.http.HttpServlet() {
                }, (req, res, chain) -> seen.set(MDC.get(TraceIds.MDC_KEY))));

        assertThat(seen.get()).matches("[0-9a-f]{32}");
        assertThat(response.getHeader(TraceIds.HEADER)).isEqualTo(seen.get());
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();
    }

    @Test
    void keepsATraceIdAlreadySetByTracing() throws Exception {
        MDC.put(TraceIds.MDC_KEY, "from-tracing");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest(), response, new MockFilterChain());

        assertThat(response.getHeader(TraceIds.HEADER)).isEqualTo("from-tracing");
        assertThat(MDC.get(TraceIds.MDC_KEY)).isEqualTo("from-tracing");
    }

    @Test
    void errorDispatchReusesTheOriginalRequestsId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        String original = (String) request.getAttribute(TraceIdFilter.ATTRIBUTE);

        request.setDispatcherType(DispatcherType.ERROR);
        request.removeAttribute(TraceIdFilter.class.getName() + ".FILTERED"); // as after the first dispatch completes
        MockHttpServletResponse errorResponse = new MockHttpServletResponse();
        filter.doFilter(request, errorResponse, new MockFilterChain());

        assertThat(errorResponse.getHeader(TraceIds.HEADER)).isEqualTo(original);
    }
}
