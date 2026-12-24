package com.tabletap.common.security;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.tabletap.common.config.TabletapProperties;
import com.tabletap.common.error.ApiErrorWriter;
import com.tabletap.common.error.ErrorCodes;
import com.tabletap.common.web.TraceIds;

/**
 * Deny-by-default: only health, API docs, the error page and paths declared through
 * {@link PublicEndpoints} are open; everything else needs a valid TableTap access token (JWT, verified
 * by the {@code JwtDecoder} bean). Role checks are done per endpoint with {@code @PreAuthorize}.
 *
 * <p>Stateless: no HTTP session and no cookies (tokens travel in the Authorization header and request
 * bodies), so CSRF protection is not needed.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableMethodSecurity
public class SecurityConfiguration {

    static final List<String> ALWAYS_PUBLIC = List.of(
            "/actuator/health", "/actuator/health/**", "/actuator/info",
            "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**",
            "/error");

    /** {@value MetricsScrape#PATH}: the Prometheus scrape token only (DR-047). */
    @Bean
    @Order(0)
    SecurityFilterChain metricsScrapeSecurity(HttpSecurity http, MetricsScrape.Properties properties,
            ApiErrorWriter errors) throws Exception {
        http
                .securityMatcher(MetricsScrape.PATH)
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .anonymous(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new MetricsScrape.TokenFilter(properties), AuthorizationFilter.class)
                .authorizeHttpRequests(a -> a.anyRequest().hasRole(MetricsScrape.ROLE))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> {
                            res.setHeader("WWW-Authenticate", "Bearer");
                            errors.write(res, HttpStatus.UNAUTHORIZED.value(), ErrorCodes.UNAUTHENTICATED,
                                    "The metrics scrape token is required");
                        })
                        .accessDeniedHandler((req, res, ex) -> errors.write(res, HttpStatus.FORBIDDEN.value(),
                                ErrorCodes.FORBIDDEN, "You are not allowed to do this")));
        return http.build();
    }

    /**
     * {@code /internal/**}: service-to-service calls with the shared service token only (see
     * {@link InternalApi}). Evaluated before the public chain, which never sees these paths.
     */
    @Bean
    @Order(1)
    SecurityFilterChain internalApiSecurity(HttpSecurity http, InternalApiProperties properties, ApiErrorWriter errors)
            throws Exception {
        http
                .securityMatcher(InternalApi.PATH_PREFIX + "**")
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .anonymous(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new InternalApi.TokenFilter(properties), AuthorizationFilter.class)
                .authorizeHttpRequests(a -> a.anyRequest().hasRole(InternalApi.ROLE))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> errors.write(res, HttpStatus.UNAUTHORIZED.value(),
                                ErrorCodes.UNAUTHENTICATED, "Service authentication is required"))
                        .accessDeniedHandler((req, res, ex) -> errors.write(res, HttpStatus.FORBIDDEN.value(),
                                ErrorCodes.FORBIDDEN, "You are not allowed to do this")));
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain apiSecurity(HttpSecurity http, ObjectProvider<PublicEndpoints> publicEndpoints,
            ApiErrorWriter errors) throws Exception {
        List<String> open = new ArrayList<>(ALWAYS_PUBLIC);
        publicEndpoints.orderedStream().forEach(p -> open.addAll(p.patterns()));

        AuthenticationEntryPoint unauthenticated = (req, res, ex) -> {
            res.setHeader("WWW-Authenticate", "Bearer");
            errors.write(res, HttpStatus.UNAUTHORIZED.value(), ErrorCodes.UNAUTHENTICATED, "Authentication is required");
        };
        AccessDeniedHandler forbidden = (req, res, ex) ->
                errors.write(res, HttpStatus.FORBIDDEN.value(), ErrorCodes.FORBIDDEN, "You are not allowed to do this");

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
                .oauth2ResourceServer(o -> o
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(forbidden))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(forbidden));
        return http.build();
    }

    /** Maps the {@code roles} claim to {@code ROLE_*} authorities and rejects tokens missing TableTap claims. */
    static JwtAuthenticationConverter jwtAuthenticationConverter() {
        Converter<Jwt, Collection<GrantedAuthority>> authorities = jwt -> {
            AuthenticatedUser user = CurrentUser.fromJwt(jwt);
            return List.of(new SimpleGrantedAuthority("ROLE_" + user.role().name()));
        };
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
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
