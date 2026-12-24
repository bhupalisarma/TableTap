package com.tabletap.it.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.common.web.TrustedProxyFilter;
import com.tabletap.it.support.ApiTestBase;

/** The trusted-proxy filter is in the app but off while TRUSTED_PROXY_SECRET is unset (DR-056). */
class TrustedProxyWiringTest extends ApiTestBase {

    @Autowired
    TrustedProxyFilter filter;

    @Test
    void isOffWithoutTheSecretAndForwardedHeadersChangeNothing() {
        assertThat(filter.enabled()).isFalse();

        var response = api.post("/api/v1/auth/login", Map.of("email", "nobody@example.com", "password", "wrong"), null,
                Map.of("X-Real-IP", "203.0.113.9", TrustedProxyFilter.DEFAULT_SECRET_HEADER, "x".repeat(40)));

        assertThat(response.status()).isEqualTo(401);
    }
}
