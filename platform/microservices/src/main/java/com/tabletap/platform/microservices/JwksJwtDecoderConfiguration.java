package com.tabletap.platform.microservices;

import java.time.Clock;
import java.time.Duration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;

import com.tabletap.common.security.JwtValidation;

/**
 * For services without the identity module: verify access tokens with the public keys the identity service
 * publishes at {@code /.well-known/jwks.json}. Nimbus caches the key set and fetches it again when a token
 * names a key it does not know (key rotation). Active only when {@code tabletap.security.jwks-url} is set.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "tabletap.security.jwks-url")
public class JwksJwtDecoderConfiguration {

    @Bean
    JwtDecoder jwtDecoder(Environment environment, Clock clock) {
        String jwksUrl = environment.getRequiredProperty("tabletap.security.jwks-url");
        String issuer = environment.getRequiredProperty("tabletap.security.jwt-issuer");
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(3));
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwksUrl)
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(new RestTemplate(requests))
                .build();
        decoder.setJwtValidator(JwtValidation.validator(issuer, clock));
        return decoder;
    }
}
