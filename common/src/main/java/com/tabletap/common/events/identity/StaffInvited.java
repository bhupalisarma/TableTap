package com.tabletap.common.events.identity;

import java.time.Instant;
import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * An owner invited someone to join their restaurant's staff. The notification module emails the
 * invitation link. Carries the one-time acceptance token, so it is redacted from {@link #toString()}.
 */
@EventType(name = "StaffInvited", version = 1)
public record StaffInvited(UUID invitationId, String email, String role, String invitedByName, String acceptToken,
        Instant expiresAt) implements DomainEvent {

    @Override
    public String toString() {
        return "StaffInvited[invitationId=" + invitationId + ", role=" + role + ", expiresAt=" + expiresAt + "]";
    }
}
