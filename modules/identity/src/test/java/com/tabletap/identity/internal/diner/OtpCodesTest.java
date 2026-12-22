package com.tabletap.identity.internal.diner;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class OtpCodesTest {

    private final OtpCodes codes = new OtpCodes("a-test-secret-that-is-long-enough!!".getBytes());

    @Test
    void codesAreSixDigitsIncludingLeadingZeros() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            String code = codes.generate();
            assertThat(code).matches("\\d{6}");
            seen.add(code);
        }
        assertThat(seen).hasSizeGreaterThan(1990);
    }

    @Test
    void hashDependsOnTheSecretAndTheOtpId() {
        UUID id = UUID.randomUUID();
        OtpCodes otherSecret = new OtpCodes("a-different-secret-that-is-long-enough".getBytes());

        assertThat(codes.hash(id, "123456")).isEqualTo(codes.hash(id, "123456"));
        assertThat(codes.hash(id, "123456")).isNotEqualTo(otherSecret.hash(id, "123456"));
        assertThat(codes.hash(id, "123456")).isNotEqualTo(codes.hash(UUID.randomUUID(), "123456"));
        assertThat(codes.hash(id, "123456")).doesNotContain("123456");
    }

    @Test
    void comparisonIsExact() {
        UUID id = UUID.randomUUID();
        assertThat(OtpCodes.matches(codes.hash(id, "123456"), codes.hash(id, "123456"))).isTrue();
        assertThat(OtpCodes.matches(codes.hash(id, "123456"), codes.hash(id, "123457"))).isFalse();
    }
}
