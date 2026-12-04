package com.jLu;

// Implements: [ARCH-ADR-01] tasks.md T002 — plan.md#2.4 gateway 结构（route/filter/config，非 MVC 业务层）
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

class PackageDependencyTest {

    private static final String[] GATEWAY_PACKAGES = {"route", "filter", "config"};

    @Test
    void gatewayPackageSkeleton_shouldMatchPlanLayout() {
        for (String pkg : GATEWAY_PACKAGES) {
            String resource = "com/jLu/" + pkg.replace('.', '/') + "/package-info.class";
            assertThat(getClass().getClassLoader().getResource(resource))
                    .as("包 com.jLu.%s 必须存在（plan.md#2.4）", pkg)
                    .isNotNull();
        }
    }

    @Test
    void gateway_mustNotDependOnBlockingServletOrPersistenceApis() {
        JavaClasses classes = new ClassFileImporter().importPackages("com.jLu");
        ArchRule rule = noClasses()
                .should().dependOnClassesThat().resideInAnyPackage("javax.servlet..", "java.sql..")
                .because("Gateway 基于 WebFlux，不得承载阻塞业务逻辑（plan.md#2.4）");
        rule.check(classes);
    }
}
