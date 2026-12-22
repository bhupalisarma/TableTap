package com.tabletap.identity.internal.diner;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class DinerOtpTest {

    private final OtpCodes codes = new OtpCodes("a-test-secret-that-is-long-enough!!".getBytes());
    private final Instant now = Instant.parse("2026-06-01T12:00:00Z");
    private final UUID id = UUID.randomUUID();
    private final DinerOtp otp = new DinerOtp(id, UUID.randomUUID(), UUID.randomUUID(), "d@example.com",
            codes.hash(id, "123456"), now, now.plus(Duration.ofMinutes(5)));

    @Test
    void theRightCodeWithinFiveMinutesVerifiesOnce() {
        assertThat(otp.verify(codes.hash(id, "123456"), now.plusSeconds(299), 5)).isEqualTo(DinerOtp.Outcome.VERIFIED);
        assertThat(otp.verify(codes.hash(id, "123456"), now.plusSeconds(300), 5)).isEqualTo(DinerOtp.Outcome.NOT_PENDING);
    }

    @Test
    void expiresAtExactlyFiveMinutes() {
        assertThat(otp.verify(codes.hash(id, "123456"), now.plus(Duration.ofMinutes(5)), 5))
                .isEqualTo(DinerOtp.Outcome.EXPIRED);
    }

    @Test
    void locksOnTheFifthWrongGuessAndStaysLocked() {
        for (int i = 1; i <= 4; i++) {
            assertThat(otp.verify(codes.hash(id, "000000"), now, 5)).isEqualTo(DinerOtp.Outcome.WRONG_CODE);
        }
        assertThat(otp.verify(codes.hash(id, "000000"), now, 5)).isEqualTo(DinerOtp.Outcome.LOCKED);
        assertThat(otp.attempts()).isEqualTo(5);
        assertThat(otp.verify(codes.hash(id, "123456"), now, 5)).isEqualTo(DinerOtp.Outcome.LOCKED);
        assertThat(otp.attempts()).as("no counting after lock").isEqualTo(5);
    }

    @Test
    void anExpiredCodeDoesNotCountAttempts() {
        otp.verify(codes.hash(id, "000000"), now.plus(Duration.ofMinutes(6)), 5);
        assertThat(otp.attempts()).isZero();
    }

    @Test
    void aSupersededCodeNoLongerWorks() {
        otp.supersede();
        assertThat(otp.verify(codes.hash(id, "123456"), now, 5)).isEqualTo(DinerOtp.Outcome.NOT_PENDING);
    }
}
