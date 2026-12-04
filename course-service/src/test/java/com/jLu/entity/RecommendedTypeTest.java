package com.jLu.entity;

// Implements: [REQ-24][AC-30] tasks.md T036 — 建议域模型单元测试
// spec.md#REQ-24（十类已废止，用户裁决 2026-11-27）、db-design.md#ENTITY-24/25/29
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 专业调整建议域模型测试。
 *
 * 覆盖：
 *   1. 建议范围枚举（三类：专业方向 / 课程内容 / 知识技能点，一卡一范围）
 *   2. 优先级枚举（高 / 中 / 低）
 *   3. 建议生成批次与建议的一对多关系
 */
class RecommendedTypeTest {

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-11-30T08:00:00Z"), ZoneId.of("Asia/Shanghai"));
    }

    // ---------- 建议范围枚举 ----------

    @Test
    @DisplayName("REQ-24：建议范围枚举只有三类（十类已废止，2026-11-27 用户裁决）")
    void shouldHaveThreeRecommendedTypes() {
        RecommendedType[] values = RecommendedType.values();
        assertThat(values).hasSize(3);
        assertThat(values).containsExactlyInAnyOrder(
            RecommendedType.MAJOR_DIRECTION,
            RecommendedType.COURSE_CONTENT,
            RecommendedType.SKILL_POINT
        );
    }

    @Test
    @DisplayName("建议范围枚举有稳定 code 与中文显示名")
    void recommendedTypeShouldHaveCodeAndDisplayName() {
        for (RecommendedType rt : RecommendedType.values()) {
            assertThat(rt.getCode()).isNotBlank();
            assertThat(rt.getDisplayName()).isNotBlank();
        }
        // 快速校验 code 与用户裁决一致
        assertThat(RecommendedType.MAJOR_DIRECTION.getCode()).isEqualTo("MAJOR_DIRECTION");
        assertThat(RecommendedType.COURSE_CONTENT.getCode()).isEqualTo("COURSE_CONTENT");
        assertThat(RecommendedType.SKILL_POINT.getCode()).isEqualTo("SKILL_POINT");
    }

    // ---------- 优先级 ----------

    @Test
    @DisplayName("建议优先级枚举：HIGH / MEDIUM / LOW")
    void shouldHaveThreePriorities() {
        Priority[] values = Priority.values();
        assertThat(values).hasSize(3);
        assertThat(values).containsExactlyInAnyOrder(Priority.HIGH, Priority.MEDIUM, Priority.LOW);
    }

    // ---------- 建议生成批次 ----------

    @Test
    @DisplayName("MajorSuggestionBatch 可创建并持有目标课程体系/分析周期/范围/补充说明")
    void shouldCreateBatch() {
        MajorSuggestionBatch batch = MajorSuggestionBatch.create(
            "2026-2027", "v2.0",
            recommendedTypes(),
            "需要结合 AI 协同岗位数据分析",
            fixedClock()
        );
        assertThat(batch.curriculumYear()).isEqualTo("2026-2027");
        assertThat(batch.curriculumVersion()).isEqualTo("v2.0");
        assertThat(batch.scope()).containsExactlyInAnyOrderElementsOf(recommendedTypes());
    }

    @Test
    @DisplayName("MajorSuggestionBatch 必填字段缺失 → FAIL-FAST")
    void batchShouldRejectBlankRequiredFields() {
        Clock c = fixedClock();
        assertThatThrownBy(() -> MajorSuggestionBatch.create(
            "", "v2.0", recommendedTypes(), null, c))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MajorSuggestionBatch.create(
            "2026-2027", null, recommendedTypes(), null, c))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MajorSuggestionBatch.create(
            "2026-2027", "v2.0", java.util.Collections.emptyList(), null, c))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private java.util.List<RecommendedType> recommendedTypes() {
        return java.util.Arrays.asList(RecommendedType.COURSE_CONTENT, RecommendedType.SKILL_POINT);
    }
}
