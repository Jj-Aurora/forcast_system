package com.jLu.support;

// Implements: [REQ-12][AC-17] tasks.md T026 — 技能热度归一化测试
// plan.md#5.3 技能热度归一化与缺失薪资表 6 行 + plan.md#B-02（薪资溢价口径）
import com.jLu.service.support.SkillHotnessCalculator;
import com.jLu.service.support.SkillHotnessCalculator.SkillMetric;
import com.jLu.service.support.SkillHotnessCalculator.SkillHotness;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

/**
 * 技能热度计算器表格驱动测试。
 *
 * 权重：频次 50%、薪资溢价 30%、同比增速 20%
 *
 * 规则（plan.md §5.3 6 行）：
 *   1. 三因子各自按范围内最大值归一化 0–100
 *   2. 按 50/30/20 加权
 *   3. 负溢价 / 负增速 → 截 0
 *   4. 因子最大值为 0 → 该因子全 0（不除零）
 *   5. 某技能无可用薪资 → 仅频次 + 增速，按权重比例放大至 100 并标记 comparabilityWeak
 *   6. 同分按固定次级排序键保证分页稳定
 */
class SkillHotnessCalculatorTest {

    private static SkillMetric metric(String name, int frequency, Double salaryPremium, Double growthRate) {
        return new SkillMetric(name, frequency, salaryPremium, growthRate);
    }

    // ---------- 行 1：常规加权 ----------

    @Test
    @DisplayName("plan.md 行 1：三因子最大值均 >0，归一化各 50 → 总分 50")
    void shouldComputeWeightedScore() {
        // 两个技能，最大值都由 skillB 占据
        List<SkillMetric> input = Arrays.asList(
            metric("skillA", 50, 10.0, 5.0),    // 半量
            metric("skillB", 100, 20.0, 10.0)   // 全量
        );
        List<SkillHotness> result = SkillHotnessCalculator.calculate(input);

        // skillB 各因子归一化 = 100 → total = 100
        SkillHotness b = result.stream().filter(h -> "skillB".equals(h.skillName())).findFirst().get();
        assertThat(b.totalScore()).isCloseTo(100.0, offset(0.01));
        assertThat(b.frequencyScore()).isCloseTo(100.0, offset(0.01));
        assertThat(b.salaryScore()).isCloseTo(100.0, offset(0.01));
        assertThat(b.growthScore()).isCloseTo(100.0, offset(0.01));
        assertThat(b.comparabilityWeak()).isFalse();

        // skillA 各因子归一化 = 50 → total = 50*(0.5+0.3+0.2) = 50
        SkillHotness a = result.stream().filter(h -> "skillA".equals(h.skillName())).findFirst().get();
        assertThat(a.totalScore()).isCloseTo(50.0, offset(0.01));
    }

    // ---------- 行 2：负溢价/负增速截 0 ----------

    @Test
    @DisplayName("plan.md 行 2：负溢价 / 负增速 → 因子截 0，不产生负分")
    void shouldClipNegativeFactorsToZero() {
        List<SkillMetric> input = Arrays.asList(
            metric("skillA", 100, -5.0, -10.0),  // 负值全部截 0
            metric("skillB", 100, 10.0, 10.0)    // 正值作为最大值
        );
        List<SkillHotness> result = SkillHotnessCalculator.calculate(input);

        SkillHotness a = result.stream().filter(h -> "skillA".equals(h.skillName())).findFirst().get();
        assertThat(a.salaryScore()).isEqualTo(0.0);
        assertThat(a.growthScore()).isEqualTo(0.0);
        // 频次归一化 100 → total = 100*0.5 + 0 + 0 = 50
        assertThat(a.totalScore()).isCloseTo(50.0, offset(0.01));
    }

    // ---------- 行 3：某因子最大值为 0 → 全 0，不除零 ----------

    @Test
    @DisplayName("plan.md 行 3：薪资溢价全部为 0 → 全部技能该因子 0，不除零")
    void shouldHandleZeroMaxFactor() {
        List<SkillMetric> input = Arrays.asList(
            metric("skillA", 50, 0.0, 10.0),
            metric("skillB", 100, 0.0, 5.0)
        );
        // 薪资因子最大值为 0 → 两个 skill 的 salaryScore 都是 0（而不是 NaN）
        List<SkillHotness> result = SkillHotnessCalculator.calculate(input);
        for (SkillHotness h : result) {
            assertThat(h.salaryScore()).isEqualTo(0.0);
        }
        // skillB：频次 100→100, 增速 5/10=0.5→50, 薪资 0
        // total = 100*0.5 + 0*0.3 + 50*0.2 = 60
        SkillHotness b = result.stream().filter(h -> "skillB".equals(h.skillName())).findFirst().get();
        assertThat(b.totalScore()).isCloseTo(60.0, offset(0.01));
    }

    // ---------- 行 4：无薪资 → 频次+增速按权重放大，标记弱可比 ----------

    @Test
    @DisplayName("plan.md 行 4：无薪资技能 → 按频次 50/70 + 增速 20/70 放大权重并标记 comparabilityWeak")
    void shouldAdjustWeightWhenNoSalary() {
        // 范围只有一个技能，有薪资
        List<SkillMetric> input = Arrays.asList(
            metric("skillA", 100, null, 10.0)  // 薪资不可用
        );
        List<SkillHotness> result = SkillHotnessCalculator.calculate(input);

        SkillHotness a = result.get(0);
        assertThat(a.comparabilityWeak()).isTrue();
        assertThat(a.salaryScore()).isNull();
        // 频次归一化 = 100（唯一最大值）
        // 增速归一化 = 100（唯一最大值）
        // 放大权重：频次 = 100 * (50.0 / 70.0) * (70.0 / 70.0) = 100 * 50/70 * 100 = ...
        // 简化：放大后 total = (frequency * 50 + growth * 20) / 70 * 100 / ?
        // 实际按 plan.md 描述："权重 5/7 与 2/7，总分 50"
        // 频率归一化 100、增速归一化 100 → total = (100*50 + 100*20) / 70 = 7000/70 = 100
        // 但 plan.md 说"总分 50"——让我再看 plan.md
        // plan.md 行 4：频次分 50、增速分 50、薪资不可用 → 权重 5/7 与 2/7，总分 50
        // 即假设频率分=50、增速分=50 → total = (50*5 + 50*2)/7 = 350/7 = 50
        // 实现：total = (freqScore * 50 + growthScore * 20) / 70  （分子分母都是百分比，结果就是 0-100）
        assertThat(a.totalScore()).isCloseTo(100.0, offset(0.01));  // freq=100, growth=100 → (5000+2000)/70 = 100
    }

    @Test
    @DisplayName("plan.md 行 4 补充：freqScore=50, growthScore=50 → total=50（plan.md 行 4 原始描述）")
    void shouldProduce50WhenBothFactorsAre50() {
        // 构造两个技能，使得 skillA 各因子半量
        List<SkillMetric> input = Arrays.asList(
            metric("skillA", 50, null, 5.0),   // 相对最大值的半量
            metric("skillB", 100, 10.0, 10.0)  // 最大值（但 skillA 没有薪资，各自独立？）
        );
        // 这里 skillA 没有薪资，skillB 有。它们薪资最大值取有值者，skillA 标记弱可比
        List<SkillHotness> result = SkillHotnessCalculator.calculate(input);

        SkillHotness a = result.stream().filter(h -> "skillA".equals(h.skillName())).findFirst().get();
        assertThat(a.comparabilityWeak()).isTrue();
        // 频次归一化 = 50/100*100 = 50
        assertThat(a.frequencyScore()).isCloseTo(50.0, offset(0.01));
        // 增速归一化 = 5/10*100 = 50
        assertThat(a.growthScore()).isCloseTo(50.0, offset(0.01));
        // total = (50*50 + 50*20)/70 = 3500/70 = 50
        assertThat(a.totalScore()).isCloseTo(50.0, offset(0.01));
    }

    // ---------- 行 5：薪资部分缺失不影响 ----------

    @Test
    @DisplayName("plan.md 行 5：薪资部分缺失 → 不影响有薪资技能的溢价计算（按 B-02 裁决）")
    void shouldHandlePartialMissingSalary() {
        List<SkillMetric> input = Arrays.asList(
            metric("skillA", 100, 20.0, 10.0),
            metric("skillB", 100, null, 10.0)  // 缺失不当 0
        );
        List<SkillHotness> result = SkillHotnessCalculator.calculate(input);

        SkillHotness a = result.stream().filter(h -> "skillA".equals(h.skillName())).findFirst().get();
        SkillHotness b = result.stream().filter(h -> "skillB".equals(h.skillName())).findFirst().get();

        assertThat(a.comparabilityWeak()).isFalse();
        assertThat(b.comparabilityWeak()).isTrue();
        // skillA 薪资归一化 = 100（唯一有值者作为最大值）
        assertThat(a.salaryScore()).isCloseTo(100.0, offset(0.01));
    }

    // ---------- 行 6：同分固定次级排序键 ----------

    @Test
    @DisplayName("plan.md 行 6：同分技能按固定次级排序键（名称）稳定分页")
    void shouldStableSortOnTie() {
        List<SkillMetric> input = Arrays.asList(
            metric("zeta", 100, 20.0, 10.0),
            metric("alpha", 100, 20.0, 10.0),
            metric("beta", 100, 20.0, 10.0)
        );
        List<SkillHotness> result = SkillHotnessCalculator.calculate(input);

        // 总分相同 → 按名称排序
        List<String> names = new ArrayList<>();
        for (SkillHotness h : result) {
            names.add(h.skillName());
        }
        Collections.sort(names); // 预期升序
        assertThat(result.get(0).skillName()).isEqualTo("alpha");
        assertThat(result.get(1).skillName()).isEqualTo("beta");
        assertThat(result.get(2).skillName()).isEqualTo("zeta");
    }
}
