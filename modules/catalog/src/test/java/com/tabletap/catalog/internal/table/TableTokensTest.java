package com.tabletap.catalog.internal.table;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class TableTokensTest {

    @Test
    void tokensAreWellFormedAndDistinct() {
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            String token = TableTokens.generate();
            assertThat(TableTokens.wellFormed(token)).isTrue();
            tokens.add(token);
        }
        assertThat(tokens).hasSize(10_000);
    }

    @Test
    void malformedInputNeverReachesTheDatabase() {
        assertThat(TableTokens.wellFormed(null)).isFalse();
        assertThat(TableTokens.wellFormed("t_short")).isFalse();
        assertThat(TableTokens.wellFormed("x_AAAAAAAAAAAAAAAAAAAAAA")).isFalse();
        assertThat(TableTokens.wellFormed("t_AAAAAAAAAAAAAAAAAAAAA'")).isFalse();
    }

    @Test
    void qrSizesAreBounded() {
        assertThat(QrCodes.png("https://example.com/t/x", QrCodes.MIN_SIZE)).isNotEmpty();
        assertThatThrownBy(() -> QrCodes.png("x", QrCodes.MAX_SIZE + 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> QrCodes.png("x", QrCodes.MIN_SIZE - 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
