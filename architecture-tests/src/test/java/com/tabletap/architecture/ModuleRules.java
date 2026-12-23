package com.tabletap.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.util.List;
import java.util.Optional;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

/**
 * Module boundary rules. Parameterised by the root package so the same rules can be run against the
 * real code ({@code com.tabletap}) and against deliberately broken fixtures, proving they catch
 * violations.
 */
final class ModuleRules {

    static final List<String> MODULES = List.of("identity", "catalog", "ordering", "realtime", "notification");

    private ModuleRules() {
    }

    /** A module may use another module only through that module's {@code api} package. */
    static ArchRule modulesUseEachOtherOnlyThroughTheirApi(String root) {
        return classes().that().resideInAnyPackage(modulePackages(root))
                .should(new ArchCondition<>("use other modules only through their api package") {
                    @Override
                    public void check(JavaClass source, ConditionEvents events) {
                        String own = moduleOf(root, source.getPackageName()).orElseThrow();
                        for (Dependency dependency : source.getDirectDependenciesFromSelf()) {
                            String targetPackage = dependency.getTargetClass().getBaseComponentType().getPackageName();
                            Optional<String> target = moduleOf(root, targetPackage);
                            if (target.isPresent() && !target.get().equals(own)
                                    && !isInPackage(targetPackage, root + "." + target.get() + ".api")) {
                                events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                            }
                        }
                    }
                })
                .allowEmptyShould(true)
                .because("modules communicate only through their public API or events (hard rule 6)");
    }

    /** Business modules must not know which run mode they are in. */
    static ArchRule modulesDoNotDependOnPlatformImplementations(String root) {
        return noClasses().that().resideInAnyPackage(modulePackages(root))
                .should().dependOnClassesThat().resideInAPackage(root + ".platform..")
                .allowEmptyShould(true)
                .because("business code uses the ports in common; only configuration picks the implementation");
    }

    /** common is shared by everything, so it must depend on nothing project-specific. */
    static ArchRule commonDependsOnNoModule(String root) {
        String[] forbidden = concat(modulePackages(root), root + ".platform..");
        return noClasses().that().resideInAPackage(root + ".common..")
                .should().dependOnClassesThat().resideInAnyPackage(forbidden)
                .allowEmptyShould(true)
                .because("common holds shared definitions only, with no business logic");
    }

    /** A module's public API must not leak its internals. */
    static ArchRule apiDoesNotExposeInternals(String root) {
        return classes().that().resideInAnyPackage(MODULES.stream().map(m -> root + "." + m + ".api..").toArray(String[]::new))
                .should(new ArchCondition<>("not depend on their own module's internals") {
                    @Override
                    public void check(JavaClass source, ConditionEvents events) {
                        String own = moduleOf(root, source.getPackageName()).orElseThrow();
                        String apiPackage = root + "." + own + ".api";
                        for (Dependency dependency : source.getDirectDependenciesFromSelf()) {
                            String targetPackage = dependency.getTargetClass().getBaseComponentType().getPackageName();
                            if (moduleOf(root, targetPackage).filter(own::equals).isPresent()
                                    && !isInPackage(targetPackage, apiPackage)) {
                                events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                            }
                        }
                    }
                })
                .allowEmptyShould(true)
                .because("other modules may only see the api package, so it must stand on its own");
    }

    /** Each module's JPA entities must live in that module's own schema. */
    static ArchRule entitiesLiveInTheirModulesSchema(String root) {
        return classes().that().resideInAnyPackage(modulePackages(root))
                .and().areAnnotatedWith("jakarta.persistence.Entity")
                .should(new ArchCondition<>("be mapped with @Table(schema = <own module>)") {
                    @Override
                    public void check(JavaClass entity, ConditionEvents events) {
                        String own = moduleOf(root, entity.getPackageName()).orElseThrow();
                        Optional<String> schema = entity.tryGetAnnotationOfType("jakarta.persistence.Table")
                                .map(ModuleRules::schemaOf);
                        if (schema.isEmpty() || !schema.get().equals(own)) {
                            events.add(SimpleConditionEvent.violated(entity, entity.getName()
                                    + " is mapped to schema '" + schema.orElse("<none>") + "' but belongs to module '" + own + "'"));
                        }
                    }
                })
                .allowEmptyShould(true)
                .because("a module never reads another module's tables (hard rule 6)");
    }

    /**
     * A module's HTTP client (microservices mode) stands in for the module in other services, where the
     * module's implementation is absent: it may use the module's api, never its internals.
     */
    static ArchRule clientsUseOnlyTheirModulesApi(String root) {
        return classes().that().resideInAnyPackage(MODULES.stream().map(m -> root + "." + m + ".client..").toArray(String[]::new))
                .should(new ArchCondition<>("use only their own module's api") {
                    @Override
                    public void check(JavaClass source, ConditionEvents events) {
                        String own = moduleOf(root, source.getPackageName()).orElseThrow();
                        for (Dependency dependency : source.getDirectDependenciesFromSelf()) {
                            String targetPackage = dependency.getTargetClass().getBaseComponentType().getPackageName();
                            if (moduleOf(root, targetPackage).filter(own::equals).isPresent()
                                    && !isInPackage(targetPackage, root + "." + own + ".api")
                                    && !isInPackage(targetPackage, root + "." + own + ".client")) {
                                events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                            }
                        }
                    }
                })
                .allowEmptyShould(true)
                .because("the client runs in services that do not contain the module's implementation");
    }

    /** Run-mode implementations serve every module through the ports in common, and know none of them. */
    static ArchRule platformDependsOnNoModule(String root) {
        return noClasses().that().resideInAPackage(root + ".platform..")
                .should().dependOnClassesThat().resideInAnyPackage(modulePackages(root))
                .allowEmptyShould(true)
                .because("a platform implementation must work for whichever modules a service contains");
    }

    static List<ArchRule> all(String root) {
        return List.of(
                modulesUseEachOtherOnlyThroughTheirApi(root),
                modulesDoNotDependOnPlatformImplementations(root),
                commonDependsOnNoModule(root),
                apiDoesNotExposeInternals(root),
                entitiesLiveInTheirModulesSchema(root),
                clientsUseOnlyTheirModulesApi(root),
                platformDependsOnNoModule(root));
    }

    static Optional<String> moduleOf(String root, String packageName) {
        return MODULES.stream().filter(m -> isInPackage(packageName, root + "." + m)).findFirst();
    }

    private static boolean isInPackage(String packageName, String parent) {
        return packageName.equals(parent) || packageName.startsWith(parent + ".");
    }

    private static String[] modulePackages(String root) {
        return MODULES.stream().map(m -> root + "." + m + "..").toArray(String[]::new);
    }

    private static String[] concat(String[] values, String extra) {
        String[] result = java.util.Arrays.copyOf(values, values.length + 1);
        result[values.length] = extra;
        return result;
    }

    private static String schemaOf(JavaAnnotation<JavaClass> table) {
        return table.get("schema").map(Object::toString).orElse("");
    }
}
