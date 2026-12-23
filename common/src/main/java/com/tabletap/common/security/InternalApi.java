package com.tabletap.common.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Service-to-service endpoints. They live under {@value #PATH_PREFIX}, are never routed by the gateway, and
 * accept only the shared service token in {@value #HEADER}: user JWTs are not accepted there, and
 * internal requests are not accepted on the public API. Tenant IDs in internal paths come from the calling
 * service, which took them from the user's verified token.
 */
public final class InternalApi {

    public static final String PATH_PREFIX = "/internal/";
    public static final String HEADER = "X-Internal-Token";
    public static final String ROLE = "INTERNAL_SERVICE";

    private InternalApi() {
    }

    /** Authenticates requests that present the configured token; everything else stays anonymous (401). */
    static final class TokenFilter extends OncePerRequestFilter {

        private final byte[] expectedDigest;

        TokenFilter(InternalApiProperties properties) {
            this.expectedDigest = properties.enabled() ? sha256(properties.token()) : null;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String presented = request.getHeader(HEADER);
            // Digests have a fixed length, so the comparison takes the same time whatever was sent.
            if (expectedDigest != null && presented != null && MessageDigest.isEqual(expectedDigest, sha256(presented))) {
                SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        "internal-service", null, List.of(new SimpleGrantedAuthority("ROLE_" + ROLE))));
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
