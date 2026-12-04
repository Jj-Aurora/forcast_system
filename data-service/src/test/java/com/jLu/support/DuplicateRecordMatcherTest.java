package com.jLu.support;

// Implements: [REQ-06][AC-08][INV-01] tasks.md T020 — 重复判定表格驱动单元测试
// plan.md#5.3 基础清洗与判重表全部 12 行
import com.jLu.service.support.DuplicateRecordMatcher;
import com.jLu.service.support.DuplicateRecordMatcher.RecordKey;
import com.jLu.service.support.DuplicateRecordMatcher.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 重复记录匹配器测试。
 * 判重键：clean(公司) + clean(岗位) + 发布时间（null 表示缺失）
 * 规则：
 *   - 发布时间缺失视为同一取值（null 与 null 匹配）
 *   - 一有一缺失不判重
 *   - 同任务内按行序先出现者有效
 *   - 命中历史记录时新记录标重
 *   - 必填字段缺失不参与判重（Result.SKIP）
 */
class DuplicateRecordMatcherTest {

    // --- 辅助构建 ---

    private static RecordKey key(String company, String position, LocalDate publishDate) {
        return new RecordKey(company, position, publishDate);
    }

    private static LocalDate d(String s) {
        return s == null ? null : LocalDate.parse(s);
    }

    // --- plan.md §5.3 判重表 12 行用例 ---

    /** 行 1~3：基础清洗相同 → 判为重复 */
    static Stream<Arguments> basicCleanupMakesDuplicate() {
        return Stream.of(
            // 行 1：首尾与连续空白
            Arguments.of(key(" ACME  Corp", "Java  开发", d("2026-01-01")),
                         key("acme corp", "java 开发", d("2026-01-01")),
                         true),
            // 行 2：英文大小写
            Arguments.of(key("AcMe", "JAVA", d("2026-01-01")),
                         key("aCmE", "java", d("2026-01-01")),
                         true),
            // 行 3：全半角
            Arguments.of(key("ＡＣＭＥ", "Ｊａｖａ　开发", d("2026-01-01")),
                         key("acme", "java 开发", d("2026-01-01")),
                         true)
        );
    }

    /** 行 4~6：非清洗差异 → 不重复 */
    static Stream<Arguments> realDifferencesNotDuplicate() {
        return Stream.of(
            // 行 4：公司不同
            Arguments.of(key("ACME", "Java", d("2026-01-01")),
                         key("ACME-X", "Java", d("2026-01-01")),
                         false),
            // 行 5：岗位同义而非精确相同 → 不重复、不建别名
            Arguments.of(key("ACME", "Java开发", d("2026-01-01")),
                         key("ACME", "后端开发", d("2026-01-01")),
                         false),
            // 行 6：发布时间不同
            Arguments.of(key("ACME", "Java", d("2026-01-01")),
                         key("ACME", "Java", d("2026-06-01")),
                         false)
        );
    }

    /** 行 7~8：发布时间缺失规则 */
    static Stream<Arguments> publishDateMissingRule() {
        return Stream.of(
            // 行 7：均缺失 → 同一取值，判为重复
            Arguments.of(key("ACME", "Java", null),
                         key("ACME", "Java", null),
                         true),
            // 行 8：一有一缺失 → 不重复
            Arguments.of(key("ACME", "Java", null),
                         key("ACME", "Java", d("2026-01-01")),
                         false),
            Arguments.of(key("ACME", "Java", d("2026-01-01")),
                         key("ACME", "Java", null),
                         false)  // 反向同样
        );
    }

    // --- 参数化断言 ---

    @ParameterizedTest(name = "cleanup same: [{0}] vs [{1}] → dup={2}")
    @MethodSource("basicCleanupMakesDuplicate")
    @DisplayName("plan.md 判重表行 1~3：基础清洗相同 → 判为重复")
    void shouldDetectDuplicateAfterBasicCleanup(RecordKey a, RecordKey b, boolean expectDup) {
        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(Collections.emptySet());
        matcher.analyze(a); // 行序在前的先录入
        Result result = matcher.analyze(b);
        assertThat(result).isEqualTo(expectDup ? Result.DUPLICATE : Result.EFFECTIVE);
    }

    @ParameterizedTest(name = "real diff: [{0}] vs [{1}] → dup={2}")
    @MethodSource("realDifferencesNotDuplicate")
    @DisplayName("plan.md 判重表行 4~6：真实差异 → 不重复")
    void shouldNotTreatRealDifferencesAsDuplicate(RecordKey a, RecordKey b, boolean expectDup) {
        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(Collections.emptySet());
        matcher.analyze(a);
        Result result = matcher.analyze(b);
        assertThat(result).isEqualTo(expectDup ? Result.DUPLICATE : Result.EFFECTIVE);
    }

    @ParameterizedTest(name = "date missing: [{0}] vs [{1}] → dup={2}")
    @MethodSource("publishDateMissingRule")
    @DisplayName("plan.md 判重表行 7~8：发布时间缺失规则")
    void shouldHandlePublishDateMissing(RecordKey a, RecordKey b, boolean expectDup) {
        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(Collections.emptySet());
        matcher.analyze(a);
        Result result = matcher.analyze(b);
        assertThat(result).isEqualTo(expectDup ? Result.DUPLICATE : Result.EFFECTIVE);
    }

    // --- 剩余行：行 9~12 ---

    @Test
    @DisplayName("plan.md 判重表行 9：命中历史记录 → 新记录标重，历史保持有效")
    void shouldMarkNewRecordDuplicateWhenHistoryHoldsKey() {
        // 历史已入库 ACME/Java/2026-01
        Set<RecordKey> history = new HashSet<>();
        history.add(key("ACME", "Java", d("2026-01-01")));

        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(history);
        // 新上传同键记录
        Result result = matcher.analyze(key("ACME", "Java", d("2026-01-01")));
        assertThat(result).isEqualTo(Result.DUPLICATE);
    }

    @Test
    @DisplayName("plan.md 判重表行 10：同任务内按行序先出现者有效")
    void shouldKeepFirstOccurrenceEffectiveInSameTask() {
        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(Collections.emptySet());

        // 行序 1 先录入 → 有效
        Result first = matcher.analyze(key("ACME", "Java", d("2026-01-01")));
        assertThat(first).isEqualTo(Result.EFFECTIVE);

        // 行序 9 同键 → 标重
        Result later = matcher.analyze(key("ACME", "Java", d("2026-01-01")));
        assertThat(later).isEqualTo(Result.DUPLICATE);
    }

    @Test
    @DisplayName("plan.md 判重表行 11：必填字段缺失 → SKIP，不静默判重")
    void shouldSkipRecordWithMissingRequiredFields() {
        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(Collections.emptySet());

        // 公司名为空 → SKIP，不参与判重队列
        Result missingCompany = matcher.analyze(key("", "Java", d("2026-01-01")));
        assertThat(missingCompany).isEqualTo(Result.SKIP);

        // 岗位名为空 → SKIP
        Result missingPosition = matcher.analyze(key("ACME", "", d("2026-01-01")));
        assertThat(missingPosition).isEqualTo(Result.SKIP);

        // null 也视为缺失
        Result nullCompany = matcher.analyze(key(null, "Java", d("2026-01-01")));
        assertThat(nullCompany).isEqualTo(Result.SKIP);
    }

    @Test
    @DisplayName("plan.md 判重表行 12：多条记录混合判定 → 先出现者有效")
    void shouldHandleMixedBatch() {
        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(Collections.emptySet());

        Map<Integer, Result> actual = new LinkedHashMap<>();
        actual.put(1, matcher.analyze(key("ACME", "Java", d("2026-01-01"))));  // EFFECTIVE
        actual.put(2, matcher.analyze(key("ACME", "Java", d("2026-06-01"))));  // 时间不同 → EFFECTIVE
        actual.put(3, matcher.analyze(key("  acme  ", "  java  ", d("2026-01-01")))); // 清洗后同行1 → DUPLICATE
        actual.put(4, matcher.analyze(key("ACME-X", "Java", d("2026-01-01")))); // 公司不同 → EFFECTIVE

        assertThat(actual.get(1)).isEqualTo(Result.EFFECTIVE);
        assertThat(actual.get(2)).isEqualTo(Result.EFFECTIVE);
        assertThat(actual.get(3)).isEqualTo(Result.DUPLICATE);
        assertThat(actual.get(4)).isEqualTo(Result.EFFECTIVE);
    }

    @Test
    @DisplayName("行 12 补充：重复项保留、先出现者有效，重复项排除后续处理（INV-01）")
    void shouldPreserveDuplicatesButExcludeFromProcessing() {
        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(Collections.emptySet());

        // 记录 1：有效
        Result r1 = matcher.analyze(key("ACME", "Java", d("2026-01-01")));
        assertThat(r1).isEqualTo(Result.EFFECTIVE);

        // 记录 2：清洗后同 → 重复
        Result r2 = matcher.analyze(key("  ACME  ", "java", d("2026-01-01")));
        assertThat(r2).isEqualTo(Result.DUPLICATE);

        // 记录 3：再次同键 → 重复（不静默提升为有效）
        Result r3 = matcher.analyze(key("ACME", "java", d("2026-01-01")));
        assertThat(r3).isEqualTo(Result.DUPLICATE);
    }

    @Test
    @DisplayName("历史键 + 同任务内混合 → 历史命中优先于同任务内判定")
    void shouldConsiderHistoryBeforeSameTask() {
        // 历史有同键
        Set<RecordKey> history = new HashSet<>();
        history.add(key("ACME", "Java", d("2026-01-01")));

        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(history);

        // 同任务第一条 → 命中历史，标重（不是有效）
        Result first = matcher.analyze(key("ACME", "Java", d("2026-01-01")));
        assertThat(first).isEqualTo(Result.DUPLICATE);
    }
}
