package com.jLu.support;

// Implements: [REQ-13][AC-18] tasks.md T042 — 课程覆盖计算器测试
// plan.md#5.4 技能覆盖计算：需求标签集合 vs 课程标签集合
// 覆盖率 = |courseTags ∩ demandTags| / |demandTags|
import com.jLu.support.CourseCoverageCalculator.CoverageResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

/**
 * 课程覆盖计算器测试。
 *
 * 公式：coverage = |courseTags ∩ demandTags| / |demandTags| * 100%
 *
 * 边界：
 *   - demandTags 为空 → available=false、coverage=null
 *   - courseTags 为空 → coverage=0%
 *   - 完全覆盖 → coverage=100%
 */
class CourseCoverageCalculatorTest {

    private static Set<String> tags(String... codes) {
        return new HashSet<>(Arrays.asList(codes));
    }

    // ---------- 常规场景 ----------

    @Test
    @DisplayName("需求 10 个标签，课程覆盖 7 个 → 70%")
    void shouldComputeCoverage() {
        Set<String> demand = tags("JAVA", "SPRING", "JVM", "MYSQL", "REDIS",
            "K8S", "MQ", "JENKINS", "GIT", "VUE");
        Set<String> course = tags("JAVA", "SPRING", "JVM", "MYSQL", "REDIS", "K8S", "MQ");

        CoverageResult r = CourseCoverageCalculator.compute(course, demand);

        assertThat(r.available()).isTrue();
        assertThat(r.coverage()).isCloseTo(70.0, offset(0.01));
        assertThat(r.intersection()).containsExactlyInAnyOrder(
            "JAVA", "SPRING", "JVM", "MYSQL", "REDIS", "K8S", "MQ");
        assertThat(r.uncovered()).containsExactlyInAnyOrder("JENKINS", "GIT", "VUE");
    }

    @Test
    @DisplayName("完全覆盖 → 100%")
    void shouldComputeFullCoverage() {
        Set<String> demand = tags("JAVA", "MYSQL");
        Set<String> course = tags("JAVA", "MYSQL", "SPRING");

        CoverageResult r = CourseCoverageCalculator.compute(course, demand);
        assertThat(r.coverage()).isCloseTo(100.0, offset(0.01));
        assertThat(r.uncovered()).isEmpty();
    }

    @Test
    @DisplayName("无交集 → 0%")
    void shouldComputeZeroCoverage() {
        Set<String> demand = tags("PYTHON", "Django");
        Set<String> course = tags("JAVA", "MYSQL");

        CoverageResult r = CourseCoverageCalculator.compute(course, demand);
        assertThat(r.coverage()).isCloseTo(0.0, offset(0.01));
        assertThat(r.intersection()).isEmpty();
    }

    // ---------- 边界 ----------

    @Test
    @DisplayName("课程标签为空 → 0%，但 available=true（分母不为零）")
    void emptyCourseShouldProduceZeroCoverage() {
        Set<String> demand = tags("JAVA", "MYSQL");
        CoverageResult r = CourseCoverageCalculator.compute(Collections.emptySet(), demand);

        assertThat(r.available()).isTrue();
        assertThat(r.coverage()).isCloseTo(0.0, offset(0.01));
        assertThat(r.uncovered()).containsExactlyInAnyOrder("JAVA", "MYSQL");
    }

    @Test
    @DisplayName("需求标签为空 → available=false，不得冒充 0%（FAIL-FAST）")
    void emptyDemandShouldBeUnavailable() {
        CoverageResult r = CourseCoverageCalculator.compute(
            tags("JAVA", "MYSQL"), Collections.emptySet());

        assertThat(r.available()).isFalse();
        assertThat(r.coverage()).isNull();
    }

    @Test
    @DisplayName("FAIL-FAST：输入 null → 显式异常")
    void shouldRejectNull() {
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> CourseCoverageCalculator.compute(null, tags("JAVA")));
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> CourseCoverageCalculator.compute(tags("JAVA"), null));
    }
}
