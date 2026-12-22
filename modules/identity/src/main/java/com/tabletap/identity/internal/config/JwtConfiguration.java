package com.tabletap.identity.internal.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.tabletap.common.security.JwtValidation;

/**
 * Asymmetric JWTs (RS256). Identity signs with the private key; verifiers need only the public key,
 * published at {@code /.well-known/jwks.json}. In combined mode this app verifies with the key directly.
 */
@Configuration(proxyBeanMethods = false)
public class JwtConfiguration {

    @Bean
    IdentitySecrets.SigningKey signingKey(IdentityProperties properties) {
        return IdentitySecrets.signingKey(properties);
    }

    @Bean
    RSAKey signingJwk(IdentitySecrets.SigningKey key) throws JOSEException {
        RSAKey withoutId = new RSAKey.Builder(key.publicKey()).privateKey(key.privateKey()).build();
        return new RSAKey.Builder(key.publicKey())
                .privateKey(key.privateKey())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .keyID(withoutId.computeThumbprint().toString())
                .build();
    }

    @Bean
    JwtEncoder jwtEncoder(RSAKey signingJwk) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(signingJwk)));
    }

    @Bean
    JwtDecoder jwtDecoder(IdentitySecrets.SigningKey key, IdentityProperties properties, Clock clock) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(key.publicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(JwtValidation.validator(properties.jwt().issuer(), clock));
        return decoder;
    }
}
