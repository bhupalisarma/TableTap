package com.tabletap.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/** Fails the build when production code breaks a module boundary. */
class ModuleBoundaryTest {

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.tabletap");

    /** Guards against rules passing vacuously because nothing was imported. */
    @Test
    void everyModuleWasImported() {
        for (String module : ModuleRules.MODULES) {
            String config = "com.tabletap." + module + "." + Character.toUpperCase(module.charAt(0)) + module.substring(1) + "Module";
            assertThat(PRODUCTION.contain(config)).as("imported %s", config).isTrue();
        }
        assertThat(PRODUCTION.contain("com.tabletap.common.events.EventPublisher")).isTrue();
        assertThat(PRODUCTION.contain("com.tabletap.catalog.client.CatalogClient")).isTrue();
        assertThat(PRODUCTION.contain("com.tabletap.platform.microservices.RabbitEventBus")).isTrue();
        assertThat(PRODUCTION.contain("com.tabletap.platform.inmemory.InMemoryEventBus")).isTrue();
        assertThat(PRODUCTION.stream().anyMatch(c -> c.getPackageName().startsWith("com.tabletap.archfixture")))
                .as("test fixtures must not be analysed as production code").isFalse();
    }

    @TestFactory
    Stream<DynamicTest> productionCodeRespectsModuleBoundaries() {
        return ModuleRules.all("com.tabletap").stream()
                .map(rule -> DynamicTest.dynamicTest(rule.getDescription(), () -> rule.check(PRODUCTION)));
    }
}
