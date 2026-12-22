package com.tabletap.common.events.identity;

import java.time.Instant;
import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A diner asked for a one-time sign-in code. The notification module emails it. Carries the code, so it
 * is redacted from {@link #toString()}; the code is useless after {@link #expiresAt()}.
 */
@EventType(name = "OtpRequested", version = 1)
public record OtpRequested(UUID otpId, String email, String code, UUID tableId, Instant expiresAt)
        implements DomainEvent {

    @Override
    public String toString() {
        return "OtpRequested[otpId=" + otpId + ", tableId=" + tableId + ", expiresAt=" + expiresAt + "]";
    }
}
