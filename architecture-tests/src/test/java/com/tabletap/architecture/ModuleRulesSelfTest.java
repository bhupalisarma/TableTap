package com.tabletap.architecture;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;

/**
 * Proves the rules would fail the build: each rule must reject the deliberately broken fixtures in
 * {@code com.tabletap.archfixture.bad} and accept the correct ones in {@code ...good}.
 */
class ModuleRulesSelfTest {

    private static final String BAD = "com.tabletap.archfixture.bad";
    private static final String GOOD = "com.tabletap.archfixture.good";
    private static final JavaClasses BAD_CLASSES = new ClassFileImporter().importPackages(BAD);
    private static final JavaClasses GOOD_CLASSES = new ClassFileImporter().importPackages(GOOD);

    @TestFactory
    Stream<DynamicTest> everyRuleRejectsAViolation() {
        return ModuleRules.all(BAD).stream().map(rule -> DynamicTest.dynamicTest(rule.getDescription(),
                () -> assertThatThrownBy(() -> rule.check(BAD_CLASSES)).isInstanceOf(AssertionError.class)));
    }

    @TestFactory
    Stream<DynamicTest> everyRuleAcceptsCorrectCode() {
        return ModuleRules.all(GOOD).stream().map(rule -> DynamicTest.dynamicTest(rule.getDescription(),
                () -> assertThatCode(() -> rule.check(GOOD_CLASSES)).doesNotThrowAnyException()));
    }
}
