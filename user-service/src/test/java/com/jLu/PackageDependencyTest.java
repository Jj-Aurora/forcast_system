package com.jLu;

// Implements: [ARCH-ADR-01] tasks.md T002 — plan.md#2.4 传统 MVC 包结构与依赖规则
// Controller 不得直接访问 Mapper/Client；包结构必须与 plan.md#2.4 一致。
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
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
        JavaClasses classes = new ClassFileImporter().importPackages("com.jLu");
        ArchRule rule = noClasses()
                .that().resideInAPackage("..controller..")
                .should().dependOnClassesThat().resideInAnyPackage("..mapper..", "..client..")
                .because("Controller 只做 HTTP 适配，禁止直接访问 Mapper/Client（plan.md#2.4）");
        rule.check(classes);
    }
}
