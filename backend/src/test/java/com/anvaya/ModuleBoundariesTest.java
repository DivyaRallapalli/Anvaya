package com.anvaya;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.base.DescribedPredicate.not;

class ModuleBoundariesTest {
    private static final String BASE = "com.anvaya.";
    private static final Map<String, Set<String>> PERMITTED = Map.of(
            "identity", Set.of(),
            "participants", Set.of(),
            "collections", Set.of("participants", "obligations", "links"),
            "obligations", Set.of(),
            "links", Set.of("obligations"),
            "simulation", Set.of("obligations"),
            "reconciliation", Set.of("collections", "obligations", "participants"),
            "reminders", Set.of("collections", "obligations", "links"));

    @Test
    void dependenciesFollowApprovedModuleGraphAndUsePublicInterfaces() {
        var classes = new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("com.anvaya");
        for (var entry : PERMITTED.entrySet()) {
            String source = BASE + entry.getKey() + "..";
            for (String target : PERMITTED.keySet()) {
                if (target.equals(entry.getKey())) {
                    continue;
                }
                String targetPackage = BASE + target;
                if (entry.getValue().contains(target)) {
                    noClasses().that().resideInAPackage(source)
                            .should().dependOnClassesThat(resideInAPackage(targetPackage + "..")
                                    .and(not(resideInAPackage(targetPackage + ".api.."))))
                            .allowEmptyShould(true).check(classes);
                } else {
                    noClasses().that().resideInAPackage(source)
                            .should().dependOnClassesThat().resideInAPackage(targetPackage + "..")
                            .allowEmptyShould(true).check(classes);
                }
            }
            noClasses().that().resideOutsideOfPackage(source)
                    .should().dependOnClassesThat(resideInAPackage(source)
                            .and(not(resideInAPackage(BASE + entry.getKey() + ".api.."))))
                    .allowEmptyShould(true).check(classes);
            noClasses().that().resideInAPackage(source)
                    .should().dependOnClassesThat().resideInAnyPackage(BASE + "config..", BASE + "application..", BASE + "web..")
                    .allowEmptyShould(true).check(classes);
        }
    }
}
