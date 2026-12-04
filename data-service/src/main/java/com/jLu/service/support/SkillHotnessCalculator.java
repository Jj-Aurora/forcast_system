package com.jLu.service.support;

// Implements: [REQ-12][AC-17] tasks.md T027 — 技能热度计算器
// plan.md#5.3 技能热度归一化表、plan.md#B-02（薪资溢价已裁决）

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 技能热度归一化与加权计算器。
 * <p>
 * 权重（plan.md §5.3）：频次 50%、薪资溢价 30%、同比增速 20%。
 * <p>
 * 规则：
 * <ol>
 *   <li>每个因子按范围内最大值归一化 0–100</li>
 *   <li>负值截 0（不产生负分）</li>
 *   <li>因子最大值为 0 → 该因子全 0（不除零）</li>
 *   <li>技能无可用薪资 → 仅频次+增速，按权重比例 50:20 放大至 100 分制并标记 comparabilityWeak</li>
 *   <li>同分按固定次级排序键（skillName 升序）保证分页稳定</li>
 * </ol>
 */
public final class SkillHotnessCalculator {

    private SkillHotnessCalculator() {
    }

    /** 技能原始统计输入。不可变。 */
    public static final class SkillMetric {
        private final String skillName;
        private final int frequency;
        private final Double salaryPremium;  // null 表示无可用薪资
        private final Double growthRate;     // null 表示无历史增速

        public SkillMetric(String skillName, int frequency, Double salaryPremium, Double growthRate) {
            this.skillName = skillName;
            this.frequency = frequency;
            this.salaryPremium = salaryPremium;
            this.growthRate = growthRate;
        }

        public String skillName()       { return skillName; }
        public int frequency()          { return frequency; }
        public Double salaryPremium()   { return salaryPremium; }
        public Double growthRate()      { return growthRate; }
    }

    /** 技能热度输出。不可变。 */
    public static final class SkillHotness {
        private final String skillName;
        private final double frequencyScore;
        private final Double salaryScore;     // null 表示不可用
        private final double growthScore;
        private final double totalScore;
        private final boolean comparabilityWeak;

        SkillHotness(String skillName, double frequencyScore, Double salaryScore,
                     double growthScore, double totalScore, boolean comparabilityWeak) {
            this.skillName = skillName;
            this.frequencyScore = frequencyScore;
            this.salaryScore = salaryScore;
            this.growthScore = growthScore;
            this.totalScore = totalScore;
            this.comparabilityWeak = comparabilityWeak;
        }

        public String skillName()             { return skillName; }
        public double frequencyScore()        { return frequencyScore; }
        public Double salaryScore()           { return salaryScore; }
        public double growthScore()           { return growthScore; }
        public double totalScore()            { return totalScore; }
        public boolean comparabilityWeak()    { return comparabilityWeak; }
    }

    /**
     * 批量计算技能热度。
     *
     * @param metrics 技能原始统计列表，可为空但不能为 null
     * @return 按 totalScore 降序、同分按 skillName 升序排列的热度列表
     */
    public static List<SkillHotness> calculate(List<SkillMetric> metrics) {
        if (metrics == null) {
            throw new IllegalArgumentException("metrics must not be null");
        }
        if (metrics.isEmpty()) {
            return new ArrayList<>();
        }

        // ---- 1. 计算范围内各因子的最大值（仅考虑有值者）----
        int maxFrequency = 0;
        Double maxSalaryPremium = null;
        Double maxGrowthRate = null;

        for (SkillMetric m : metrics) {
            if (m.frequency() > maxFrequency) {
                maxFrequency = m.frequency();
            }
            if (m.salaryPremium() != null) {
                // 负值参与最大值计算，但后续归一化时截 0 处理
                if (maxSalaryPremium == null || m.salaryPremium() > maxSalaryPremium) {
                    maxSalaryPremium = m.salaryPremium();
                }
            }
            if (m.growthRate() != null) {
                if (maxGrowthRate == null || m.growthRate() > maxGrowthRate) {
                    maxGrowthRate = m.growthRate();
                }
            }
        }

        // ---- 2. 计算各技能的热度 ----
        List<SkillHotness> result = new ArrayList<>(metrics.size());

        for (SkillMetric m : metrics) {
            // 频次归一化
            double freqScore = maxFrequency == 0 ? 0.0 : (double) m.frequency() / maxFrequency * 100.0;

            // 薪资溢价：null → 不可用；有值 → 先截 0 再归一化；maxSalary 为 0 → 归一化全 0
            Double salaryScore;
            boolean comparabilityWeak;
            if (m.salaryPremium() == null) {
                salaryScore = null;
                comparabilityWeak = true;
            } else {
                double clipped = Math.max(0.0, m.salaryPremium());
                if (maxSalaryPremium == null || maxSalaryPremium == 0.0) {
                    salaryScore = 0.0;
                } else {
                    // 最大值也需截 0 参与计算，但 clip 后最大仍为正
                    salaryScore = clipped / maxSalaryPremium * 100.0;
                }
                comparabilityWeak = false;
            }

            // 增速：null → 按 0 处理（参与加权）；有值 → 截 0 后归一化
            double growthScore;
            if (m.growthRate() == null) {
                growthScore = 0.0;
            } else {
                double clipped = Math.max(0.0, m.growthRate());
                if (maxGrowthRate == null || maxGrowthRate == 0.0) {
                    growthScore = 0.0;
                } else {
                    growthScore = clipped / maxGrowthRate * 100.0;
                }
            }

            // ---- 3. 加权 ----
            double totalScore;
            if (salaryScore == null) {
                // 无薪资：用频次 50 + 增速 20，分母 70，再 * 100/70 放大到 100 分制
                // 简化：total = (freqScore * 50 + growthScore * 20) / 70
                totalScore = (freqScore * 50.0 + growthScore * 20.0) / 70.0;
            } else {
                // 完整加权：50/30/20
                totalScore = freqScore * 0.5 + salaryScore * 0.3 + growthScore * 0.2;
            }

            result.add(new SkillHotness(
                m.skillName(), freqScore, salaryScore, growthScore, totalScore, comparabilityWeak));
        }

        // ---- 4. 排序：总分降序，同分按 skillName 升序 ----
        result.sort(Comparator
            .comparingDouble(SkillHotness::totalScore).reversed()
            .thenComparing(SkillHotness::skillName));

        return result;
    }
}
