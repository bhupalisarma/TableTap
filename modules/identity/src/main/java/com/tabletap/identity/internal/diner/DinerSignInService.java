package com.tabletap.identity.internal.diner;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.catalog.api.TableRef;
import com.tabletap.common.error.ApiException;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.identity.OtpRequested;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.pii.Emails;
import com.tabletap.common.ratelimit.RateLimitExceededException;
import com.tabletap.identity.internal.IdentityErrors;
import com.tabletap.identity.internal.config.IdentityProperties;
import com.tabletap.identity.internal.token.AccessTokenIssuer;

/**
 * Diner sign-in by email one-time code, at a specific table. The table comes from the QR code's token,
 * resolved by the catalog module; the diner's token carries that restaurant and table.
 */
@Service
public class DinerSignInService {

    /** A rejected code. Not rolled back, so the counted attempt (and any lock) is kept. */
    static class CodeRejected extends ApiException {
        CodeRejected(String code, String message) {
            super(HttpStatus.BAD_REQUEST, code, message);
        }
    }

    public record CodeSent(Duration expiresIn, Duration resendAfter) {
    }

    public record SignedIn(AccessTokenIssuer.AccessToken accessToken, TableRef table) {
    }

    private final ObjectProvider<TableDirectory> tables;
    private final DinerOtpRepository otps;
    private final DinerIdentities identities;
    private final OtpCodes codes;
    private final AccessTokenIssuer accessTokens;
    private final ModuleOutbox outbox;
    private final IdentityProperties.Otp settings;
    private final Clock clock;

    public DinerSignInService(ObjectProvider<TableDirectory> tables, DinerOtpRepository otps, DinerIdentities identities,
            OtpCodes codes, AccessTokenIssuer accessTokens, @Qualifier("identityOutbox") ModuleOutbox identityOutbox, IdentityProperties properties,
            Clock clock) {
        this.tables = tables;
        this.otps = otps;
        this.identities = identities;
        this.codes = codes;
        this.accessTokens = accessTokens;
        this.outbox = identityOutbox;
        this.settings = properties.otp();
        this.clock = clock;
    }

    /**
     * Sends a new code, replacing any pending one. Refused within the resend cooldown. The code itself
     * travels only in the {@link OtpRequested} event to the notification module.
     */
    @Transactional
    public CodeSent requestCode(String tableToken, String email) {
        TableRef table = resolve(tableToken);
        UUID restaurantId = table.restaurantId().value();
        String normalized = Emails.normalize(email);
        Instant now = clock.instant();

        otps.findFirstByRestaurantIdAndEmailOrderByCreatedAtDesc(restaurantId, normalized).ifPresent(latest -> {
            Duration since = Duration.between(latest.createdAt(), now);
            if (since.compareTo(settings.resendCooldown()) < 0) {
                throw new RateLimitExceededException("OTP_COOLDOWN", "Please wait before requesting another code",
                        settings.resendCooldown().minus(since));
            }
        });
        otps.findByRestaurantIdAndEmailAndStatus(restaurantId, normalized, DinerOtp.Status.PENDING)
                .forEach(DinerOtp::supersede);

        UUID otpId = UUID.randomUUID();
        String code = codes.generate();
        Instant expiresAt = now.plus(settings.ttl());
        otps.save(new DinerOtp(otpId, restaurantId, table.tableId(), normalized, codes.hash(otpId, code), now, expiresAt));
        outbox.append(EventEnvelope.of(table.restaurantId(),
                new OtpRequested(otpId, normalized, code, table.tableId(), expiresAt), clock));
        return new CodeSent(settings.ttl(), settings.resendCooldown());
    }

    /** Checks the code and, if right, issues a diner token for this restaurant and table. */
    @Transactional(noRollbackFor = CodeRejected.class)
    public SignedIn verify(String tableToken, String email, String code) {
        TableRef table = resolve(tableToken);
        UUID restaurantId = table.restaurantId().value();
        String normalized = Emails.normalize(email);
        Instant now = clock.instant();

        DinerOtp otp = otps.findFirstWithLockByRestaurantIdAndEmailOrderByCreatedAtDesc(restaurantId, normalized)
                .orElseThrow(DinerSignInService::wrongCode);
        if (!otp.tableId().equals(table.tableId())) {
            throw wrongCode(); // a code is only valid at the table it was requested for
        }
        switch (otp.verify(codes.hash(otp.id(), code), now, settings.maxAttempts())) {
            case VERIFIED -> {
                UUID dinerId = identities.recordVerified(restaurantId, normalized, now);
                return new SignedIn(accessTokens.diner(dinerId, table.restaurantId(), table.tableId(), table.tokenGeneration()), table);
            }
            case EXPIRED -> throw new CodeRejected("OTP_EXPIRED", "This code has expired; request a new one");
            case LOCKED -> throw new CodeRejected("OTP_LOCKED", "Too many wrong attempts; request a new code");
            case WRONG_CODE, NOT_PENDING -> throw wrongCode();
        }
        throw new IllegalStateException("unreachable");
    }

    private TableRef resolve(String tableToken) {
        TableDirectory directory = tables.getIfAvailable();
        if (directory == null) {
            throw IdentityErrors.dinerSignInUnavailable(); // until catalog implements TableDirectory (Phase 2)
        }
        return directory.findByToken(tableToken).orElseThrow(IdentityErrors::tableNotFound);
    }

    private static CodeRejected wrongCode() {
        return new CodeRejected("OTP_INVALID", "The code is incorrect");
    }
}
