package com.tabletap.identity.internal.staff;

import java.time.Clock;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.pii.Emails;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.security.Role;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.identity.internal.IdentityErrors;
import com.tabletap.identity.internal.token.AccessTokenIssuer;
import com.tabletap.identity.internal.token.RefreshTokenService;

/** Staff accounts: owner sign-up, login, token refresh, listing and deactivation. */
@Service
public class StaffService {

    /** Result of a successful sign-up, login, refresh or invitation acceptance. */
    public record Session(StaffUser user, AccessTokenIssuer.AccessToken accessToken, String refreshToken) {
    }

    private final StaffUserRepository staff;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokens;
    private final AccessTokenIssuer accessTokens;
    private final ModuleOutbox outbox;
    private final RestaurantNames restaurantNames;
    private final Clock clock;
    /** Compared against when the email is unknown, so response time does not reveal which emails exist. */
    private final String dummyHash;

    public StaffService(StaffUserRepository staff, PasswordEncoder passwordEncoder, RefreshTokenService refreshTokens,
            AccessTokenIssuer accessTokens, @Qualifier("identityOutbox") ModuleOutbox identityOutbox,
            RestaurantNames restaurantNames, Clock clock) {
        this.restaurantNames = restaurantNames;
        this.staff = staff;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokens = refreshTokens;
        this.accessTokens = accessTokens;
        this.outbox = identityOutbox;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /**
     * Creates an owner and their restaurant's tenant ID, and announces the restaurant
     * ({@link RestaurantRegistered}, written to the outbox in the same transaction).
     */
    @Transactional
    public Session signUpOwner(String email, String password, String displayName, String restaurantName) {
        String normalized = Emails.normalize(email);
        if (staff.existsByEmail(normalized)) {
            throw IdentityErrors.emailTaken();
        }
        RestaurantId restaurantId = RestaurantId.of(UUID.randomUUID());
        StaffUser owner = create(new StaffUser(restaurantId, normalized, passwordEncoder.encode(password),
                displayName.trim(), Role.OWNER, clock.instant()));
        outbox.append(EventEnvelope.of(restaurantId, new RestaurantRegistered(restaurantName.trim(), owner.id()), clock));
        restaurantNames.recordAtSignUp(restaurantId.value(), restaurantName.trim());
        return startSession(owner);
    }

    @Transactional
    public Session login(String email, String password) {
        StaffUser user = staff.findByEmail(Emails.normalize(email)).orElse(null);
        String hash = user != null ? user.passwordHash() : dummyHash;
        boolean matches = passwordEncoder.matches(password, hash);
        if (user == null || !matches || !user.active()) {
            throw IdentityErrors.invalidCredentials();
        }
        return startSession(user);
    }

    /**
     * Not transactional on purpose: the rotation commits on its own (including any revocation made while
     * rejecting a reused token) before a rejection is reported.
     */
    public Session refresh(String refreshToken) {
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(refreshToken,
                userId -> staff.findById(userId).map(StaffUser::active).orElse(false));
        if (!(rotation instanceof RefreshTokenService.Rotation.Rotated rotated)) {
            throw IdentityErrors.refreshTokenInvalid();
        }
        StaffUser user = staff.findById(rotated.userId()).orElseThrow(IdentityErrors::refreshTokenInvalid);
        return new Session(user, accessTokens.staff(user.id(), user.restaurantId(), user.role()), rotated.refreshToken());
    }

    public void logout(String refreshToken) {
        refreshTokens.revokeFamilyOf(refreshToken);
    }

    @Transactional(readOnly = true)
    public StaffUser me(AuthenticatedUser caller) {
        return staff.findByIdAndRestaurantId(caller.subjectId(), caller.restaurantId().value())
                .filter(StaffUser::active)
                .orElseThrow(IdentityErrors::staffNotFound);
    }

    @Transactional(readOnly = true)
    public Page<StaffUser> list(RestaurantId restaurantId, Pageable pageable) {
        return staff.findByRestaurantId(restaurantId.value(), pageable);
    }

    /** Deactivates a kitchen or waiter account and revokes its refresh tokens. */
    @Transactional
    public StaffUser deactivate(AuthenticatedUser owner, UUID staffId) {
        StaffUser target = staff.findByIdAndRestaurantId(staffId, owner.restaurantId().value())
                .orElseThrow(IdentityErrors::staffNotFound);
        if (target.role() == Role.OWNER) {
            throw IdentityErrors.cannotDeactivate("The owner account cannot be deactivated");
        }
        target.deactivate();
        refreshTokens.revokeAllForUser(target.id());
        return target;
    }

    /**
     * Turns a deactivated kitchen or waiter account back on: same account, email, role and password. Refresh
     * tokens revoked at deactivation stay revoked, so the person signs in again.
     */
    @Transactional
    public StaffUser reactivate(AuthenticatedUser owner, UUID staffId) {
        StaffUser target = staff.findForUpdate(staffId, owner.restaurantId().value())
                .orElseThrow(IdentityErrors::staffNotFound);
        if (target.role() == Role.OWNER) {
            throw IdentityErrors.cannotReactivate("The owner account cannot be reactivated");
        }
        if (target.active()) {
            throw IdentityErrors.staffAlreadyActive();
        }
        target.reactivate();
        return target;
    }

    /** Saves a new account; a concurrent sign-up with the same email loses on the unique index. */
    @Transactional
    public StaffUser create(StaffUser user) {
        try {
            return staff.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw IdentityErrors.emailTaken();
        }
    }

    @Transactional
    public Session startSession(StaffUser user) {
        String refresh = refreshTokens.issue(user.id(), user.restaurantId().value());
        return new Session(user, accessTokens.staff(user.id(), user.restaurantId(), user.role()), refresh);
    }
}
