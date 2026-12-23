package com.tabletap.identity.internal.invitation;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.common.error.ApiException;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.identity.StaffInvited;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.pii.Emails;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.security.Role;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.identity.internal.IdentityErrors;
import com.tabletap.identity.internal.config.IdentityProperties;
import com.tabletap.identity.internal.staff.RestaurantNames;
import com.tabletap.identity.internal.staff.StaffService;
import com.tabletap.identity.internal.staff.StaffUser;
import com.tabletap.identity.internal.staff.StaffUserRepository;
import com.tabletap.identity.internal.token.SecureTokens;

/** Owners invite kitchen and waiter staff; the invitee sets a password through the emailed link. */
@Service
public class InvitationService {

    private final StaffInvitationRepository invitations;
    private final StaffUserRepository staff;
    private final StaffService staffService;
    private final PasswordEncoder passwordEncoder;
    private final ModuleOutbox outbox;
    private final IdentityProperties properties;
    private final RestaurantNames restaurantNames;
    private final Clock clock;

    public InvitationService(StaffInvitationRepository invitations, StaffUserRepository staff, StaffService staffService,
            PasswordEncoder passwordEncoder, @Qualifier("identityOutbox") ModuleOutbox identityOutbox,
            IdentityProperties properties, RestaurantNames restaurantNames, Clock clock) {
        this.restaurantNames = restaurantNames;
        this.invitations = invitations;
        this.staff = staff;
        this.staffService = staffService;
        this.passwordEncoder = passwordEncoder;
        this.outbox = identityOutbox;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Creates an invitation and emits {@link StaffInvited} (the email is sent by the notification module).
     * Inviting the same email again replaces the pending invitation, which also serves as "resend".
     */
    @Transactional
    public StaffInvitation invite(AuthenticatedUser owner, String email, Role role) {
        if (role != Role.KITCHEN && role != Role.WAITER) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "Only KITCHEN or WAITER can be invited");
        }
        UUID restaurantId = owner.restaurantId().value();
        String normalized = Emails.normalize(email);
        if (staff.existsByRestaurantIdAndEmailAndActiveTrue(restaurantId, normalized)) {
            throw IdentityErrors.alreadyStaff();
        }
        // Their account still exists, so a new invitation could never be accepted (emails are unique).
        if (staff.existsByRestaurantIdAndEmailAndActiveFalse(restaurantId, normalized)) {
            throw IdentityErrors.staffDeactivated();
        }
        invitations.findByRestaurantIdAndEmailAndStatus(restaurantId, normalized, StaffInvitation.Status.PENDING)
                .ifPresent(previous -> {
                    previous.revoke();
                    invitations.flush();
                });
        StaffUser inviter = staffService.me(owner);
        Instant now = clock.instant();
        String token = SecureTokens.generate();
        StaffInvitation invitation = new StaffInvitation(restaurantId, normalized, role, SecureTokens.hash(token),
                inviter.id(), now, now.plus(properties.invitationTtl()));
        try {
            invitations.saveAndFlush(invitation);
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, "CONFLICT", "This person was just invited; try again");
        }
        outbox.append(EventEnvelope.of(owner.restaurantId(), new StaffInvited(invitation.id(), normalized, role.name(),
                inviter.displayName(), token, invitation.expiresAt()), clock));
        return invitation;
    }

    @Transactional(readOnly = true)
    public Page<StaffInvitation> list(AuthenticatedUser owner, Pageable pageable) {
        return invitations.findByRestaurantId(owner.restaurantId().value(), pageable);
    }

    @Transactional
    public void revoke(AuthenticatedUser owner, UUID invitationId) {
        StaffInvitation invitation = invitations.findByIdAndRestaurantId(invitationId, owner.restaurantId().value())
                .orElseThrow(IdentityErrors::invitationNotFound);
        if (invitation.status() != StaffInvitation.Status.PENDING) {
            throw IdentityErrors.invitationNotPending();
        }
        invitation.revoke();
    }

    /** What the invitee sees before accepting. */
    @Transactional(readOnly = true)
    public StaffInvitation preview(String token) {
        StaffInvitation invitation = invitations.findByTokenHash(SecureTokens.hash(token))
                .orElseThrow(IdentityErrors::invitationInvalid);
        requireUsable(invitation);
        return invitation;
    }

    /** Creates the staff account and signs the new member in. */
    @Transactional
    public StaffService.Session accept(String token, String password, String displayName) {
        StaffInvitation invitation = invitations.findByTokenHashForUpdate(SecureTokens.hash(token))
                .orElseThrow(IdentityErrors::invitationInvalid);
        requireUsable(invitation);
        if (staff.existsByEmail(invitation.email())) {
            // The inviting restaurant's name only: which restaurant the email belongs to is never revealed.
            throw IdentityErrors.emailTaken(restaurantDetails(invitation));
        }
        Instant now = clock.instant();
        StaffUser user = staffService.create(new StaffUser(
                RestaurantId.of(invitation.restaurantId()), invitation.email(),
                passwordEncoder.encode(password), displayName.trim(), invitation.role(), now));
        invitation.accept(now);
        return staffService.startSession(user);
    }

    /** The name of the restaurant that sent this invitation, or null if not known yet. */
    public String restaurantName(StaffInvitation invitation) {
        return restaurantNames.find(invitation.restaurantId()).orElse(null);
    }

    private Map<String, String> restaurantDetails(StaffInvitation invitation) {
        Map<String, String> details = new HashMap<>();
        details.put("restaurantName", restaurantName(invitation)); // may be null: the field is still present
        return details;
    }

    private void requireUsable(StaffInvitation invitation) {
        Instant now = clock.instant();
        if (invitation.status() != StaffInvitation.Status.PENDING) {
            throw IdentityErrors.invitationInvalid();
        }
        if (!invitation.isUsable(now)) {
            throw IdentityErrors.invitationExpired(restaurantDetails(invitation));
        }
    }
}
