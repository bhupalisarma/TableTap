package com.tabletap.realtime.internal;

import java.security.Principal;
import java.time.Instant;

import com.tabletap.common.security.AuthenticatedUser;

/** The user a STOMP connection authenticated as, and when their token runs out. */
record StompPrincipal(AuthenticatedUser user, Instant expiresAt) implements Principal {

    @Override
    public String getName() {
        return user.subjectId().toString();
    }
}
