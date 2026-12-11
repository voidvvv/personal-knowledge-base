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
        // 4.2：category 调用 document 提供的"按知识库删除"用例接口（CategoryDocumentCleanupPort），
        // 这是唯一允许的 category → document 依赖
        ArchRule rule = noClasses().that().resideInAPackage("..category..")
                .should().dependOnClassesThat(). resideInAnyPackage("..webingest..", "..chat..");
        rule.allowEmptyShould(true).check(CLASSES);
        ArchRule rule2 = noClasses().that().resideInAPackage("..document..")
                .should().dependOnClassesThat(). resideInAnyPackage("..category..", "..webingest..", "..chat..", "..memo..");
        rule2.allowEmptyShould(true).check(CLASSES);
    }

    /** 20.2：memo 依赖 document（SPI 与用例接口），不依赖 category/webingest/chat；document 不依赖 memo。 */
    @Test
    void memo_dependsOnlyOnDocumentAndCommon() {
        ArchRule rule = noClasses().that().resideInAPackage("..memo..")
                .should().dependOnClassesThat(). resideInAnyPackage("..category..", "..webingest..", "..chat..");
        rule.allowEmptyShould(true).check(CLASSES);
    }

    @Test
    void webingest_and_chat_dependOnlyOnAllowedModules() {
        ArchRule rule = noClasses().that().resideInAPackage("..webingest..")
                .should().dependOnClassesThat(). resideInAnyPackage("..category..", "..chat..");
        rule.allowEmptyShould(true).check(CLASSES);
        ArchRule rule2 = noClasses().that().resideInAPackage("..chat..")
                .should().dependOnClassesThat(). resideInAnyPackage("..category..", "..webingest..", "..memo..");
        rule2.allowEmptyShould(true).check(CLASSES);
    }

    @Test
    void domainLayer_hasNoWebOrPersistenceDependencies() {
        // 12.2：对外部模型的 HTTP 调用只出现在 llm 模块的两个适配器里（llm.zhipu / llm.deepseek），
        // 所以 llm 包不禁止 spring-web（RestClient 是适配器的合法依赖）；domain 仍然完全禁止
        ArchRule rule = noClasses().that().resideInAPackage("..domain..")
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
