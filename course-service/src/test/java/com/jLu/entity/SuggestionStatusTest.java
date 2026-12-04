package com.jLu.entity;

// Implements: [REQ-25][REQ-26][AC-32][AC-33] tasks.md T038 — 两类建议状态机测试
// plan.md#2.3 专业调整建议与课程更新建议状态图、db-design.md#ENTITY-24/26
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 专业调整建议 & 课程更新建议独立状态机测试。
 *
 * 专业调整建议（MajorAdjustmentSuggestion）：
 *   初始：AI 生成 → 待更新
 *   待更新 → 已生效（专业负责人采纳即生效）
 *   待更新 → 不采纳
 *
 * 课程更新建议（CourseUpdateSuggestion）：
 *   初始：教师提交 → 待审批
 *   待审批 → 已生效（专业负责人审批）
 *   待审批 → 已驳回
 *   已驳回 → 待审批（修改后重提）
 *   已驳回 → 已放弃
 *
 * 不变量：
 *   - INV-12：草稿/驳回/未采纳不触碰正式课程内容
 *   - FAIL-FAST：未采纳不得生效（AC-32）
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

    // ============== CourseUpdateSuggestion 状态机 ==============

    @Test
    @DisplayName("课程更新建议：初始态 待审批（教师提交）")
    void courseUpdateShouldStartInPendingApproval() {
        CourseUpdateSuggestion c = CourseUpdateSuggestion.createByTeacher("UPD-001",
            "新增 Java 课程", fixedClock());
        assertThat(c.status()).isEqualTo(CourseUpdateSuggestion.Status.PENDING_APPROVAL);
    }

    @Test
    @DisplayName("课程更新建议：待审批 → 已生效（专业负责人审批）")
    void courseUpdatePendingToEffective() {
        CourseUpdateSuggestion c = CourseUpdateSuggestion.createByTeacher("UPD-001",
            "新增 Java 课程", fixedClock());
        CourseUpdateSuggestion effective = c.approve();
        assertThat(effective.status()).isEqualTo(CourseUpdateSuggestion.Status.EFFECTIVE);
    }

    @Test
    @DisplayName("课程更新建议：待审批 → 已驳回")
    void courseUpdatePendingToRejected() {
        CourseUpdateSuggestion c = CourseUpdateSuggestion.createByTeacher("UPD-001",
            "新增 Java 课程", fixedClock());
        CourseUpdateSuggestion rejected = c.reject("内容不完整");
        assertThat(rejected.status()).isEqualTo(CourseUpdateSuggestion.Status.REJECTED);
        assertThat(rejected.rejectReason()).isEqualTo("内容不完整");
    }

    @Test
    @DisplayName("课程更新建议：已驳回 → 待审批（修改后重提）")
    void courseUpdateRejectedToPending() {
        CourseUpdateSuggestion c = CourseUpdateSuggestion.createByTeacher("UPD-001",
            "新增 Java 课程", fixedClock())
            .reject("缺少先修课程说明");
        CourseUpdateSuggestion resubmitted = c.resubmit("已补充先修课程");
        assertThat(resubmitted.status()).isEqualTo(CourseUpdateSuggestion.Status.PENDING_APPROVAL);
    }

    @Test
    @DisplayName("课程更新建议：已驳回 → 已放弃")
    void courseUpdateRejectedToAbandoned() {
        CourseUpdateSuggestion c = CourseUpdateSuggestion.createByTeacher("UPD-001",
            "新增 Java 课程", fixedClock())
            .reject("与现有课程重复");
        CourseUpdateSuggestion abandoned = c.abandon("教师放弃维护");
        assertThat(abandoned.status()).isEqualTo(CourseUpdateSuggestion.Status.ABANDONED);
    }

    @Test
    @DisplayName("FAIL-FAST：课程更新建议终态不可再迁移（已生效/已放弃）")
    void courseUpdateTerminalShouldBeFinal() {
        CourseUpdateSuggestion effective = CourseUpdateSuggestion.createByTeacher("UPD-001",
            "内容", fixedClock()).approve();
        assertThatThrownBy(() -> effective.reject("拒绝理由"))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> effective.resubmit("修改说明"))
            .isInstanceOf(IllegalStateException.class);

        CourseUpdateSuggestion abandoned = CourseUpdateSuggestion.createByTeacher("UPD-002",
            "内容", fixedClock())
            .reject("原因").abandon("放弃");
        assertThatThrownBy(abandoned::approve).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> abandoned.resubmit("修改说明"))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("FAIL-FAST：未驳回的建议不得 resubmit（AC-32 不变量）")
    void onlyRejectedCanBeResubmitted() {
        CourseUpdateSuggestion pending = CourseUpdateSuggestion.createByTeacher("UPD-003",
            "内容", fixedClock());
        assertThatThrownBy(() -> pending.resubmit("修改"))
            .isInstanceOf(IllegalStateException.class);

        CourseUpdateSuggestion effective = pending.approve();
        assertThatThrownBy(() -> effective.resubmit("修改"))
            .isInstanceOf(IllegalStateException.class);
    }
}
