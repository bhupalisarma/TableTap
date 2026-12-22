package com.tabletap.common.security;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.tabletap.common.config.TabletapProperties;
import com.tabletap.common.error.ApiErrorWriter;
import com.tabletap.common.error.ErrorCodes;
import com.tabletap.common.web.TraceIds;

/**
 * Deny-by-default baseline: only health, API docs, the error page and paths declared through
 * {@link PublicEndpoints} are open; everything else needs an authenticated caller. JWT authentication
 * is added in Phase 1.
 *
 * <p>Stateless: no HTTP session and no cookies, so CSRF protection is not needed. If a later phase
 * puts a token in a cookie, CSRF must be revisited.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SecurityConfiguration {

    static final List<String> ALWAYS_PUBLIC = List.of(
            "/actuator/health", "/actuator/health/**", "/actuator/info",
            "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**",
            "/error");

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ObjectProvider<PublicEndpoints> publicEndpoints,
            ApiErrorWriter errors) throws Exception {
        List<String> open = new ArrayList<>(ALWAYS_PUBLIC);
        publicEndpoints.orderedStream().forEach(p -> open.addAll(p.patterns()));

        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .cors(cors -> { })
                .headers(h -> h
                        .frameOptions(f -> f.deny())
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER)))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(open.toArray(String[]::new)).permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> errors.write(res,
                                HttpStatus.UNAUTHORIZED.value(), ErrorCodes.UNAUTHENTICATED, "Authentication is required"))
                        .accessDeniedHandler((req, res, ex) -> errors.write(res,
                                HttpStatus.FORBIDDEN.value(), ErrorCodes.FORBIDDEN, "You are not allowed to do this")));
        return http.build();
    }

    /** CORS limited to the configured frontend origin(s). */
    @Bean
    CorsConfigurationSource corsConfigurationSource(TabletapProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.web().allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key"));
        // Not CORS-safelisted: without this the frontend cannot read them.
        cors.setExposedHeaders(List.of(TraceIds.HEADER, "Retry-After"));
        cors.setAllowCredentials(false);
        cors.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }
}
