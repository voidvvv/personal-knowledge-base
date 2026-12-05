package com.zhaokx.personalkb;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 4.2/12.1 分层规则（ArchUnit 强制）。
 */
class ArchitectureTest {

    private static final JavaClasses CLASSES = new ClassFileImporter().importPackages("com.zhaokx.personalkb");

    @Test
    void common_doesNotDependOnBusinessModules() {
        ArchRule rule = noClasses().that().resideInAPackage("..common..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "..category..", "..document..", "..webingest..", "..chat..", "..system..");
        rule.allowEmptyShould(true).check(CLASSES);
    }

    @Test
    void businessModules_doNotDependOnEachOtherExceptAllowedEdges() {
        ArchRule rule = noClasses().that().resideInAPackage("..category..")
                .should().dependOnClassesThat(). resideInAnyPackage("..document..", "..webingest..", "..chat..");
        rule.allowEmptyShould(true).check(CLASSES);
        ArchRule rule2 = noClasses().that().resideInAPackage("..document..")
                .should().dependOnClassesThat(). resideInAnyPackage("..category..", "..webingest..", "..chat..");
        rule2.allowEmptyShould(true).check(CLASSES);
    }

    @Test
    void webingest_and_chat_dependOnlyOnAllowedModules() {
        ArchRule rule = noClasses().that().resideInAPackage("..webingest..")
                .should().dependOnClassesThat(). resideInAnyPackage("..category..", "..chat..");
        rule.allowEmptyShould(true).check(CLASSES);
        ArchRule rule2 = noClasses().that().resideInAPackage("..chat..")
                .should().dependOnClassesThat(). resideInAnyPackage("..category..", "..webingest..");
        rule2.allowEmptyShould(true).check(CLASSES);
    }

    @Test
    void domainLayer_hasNoWebOrPersistenceDependencies() {
        ArchRule rule = noClasses().that().resideInAnyPackage("..domain..", "..llm..")
                .should().dependOnClassesThat(). resideInAnyPackage(
                        "org.springframework.web..", "org.springframework.jdbc..",
                        "com.fasterxml.jackson..", "tools.jackson..");
        rule.allowEmptyShould(true).check(CLASSES);
    }

    @Test
    void transactionalOnlyInApplicationLayer() {
        ArchRule rule = com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes()
                .that().resideOutsideOfPackages("..application..")
                .should().notBeAnnotatedWith("org.springframework.transaction.annotation.Transactional");
        rule.allowEmptyShould(true).check(CLASSES);
    }
}
