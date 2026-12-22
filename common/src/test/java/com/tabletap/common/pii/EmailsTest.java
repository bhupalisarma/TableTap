package com.tabletap.common.pii;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EmailsTest {

    @Test
    void normalisesForStorageAndLookup() {
        assertThat(Emails.normalize("  Asha.Owner@Example.COM ")).isEqualTo("asha.owner@example.com");
    }

    @Test
    void masksForLogs() {
        assertThat(Emails.mask("asha@example.com")).isEqualTo("a***@example.com");
        assertThat(Emails.mask("broken")).isEqualTo("***");
        assertThat(Emails.mask(null)).isEqualTo("<none>");
    }
}
