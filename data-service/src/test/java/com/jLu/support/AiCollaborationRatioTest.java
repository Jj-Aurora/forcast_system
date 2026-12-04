package com.jLu.support;

// Implements: [REQ-14][AC-19][INV-14] tasks.md T028 — AI 协同比率分母隔离测试
// plan.md#5.3 对比表后 4 行、plan.md#1.3 风险①②（两口径字段/SQL 不复用）
import com.jLu.service.support.AiCollaborationRatioCalculator;
import com.jLu.service.support.AiCollaborationRatioCalculator.Record;
import com.jLu.service.support.AiCollaborationRatioCalculator.RatioValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

/**
 * AI 协同岗位占比计算器测试。
 * <p>
 * 两种口径（plan.md §5.3 后 4 行）：
 * <ol>
 *   <li><b>指标卡口径</b>：numerator=AI协同数，denominator=全部有效岗位数（REQ-14）</li>
 *   <li><b>环形图口径</b>：numerator=软件AI协同数，denominator=软件相关岗位数（AC-19）</li>
 * </ol>
 * <p>
 * 关键不变量：
 *   - 空分母 → available=false、value=null，不得冒充 0%
 *   - 两口径独立计算，不复用字段/SQL（plan.md §1.3 风险①）
 */
class AiCollaborationRatioTest {

    private static Record rec(boolean aiCollab, boolean software) {
        return new Record(aiCollab, software);
    }

    // ---------- 指标卡口径 ----------

    @Test
    @DisplayName("plan.md 行 1：AI 协同 20 / 全部岗位 100 → 20%")
    void shouldComputeOverallRatioForDashboard() {
        List<Record> records = new ArrayList<>();
        // 20 个 AI 协同，其中 15 个是软件岗位、5 个是其他岗位
        for (int i = 0; i < 15; i++) records.add(rec(true, true));
        for (int i = 0; i < 5; i++) records.add(rec(true, false));
        // 80 个非协同
        for (int i = 0; i < 80; i++) records.add(rec(false, true)); // 含非协同软件岗位

        RatioValue v = AiCollaborationRatioCalculator.overallRatio(records);
        assertThat(v.available()).isTrue();
        assertThat(v.denominator()).isEqualTo(100);
        assertThat(v.numerator()).isEqualTo(20);
        assertThat(v.value()).isCloseTo(20.0, offset(0.01));
    }

    // ---------- 环形图口径 ----------

    @Test
    @DisplayName("plan.md 行 2：软件 AI 协同 20 / 软件岗位 50 → 40%，其他岗位排除")
    void shouldComputeSoftwareRatioExcludingOthers() {
        List<Record> records = new ArrayList<>();
        // 20 个软件 AI 协同
        for (int i = 0; i < 20; i++) records.add(rec(true, true));
        // 30 个软件非协同
        for (int i = 0; i < 30; i++) records.add(rec(false, true));
        // 50 个其他岗位（含 AI 协同）→ 全部排除
        for (int i = 0; i < 10; i++) records.add(rec(true, false));
        for (int i = 0; i < 40; i++) records.add(rec(false, false));

        RatioValue v = AiCollaborationRatioCalculator.softwareRatio(records);
        assertThat(v.available()).isTrue();
        assertThat(v.denominator()).isEqualTo(50);  // 仅软件岗位
        assertThat(v.numerator()).isEqualTo(20);    // 软件 AI 协同
        assertThat(v.value()).isCloseTo(40.0, offset(0.01));
    }

    // ---------- 空分母 ----------

    @Test
    @DisplayName("plan.md 行 3：空软件岗位 → 不可计算，不得冒充 0%")
    void shouldReturnUnavailableForEmptySoftwareDenominator() {
        List<Record> records = Arrays.asList(
            rec(true, false),  // 其他岗位
            rec(false, false)  // 其他岗位
        );

        RatioValue v = AiCollaborationRatioCalculator.softwareRatio(records);
        assertThat(v.available()).isFalse();
        assertThat(v.value()).isNull();
        assertThat(v.denominator()).isEqualTo(0);
    }

    @Test
    @DisplayName("空全部岗位 → 指标卡口径不可计算")
    void shouldReturnUnavailableForEmptyOverall() {
        List<Record> records = new ArrayList<>();
        RatioValue v = AiCollaborationRatioCalculator.overallRatio(records);
        assertThat(v.available()).isFalse();
        assertThat(v.value()).isNull();
    }

    // ---------- 两口径独立 ----------

    @Test
    @DisplayName("INV-14 不变量：两口径独立计算，其他岗位不影响环形图分母")
    void shouldKeepTwoRatiosIndependent() {
        // 构造：3 个岗位
        //   软件 AI 协同 1
        //   软件非协同 1
        //   其他 AI 协同 1  ← 影响指标卡但不影响环形图
        List<Record> records = Arrays.asList(
            rec(true, true),
            rec(false, true),
            rec(true, false)
        );

        RatioValue overall = AiCollaborationRatioCalculator.overallRatio(records);
        RatioValue software = AiCollaborationRatioCalculator.softwareRatio(records);

        // 指标卡：2 AI协同 / 3 全部 = 66.67%
        assertThat(overall.denominator()).isEqualTo(3);
        assertThat(overall.numerator()).isEqualTo(2);
        assertThat(overall.value()).isCloseTo(66.667, offset(0.01));

        // 环形图：1 软件AI协同 / 2 软件岗位 = 50%
        assertThat(software.denominator()).isEqualTo(2);
        assertThat(software.numerator()).isEqualTo(1);
        assertThat(software.value()).isCloseTo(50.0, offset(0.01));
    }

    // ---------- 全部为 AI 协同 ----------

    @Test
    @DisplayName("全部为 AI 协同 → 100%")
    void shouldCompute100PercentWhenAllCollaborative() {
        List<Record> records = Arrays.asList(
            rec(true, true),
            rec(true, true),
            rec(true, false)
        );

        RatioValue overall = AiCollaborationRatioCalculator.overallRatio(records);
        assertThat(overall.value()).isEqualTo(100.0);

        RatioValue software = AiCollaborationRatioCalculator.softwareRatio(records);
        assertThat(software.value()).isEqualTo(100.0);
    }

    // ---------- FAIL-FAST ----------

    @Test
    @DisplayName("FAIL-FAST：输入 null → 显式异常")
    void shouldRejectNullInput() {
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> AiCollaborationRatioCalculator.overallRatio(null));
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> AiCollaborationRatioCalculator.softwareRatio(null));
    }
}
