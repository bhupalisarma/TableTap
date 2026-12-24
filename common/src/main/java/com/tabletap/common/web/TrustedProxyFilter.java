package com.tabletap.common.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Takes the visitor's address from a forwarded header, but only from a proxy that proves itself with a shared
 * secret (DR-056). The hosted frontend (Vercel) forwards {@code /api} to the backend, so without this every
 * visitor would share Vercel's addresses in the per-IP rate limits. A forwarded header alone proves nothing:
 * anyone calling the backend directly can send one.
 *
 * <ul>
 *   <li>Off unless {@code TRUSTED_PROXY_SECRET} is set: every request keeps the address the server sees.</li>
 *   <li>With it set, a request whose {@value #DEFAULT_SECRET_HEADER} header matches (compared in constant
 *       time) gets its address from {@code TRUSTED_PROXY_CLIENT_IP_HEADER} (default {@code X-Real-IP}), if that
 *       holds exactly one IP address. Anything else keeps the address the server sees.</li>
 *   <li>The secret header is hidden from the rest of the app, so it cannot end up in a log or a response.</li>
 * </ul>
 *
 * For the first-deploy check, DEBUG logging for this package logs what arrived (addresses only, never the
 * secret): {@code LOGGING_LEVEL_COM_TABLETAP_COMMON_WEB=DEBUG}. Addresses are personal
 * data: switch it off again after the check.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class TrustedProxyFilter extends OncePerRequestFilter {

    public static final String DEFAULT_SECRET_HEADER = "X-TableTap-Proxy-Secret";
    public static final int MIN_SECRET_LENGTH = 32;
    private static final Logger log = LoggerFactory.getLogger(TrustedProxyFilter.class);
    private static final Pattern IPV4 = Pattern.compile(
            "((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.]{2,45}");

    private final byte[] secret;
    private final String clientIpHeader;

    public TrustedProxyFilter(@Value("${tabletap.web.trusted-proxy.secret:}") String secret,
            @Value("${tabletap.web.trusted-proxy.client-ip-header:X-Real-IP}") String clientIpHeader) {
        if (secret != null && !secret.isBlank()) {
            if (secret.length() < MIN_SECRET_LENGTH || secret.startsWith("$")) {
                throw new IllegalStateException("TRUSTED_PROXY_SECRET must be at least " + MIN_SECRET_LENGTH
                        + " characters and must not start with '$'");
            }
            this.secret = secret.getBytes(StandardCharsets.UTF_8);
        } else {
            this.secret = null;
        }
        this.clientIpHeader = clientIpHeader;
    }

    public boolean enabled() {
        return secret != null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String presented = request.getHeader(DEFAULT_SECRET_HEADER);
        String forwarded = request.getHeader(clientIpHeader);
        boolean trusted = secret != null && presented != null
                && MessageDigest.isEqual(secret, presented.getBytes(StandardCharsets.UTF_8));
        String visitor = trusted ? singleAddress(forwarded) : null;
        if (log.isDebugEnabled()) {
            log.debug("Client address: seen={}, {}={}, X-Forwarded-For={}, proxy secret {}, used={}",
                    request.getRemoteAddr(), clientIpHeader, forwarded, request.getHeader("X-Forwarded-For"),
                    presented == null ? "absent" : trusted ? "valid" : "invalid",
                    visitor != null ? visitor : request.getRemoteAddr());
        }
        chain.doFilter(new Visitor(request, visitor), response);
    }

    /** The header's value if it is exactly one IPv4 or IPv6 address, otherwise null. */
    static String singleAddress(String value) {
        if (value == null) {
            return null;
        }
        String v = value.trim();
        if (IPV4.matcher(v).matches() || (v.indexOf(':') >= 0 && IPV6.matcher(v).matches())) {
            return v.toLowerCase(Locale.ROOT);
        }
        return null;
    }

    /** The request as the app sees it: the visitor's address if trusted, and never the secret header. */
    private static final class Visitor extends HttpServletRequestWrapper {

        private final String address;

        Visitor(HttpServletRequest request, String address) {
            super(request);
            this.address = address;
        }

        @Override
        public String getRemoteAddr() {
            return address != null ? address : super.getRemoteAddr();
        }

        @Override
        public String getRemoteHost() {
            return address != null ? address : super.getRemoteHost();
        }

        @Override
        public String getHeader(String name) {
            return DEFAULT_SECRET_HEADER.equalsIgnoreCase(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return DEFAULT_SECRET_HEADER.equalsIgnoreCase(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            return Collections.enumeration(Collections.list(super.getHeaderNames()).stream()
                    .filter(n -> !DEFAULT_SECRET_HEADER.equalsIgnoreCase(n)).toList());
        }
    }
}
