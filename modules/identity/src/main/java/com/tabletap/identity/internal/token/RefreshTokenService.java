package com.tabletap.identity.internal.token;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Predicate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.identity.internal.config.IdentityProperties;

/** Issues, rotates and revokes refresh tokens. */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    /**
     * Result of {@link #rotate}. A failure is returned rather than thrown so that revocations made while
     * rejecting the token are committed before the caller reports the error.
     */
    public sealed interface Rotation {
        record Rotated(String refreshToken, UUID userId) implements Rotation {
        }

        record Rejected() implements Rotation {
        }
    }

    private final RefreshTokenRepository tokens;
    private final IdentityProperties properties;
    private final Clock clock;

    public RefreshTokenService(RefreshTokenRepository tokens, IdentityProperties properties, Clock clock) {
        this.tokens = tokens;
        this.properties = properties;
        this.clock = clock;
    }

    /** Starts a new token family (a login). Joins the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(UUID userId, UUID restaurantId) {
        return create(UUID.randomUUID(), userId, restaurantId);
    }

    /**
     * Exchanges a valid token for a new one, in its own transaction. A token that was already used is treated as stolen: the
     * whole family is revoked, logging out both the thief and the real user.
     *
     * @param userIsActive checked so a deactivated user's tokens stop working
     */
    @Transactional
    public Rotation rotate(String presented, Predicate<UUID> userIsActive) {
        Instant now = clock.instant();
        RefreshToken token = tokens.findByHashForUpdate(SecureTokens.hash(presented)).orElse(null);
        if (token == null) {
            return new Rotation.Rejected();
        }
        switch (token.state(now)) {
            case USED -> {
                int revoked = tokens.revokeFamily(token.familyId(), now);
                log.warn("Refresh token reuse detected for user {}: revoked {} token(s) in family {}",
                        token.userId(), revoked, token.familyId());
                return new Rotation.Rejected();
            }
            case REVOKED, EXPIRED -> {
                return new Rotation.Rejected();
            }
            case ACTIVE -> {
                // continue below
            }
        }
        if (!userIsActive.test(token.userId())) {
            tokens.revokeFamily(token.familyId(), now);
            return new Rotation.Rejected();
        }
        token.markUsed(now);
        String next = create(token.familyId(), token.userId(), token.restaurantId());
        return new Rotation.Rotated(next, token.userId());
    }

    /** Logout: revokes the presented token's family. Unknown tokens are ignored (nothing to revoke). */
    @Transactional
    public void revokeFamilyOf(String presented) {
        tokens.findByTokenHash(SecureTokens.hash(presented))
                .ifPresent(t -> tokens.revokeFamily(t.familyId(), clock.instant()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeAllForUser(UUID userId) {
        tokens.revokeAllForUser(userId, clock.instant());
    }

    private String create(UUID familyId, UUID userId, UUID restaurantId) {
        Instant now = clock.instant();
        String value = SecureTokens.generate();
        tokens.save(new RefreshToken(familyId, userId, restaurantId, SecureTokens.hash(value), now,
                now.plus(properties.refreshTokenTtl())));
        return value;
    }
}
