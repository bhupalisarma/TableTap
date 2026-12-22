package com.tabletap.catalog.internal.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CatalogPropertiesTest {

    @Test
    void tableUrlsAreBuiltFromTheFrontendBaseUrl() {
        assertThat(new CatalogProperties("https://app.example.com/", 60).tableUrl("t_abc"))
                .isEqualTo("https://app.example.com/t/t_abc");
    }

    @Test
    void anythingButAnHttpUrlFailsStartup() {
        assertThatThrownBy(() -> new CatalogProperties("javascript:alert(1)", 60))
                .hasMessageContaining("FRONTEND_BASE_URL");
        assertThatThrownBy(() -> new CatalogProperties("ftp://files.example.com", 60))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
