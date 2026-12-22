package com.tabletap.identity.internal.token;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

import com.nimbusds.jose.jwk.RSAKey;
import com.tabletap.common.security.Role;
import com.tabletap.common.security.TokenClaims;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.identity.internal.config.IdentityProperties;

/** Signs access tokens. Claims are the only source of the caller's identity, role and tenant. */
@Component
public class AccessTokenIssuer {

    /** @param expiresIn lifetime in seconds */
    public record AccessToken(String value, long expiresIn) {
    }

    private final JwtEncoder encoder;
    private final String keyId;
    private final IdentityProperties properties;
    private final Clock clock;

    public AccessTokenIssuer(JwtEncoder encoder, RSAKey signingJwk, IdentityProperties properties, Clock clock) {
        this.encoder = encoder;
        this.keyId = signingJwk.getKeyID();
        this.properties = properties;
        this.clock = clock;
    }

    public AccessToken staff(UUID userId, RestaurantId restaurantId, Role role) {
        if (!role.isStaff()) {
            throw new IllegalArgumentException("not a staff role: " + role);
        }
        JwtClaimsSet.Builder claims = base(userId, restaurantId, role, properties.jwt().accessTokenTtl())
                .claim(TokenClaims.KIND, TokenClaims.KIND_STAFF);
        return sign(claims, properties.jwt().accessTokenTtl());
    }

    public AccessToken diner(UUID dinerId, RestaurantId restaurantId, UUID tableId, long tableGeneration) {
        JwtClaimsSet.Builder claims = base(dinerId, restaurantId, Role.DINER, properties.jwt().dinerTokenTtl())
                .claim(TokenClaims.KIND, TokenClaims.KIND_DINER)
                .claim(TokenClaims.TABLE_ID, tableId.toString())
                .claim(TokenClaims.TABLE_GENERATION, tableGeneration);
        return sign(claims, properties.jwt().dinerTokenTtl());
    }

    private JwtClaimsSet.Builder base(UUID subject, RestaurantId restaurantId, Role role, Duration ttl) {
        Instant now = clock.instant();
        return JwtClaimsSet.builder()
                .id(UUID.randomUUID().toString())
                .issuer(properties.jwt().issuer())
                .audience(List.of(TokenClaims.AUDIENCE))
                .subject(subject.toString())
                .issuedAt(now)
                .expiresAt(now.plus(ttl))
                .claim(TokenClaims.RESTAURANT_ID, restaurantId.value().toString())
                .claim(TokenClaims.ROLES, List.of(role.name()));
    }

    private AccessToken sign(JwtClaimsSet.Builder claims, Duration ttl) {
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keyId).build();
        String value = encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
        return new AccessToken(value, ttl.toSeconds());
    }
}
