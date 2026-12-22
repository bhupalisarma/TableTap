package com.tabletap.identity.internal.staff;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PasswordTest {

    private final Password.Validator validator = new Password.Validator();

    @Test
    void acceptsTenToSixtyFourCharacters() {
        assertThat(validator.isValid("a".repeat(10), null)).isTrue();
        assertThat(validator.isValid("a".repeat(64), null)).isTrue();
    }

    @Test
    void rejectsTooShortTooLongBlankAndNull() {
        assertThat(validator.isValid("a".repeat(9), null)).isFalse();
        assertThat(validator.isValid("a".repeat(65), null)).isFalse();
        assertThat(validator.isValid(" ".repeat(12), null)).isFalse();
        assertThat(validator.isValid(null, null)).isFalse();
    }

    @Test
    void rejectsPasswordsBcryptWouldTruncate() {
        String emoji = "\uD83D\uDE00"; // 4 bytes in UTF-8, 1 code point
        assertThat(validator.isValid(emoji.repeat(18), null)).as("72 bytes").isTrue();
        assertThat(validator.isValid(emoji.repeat(19), null)).as("76 bytes, 19 characters").isFalse();
    }
}
