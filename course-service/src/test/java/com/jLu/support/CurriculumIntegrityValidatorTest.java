package com.jLu.support;

// Implements: [REQ-21][REQ-22][INV-06] tasks.md T040 — 课程完整性校验器测试
// db-design.md#ENTITY-19/20/21/22、REL-13/14/15、INV-06（知识点 ↔ 标准技能标签 N:M）
import com.jLu.support.CurriculumIntegrityValidator.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 课程完整性校验器测试。
 *
 * 校验规则（REQ-21/22）：
 *   1. 课程体系至少有 1 门课程
 *   2. 每门课程至少有 1 个模块
 *   3. 每个模块至少有 1 个技能知识点
 *   4. 每个知识点至少关联 1 个标准技能标签（INV-06）
 */
class CurriculumIntegrityValidatorTest {

    private static CurriculumNode curriculum(String major, CurriculumNode... courses) {
        return new CurriculumNode(major, Arrays.asList(courses));
    }

    private static CurriculumNode course(String code, CurriculumNode... modules) {
        return new CurriculumNode(code, Arrays.asList(modules));
    }

    private static CurriculumNode module(String name, CurriculumNode... points) {
        return new CurriculumNode(name, Arrays.asList(points));
    }

    private static CurriculumNode pointWithTags(String code, String... tags) {
        List<String> tagList = new ArrayList<>();
        Collections.addAll(tagList, tags);
        CurriculumNode n = new CurriculumNode(code, Collections.emptyList());
        n.setTagCodes(tagList);
        return n;
    }

    // ---------- Happy Path ----------

    @Test
    @DisplayName("完整课程体系 → 校验通过，无缺陷")
    void shouldPassWhenComplete() {
        CurriculumNode root = curriculum("计算机科学",
            course("C001",
                module("模块1",
                    pointWithTags("P001", "JAVA", "JVM"),
                    pointWithTags("P002", "SPRING")),
                module("模块2",
                    pointWithTags("P003", "MYSQL"))
            ),
            course("C002",
                module("模块3",
                    pointWithTags("P004", "VUE", "JAVASCRIPT"))
            )
        );

        ValidationResult result = CurriculumIntegrityValidator.validate(root);
        assertThat(result.isValid()).isTrue();
        assertThat(result.defects()).isEmpty();
    }

    // ---------- 缺陷场景 ----------

    @Test
    @DisplayName("REQ-21：课程体系无课程 → 缺陷 EMPTY_COURSES")
    void shouldFlagEmptyCourses() {
        CurriculumNode root = curriculum("计算机科学");
        ValidationResult result = CurriculumIntegrityValidator.validate(root);

        assertThat(result.isValid()).isFalse();
        assertThat(result.defects()).extracting(Defect::type)
            .containsExactly(DefectType.EMPTY_COURSES);
    }

    @Test
    @DisplayName("REQ-21：课程无模块 → 缺陷 EMPTY_MODULES")
    void shouldFlagEmptyModules() {
        CurriculumNode root = curriculum("计算机科学",
            course("C001")  // 无模块
        );
        ValidationResult result = CurriculumIntegrityValidator.validate(root);

        assertThat(result.isValid()).isFalse();
        assertThat(result.defects()).extracting(Defect::type)
            .containsExactly(DefectType.EMPTY_MODULES);
    }

    @Test
    @DisplayName("REQ-21：模块无知识点 → 缺陷 EMPTY_POINTS")
    void shouldFlagEmptyPoints() {
        CurriculumNode root = curriculum("计算机科学",
            course("C001",
                module("模块1")  // 无知识点
            )
        );
        ValidationResult result = CurriculumIntegrityValidator.validate(root);

        assertThat(result.isValid()).isFalse();
        assertThat(result.defects()).extracting(Defect::type)
            .containsExactly(DefectType.EMPTY_POINTS);
    }

    @Test
    @DisplayName("INV-06：知识点无关联标准技能标签 → 缺陷 NO_TAG_MAPPING")
    void shouldFlagPointWithoutTag() {
        CurriculumNode root = curriculum("计算机科学",
            course("C001",
                module("模块1",
                    pointWithTags("P001", "JAVA"),
                    pointWithTags("P002")  // 无标签
                )
            )
        );
        ValidationResult result = CurriculumIntegrityValidator.validate(root);

        assertThat(result.isValid()).isFalse();
        assertThat(result.defects()).extracting(Defect::type)
            .containsExactly(DefectType.NO_TAG_MAPPING);
        // 缺陷定位到 P002
        assertThat(result.defects().get(0).nodeCode()).isEqualTo("P002");
    }

    @Test
    @DisplayName("多缺陷同时存在 → 全部暴露，不静默掩盖")
    void shouldReportAllDefects() {
        // 混合多种缺陷
        CurriculumNode root = curriculum("计算机科学",
            course("C001",
                module("模块1", pointWithTags("P001", "JAVA")),
                module("模块2")  // EMPTY_POINTS
            ),
            course("C002"),  // EMPTY_MODULES
            course("C003",
                module("模块3", pointWithTags("P003"))  // NO_TAG_MAPPING
            )
        );
        ValidationResult result = CurriculumIntegrityValidator.validate(root);

        assertThat(result.isValid()).isFalse();
        assertThat(result.defects()).extracting(Defect::type)
            .containsExactlyInAnyOrder(
                DefectType.EMPTY_MODULES,
                DefectType.EMPTY_POINTS,
                DefectType.NO_TAG_MAPPING);
    }

    @Test
    @DisplayName("FAIL-FAST：根节点为 null → 显式异常")
    void shouldRejectNullInput() {
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> CurriculumIntegrityValidator.validate(null));
    }
}
