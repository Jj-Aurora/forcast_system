package com.jLu.support;

// Implements: [REQ-13][AC-18] tasks.md T043 — 课程覆盖计算器
// plan.md#5.4 技能覆盖计算
// coverage = |courseTags ∩ demandTags| / |demandTags| * 100%

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 课程覆盖计算器（纯业务组件）。
 * <p>
 * 计算需求标准技能标签集合被课程标准技能标签集合覆盖的比例。
 * <p>
 * 零分母规则：demandTags 为空时返回 {@link CoverageResult#available()}=false，
 * 禁止冒充 0%（FAIL-FAST，与 ComparisonCalculator 零基期规则一致）。
 */
public final class CourseCoverageCalculator {

    private CourseCoverageCalculator() {
    }

    /** 覆盖结果（不可变）。 */
    public static final class CoverageResult {
        private final Double coverage;           // null = 不可计算
        private final boolean available;
        private final Set<String> intersection;  // 交集
        private final Set<String> uncovered;     // 未覆盖 = demand - course

        public CoverageResult(Double coverage, boolean available,
                               Set<String> intersection, Set<String> uncovered) {
            this.coverage = coverage;
            this.available = available;
            this.intersection = Collections.unmodifiableSet(intersection);
            this.uncovered = Collections.unmodifiableSet(uncovered);
        }

        public Double coverage()            { return coverage; }
        public boolean available()          { return available; }
        public Set<String> intersection()   { return intersection; }
        public Set<String> uncovered()      { return uncovered; }
    }

    /**
     * 计算覆盖率。
     *
     * @param courseTags 课程已覆盖的标准技能标签集合，不得为 null
     * @param demandTags 需求岗位需要的标准技能标签集合，不得为 null
     */
    public static CoverageResult compute(Set<String> courseTags, Set<String> demandTags) {
        if (courseTags == null) {
            throw new IllegalArgumentException("courseTags must not be null");
        }
        if (demandTags == null) {
            throw new IllegalArgumentException("demandTags must not be null");
        }

        Set<String> intersection = new HashSet<>(courseTags);
        intersection.retainAll(demandTags);

        Set<String> uncovered = new HashSet<>(demandTags);
        uncovered.removeAll(courseTags);

        int denom = demandTags.size();
        if (denom == 0) {
            // 零分母：不可计算
            return new CoverageResult(null, false, intersection, uncovered);
        }

        double coverage = (double) intersection.size() / denom * 100.0;
        return new CoverageResult(coverage, true, intersection, uncovered);
    }
}
