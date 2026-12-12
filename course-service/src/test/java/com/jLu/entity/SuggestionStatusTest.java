package com.jLu.entity;

// Implements: [REQ-25] tasks.md T038 — 专业调整建议状态机测试
// plan.md#2.3 专业调整建议状态图、db-design.md#ENTITY-24
// 〔2026-12-11 裁决：课程更新免审批，课程更新建议状态机随维护→建议→审批链路裁撤删除〕
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 专业调整建议状态机测试。
 *
 * 专业调整建议（MajorAdjustmentSuggestion）：
 *   初始：AI 生成 → 待更新
 *   待更新 → 已生效（专业负责人采纳即生效）
 *   待更新 → 不采纳
 *
 * 不变量：
 *   - FAIL-FAST：未采纳不得生效（AC-32 AI 建议采纳部分）
 */
class SuggestionStatusTest {

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-11-30T08:00:00Z"), ZoneId.of("Asia/Shanghai"));
    }

    // ============== MajorAdjustmentSuggestion 状态机 ==============

    @Test
    @DisplayName("专业调整建议：初始态 待更新（AI 生成）")
    void majorShouldStartInPendingUpdate() {
        MajorAdjustmentSuggestion m = MajorAdjustmentSuggestion.createAuto("ADJ-001", "课程内容",
            RecommendedType.COURSE_CONTENT, fixedClock());
        assertThat(m.status()).isEqualTo(MajorAdjustmentSuggestion.Status.PENDING_UPDATE);
    }

    @Test
    @DisplayName("专业调整建议：待更新 → 已生效（专业负责人采纳即生效）")
    void majorPendingToEffective() {
        MajorAdjustmentSuggestion m = MajorAdjustmentSuggestion.createAuto("ADJ-001", "课程内容",
            RecommendedType.COURSE_CONTENT, fixedClock());
        MajorAdjustmentSuggestion effective = m.adopt();
        assertThat(effective.status()).isEqualTo(MajorAdjustmentSuggestion.Status.EFFECTIVE);
    }

    @Test
    @DisplayName("专业调整建议：待更新 → 不采纳")
    void majorPendingToNotAdopted() {
        MajorAdjustmentSuggestion m = MajorAdjustmentSuggestion.createAuto("ADJ-001", "课程内容",
            RecommendedType.COURSE_CONTENT, fixedClock());
        MajorAdjustmentSuggestion notAdopted = m.notAdopt();
        assertThat(notAdopted.status()).isEqualTo(MajorAdjustmentSuggestion.Status.NOT_ADOPTED);
    }

    @Test
    @DisplayName("FAIL-FAST：专业调整建议终态不可再迁移（已生效/不采纳）")
    void majorTerminalShouldBeFinal() {
        MajorAdjustmentSuggestion effective = MajorAdjustmentSuggestion.createAuto(
            "ADJ-001", "标题", RecommendedType.COURSE_CONTENT, fixedClock()).adopt();
        assertThatThrownBy(effective::notAdopt).isInstanceOf(IllegalStateException.class);

        MajorAdjustmentSuggestion notAdopted = MajorAdjustmentSuggestion.createAuto(
            "ADJ-002", "标题", RecommendedType.COURSE_CONTENT, fixedClock()).notAdopt();
        assertThatThrownBy(notAdopted::adopt).isInstanceOf(IllegalStateException.class);
    }
}
