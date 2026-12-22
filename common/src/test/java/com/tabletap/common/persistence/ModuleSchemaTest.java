package com.tabletap.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class ModuleSchemaTest {

    @Test
    void migrationsLiveInAFolderNamedAfterTheSchema() {
        assertThat(new ModuleSchema("ordering").migrationLocation()).isEqualTo("classpath:db/migration/ordering");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"Ordering", "1abc", "public;drop", "a-b", "a.b"})
    void rejectsNamesThatAreNotPlainLowercaseIdentifiers(String name) {
        assertThatThrownBy(() -> new ModuleSchema(name)).isInstanceOf(IllegalArgumentException.class);
    }
}
