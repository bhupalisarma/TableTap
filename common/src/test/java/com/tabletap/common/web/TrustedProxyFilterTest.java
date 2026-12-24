package com.tabletap.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;

import jakarta.servlet.http.HttpServletRequest;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The visitor's address comes from a forwarded header only with the proxy's secret (DR-056). */
class TrustedProxyFilterTest {

    private static final String SECRET = "s".repeat(40);
    private static final String SEEN = "10.1.2.3";   // the address the server sees (the proxy)

    private static HttpServletRequest filtered(TrustedProxyFilter filter, String secret, String realIp) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setRemoteAddr(SEEN);
        if (secret != null) {
            request.addHeader(TrustedProxyFilter.DEFAULT_SECRET_HEADER, secret);
        }
        if (realIp != null) {
            request.addHeader("X-Real-IP", realIp);
        }
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return (HttpServletRequest) chain.getRequest();
    }

    @Test
    void withTheVariableUnsetNothingChangesEvenWithHeaders() throws Exception {
        TrustedProxyFilter off = new TrustedProxyFilter("", "X-Real-IP");

        assertThat(off.enabled()).isFalse();
        assertThat(ClientIp.of(filtered(off, SECRET, "203.0.113.9"))).isEqualTo(SEEN);
        assertThat(ClientIp.of(filtered(off, null, "203.0.113.9"))).isEqualTo(SEEN);
    }

    @Test
    void aForgedForwardedHeaderWithoutTheSecretIsIgnored() throws Exception {
        TrustedProxyFilter on = new TrustedProxyFilter(SECRET, "X-Real-IP");

        assertThat(ClientIp.of(filtered(on, null, "203.0.113.9"))).isEqualTo(SEEN);
        assertThat(ClientIp.of(filtered(on, "wrong-" + SECRET, "203.0.113.9"))).isEqualTo(SEEN);
        assertThat(ClientIp.of(filtered(on, SECRET.substring(1), "203.0.113.9"))).isEqualTo(SEEN);
    }

    @Test
    void withTheRightSecretTheForwardedAddressIsUsed() throws Exception {
        TrustedProxyFilter on = new TrustedProxyFilter(SECRET, "X-Real-IP");

        assertThat(ClientIp.of(filtered(on, SECRET, "203.0.113.9"))).isEqualTo("203.0.113.9");
        assertThat(ClientIp.of(filtered(on, SECRET, " 2001:DB8::7 "))).isEqualTo("2001:db8::7");
    }

    @Test
    void anythingButExactlyOneAddressKeepsTheAddressTheServerSees() throws Exception {
        TrustedProxyFilter on = new TrustedProxyFilter(SECRET, "X-Real-IP");

        assertThat(ClientIp.of(filtered(on, SECRET, null))).isEqualTo(SEEN);
        assertThat(ClientIp.of(filtered(on, SECRET, "203.0.113.9, 198.51.100.1"))).isEqualTo(SEEN);
        assertThat(ClientIp.of(filtered(on, SECRET, "not-an-ip"))).isEqualTo(SEEN);
        assertThat(ClientIp.of(filtered(on, SECRET, "256.1.1.1"))).isEqualTo(SEEN);
    }

    @Test
    void theSecretHeaderIsHiddenFromTheApp() throws Exception {
        TrustedProxyFilter on = new TrustedProxyFilter(SECRET, "X-Real-IP");

        HttpServletRequest seen = filtered(on, SECRET, "203.0.113.9");

        assertThat(seen.getHeader(TrustedProxyFilter.DEFAULT_SECRET_HEADER)).isNull();
        assertThat(Collections.list(seen.getHeaders(TrustedProxyFilter.DEFAULT_SECRET_HEADER))).isEmpty();
        assertThat(Collections.list(seen.getHeaderNames())).doesNotContain(TrustedProxyFilter.DEFAULT_SECRET_HEADER)
                .contains("X-Real-IP");
    }

    @Test
    void aShortSecretOrAnUnexpandedVercelPlaceholderIsRefused() {
        assertThatThrownBy(() -> new TrustedProxyFilter("short", "X-Real-IP")).hasMessageContaining("at least 32");
        assertThatThrownBy(() -> new TrustedProxyFilter("$TRUSTED_PROXY_SECRET" + "x".repeat(20), "X-Real-IP"))
                .hasMessageContaining("must not start with '$'");
    }
}
