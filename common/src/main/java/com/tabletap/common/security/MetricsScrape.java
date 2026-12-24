package com.tabletap.common.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The Prometheus scrape endpoint ({@value #PATH}) needs its own token, sent as {@code Authorization: Bearer
 * <token>} (Prometheus's {@code authorization} setting). User tokens are not accepted there, and with no token
 * configured nothing can read it (DR-047). Metrics name endpoints and show traffic, so they are not public.
 */
public final class MetricsScrape {

    public static final String PATH = "/actuator/prometheus";
    public static final String ROLE = "METRICS_SCRAPER";

    private MetricsScrape() {
    }

    /**
     * @param token the scrape token ({@code METRICS_TOKEN}), at least 32 characters; unset means nothing may
     *              scrape
     */
    @ConfigurationProperties("tabletap.metrics")
    public record Properties(String token) {

        public static final int MIN_TOKEN_LENGTH = 32;

        public Properties {
            if (token != null && token.isBlank()) {
                token = null;
            }
            if (token != null && token.length() < MIN_TOKEN_LENGTH) {
                throw new IllegalArgumentException("tabletap.metrics.token must be at least " + MIN_TOKEN_LENGTH
                        + " characters");
            }
        }
    }

    /** Authenticates a request whose bearer token is the scrape token; everything else stays anonymous (401). */
    static final class TokenFilter extends OncePerRequestFilter {

        private static final String BEARER = "Bearer ";
        private final byte[] expectedDigest;

        TokenFilter(Properties properties) {
            this.expectedDigest = properties.token() == null ? null : sha256(properties.token());
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String header = request.getHeader("Authorization");
            if (expectedDigest != null && header != null && header.startsWith(BEARER)
                    // Digests have a fixed length, so the comparison takes the same time whatever was sent.
                    && MessageDigest.isEqual(expectedDigest, sha256(header.substring(BEARER.length())))) {
                SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        "metrics-scraper", null, List.of(new SimpleGrantedAuthority("ROLE_" + ROLE))));
            }
            chain.doFilter(request, response);
        }

        private static byte[] sha256(String value) {
            try {
                return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
