package com.jLu;

// Implements: [ARCH-ADR-01] tasks.md T002 — plan.md#2.4 传统 MVC 包结构与依赖规则（course-service 同构）
// 依赖规则只约束生产代码（与 data-service PackageDependencyTest 同口径：DO_NOT_INCLUDE_TESTS；
// 测试类直建 Mapper/Controller 替身属测试装配，不构成 Controller 越层，2026-12-03 对齐既有裁决）
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

class PackageDependencyTest {

    private static final String[] MVC_PACKAGES = {
            "controller", "service", "service.impl", "service.support",
            "mapper", "entity", "dto", "client", "config", "exception"
    };

    @Test
    void mvcPackageSkeleton_shouldMatchPlanLayout() {
        for (String pkg : MVC_PACKAGES) {
            String resource = "com/jLu/" + pkg.replace('.', '/') + "/package-info.class";
            assertThat(getClass().getClassLoader().getResource(resource))
                    .as("包 com.jLu.%s 必须存在（plan.md#2.4）", pkg)
                    .isNotNull();
        }
    }

    @Test
    void controller_mustNotAccessMapperOrClient_directly() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.jLu");
        ArchRule rule = noClasses()
                .that().resideInAPackage("..controller..")
                .should().dependOnClassesThat().resideInAnyPackage("..mapper..", "..client..")
                .because("Controller 只做 HTTP 适配，禁止直接访问 Mapper/Client（plan.md#2.4）");
        rule.check(classes);
    }
}
