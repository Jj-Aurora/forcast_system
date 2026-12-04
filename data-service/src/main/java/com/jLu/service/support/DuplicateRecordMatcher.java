package com.jLu.service.support;

// Implements: [REQ-06][AC-08][INV-01] tasks.md T021 — 重复记录匹配器
// spec.md#术语表-重复记录、plan.md#5.3 基础清洗与判重表 12 行
// 判重键：clean(公司) + clean(岗位) + 发布时间；规则见 spec.md#INV-01

import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 重复记录匹配器。
 * <p>
 * 使用方式：每个导入任务创建一个实例（传入历史键集合），逐条调用 analyze(key) 即可。
 * <p>
 * 判重规则（spec.md#INV-01）：
 * <ol>
 *   <li>判重键 = {@link BasicNameCleaner#clean(String) clean(公司)} + {@link BasicNameCleaner#clean(String) clean(岗位)} + 发布时间</li>
 *   <li>发布时间缺失（null）视为同一取值，一有一缺失不判重</li>
 *   <li>同任务内按行序先出现者有效，后出现命中者标重</li>
 *   <li>命中历史记录（构造函数传入的 history 集合）时新记录标重</li>
 *   <li>必填字段（公司/岗位）为空白或 null → 返回 {@link Result#SKIP}，不参与判重队列</li>
 * </ol>
 */
public final class DuplicateRecordMatcher {

    /** 判定结果枚举。 */
    public enum Result {
        /** 有效记录：未命中历史，也未命中同任务已录入的记录。 */
        EFFECTIVE,
        /** 重复记录：命中历史或同任务已录入的记录。 */
        DUPLICATE,
        /** 跳过：必填字段缺失，不参与判重也不进入 seenKeys。 */
        SKIP
    }

    /** 判重键：仅包含三条用于精确匹配的字段；equals/hashCode 已按清洗后值实现。 */
    public static final class RecordKey {
        private final String company;
        private final String position;
        private final LocalDate publishDate;

        public RecordKey(String company, String position, LocalDate publishDate) {
            this.company = company;
            this.position = position;
            this.publishDate = publishDate;
        }

        public String company() { return company; }
        public String position() { return position; }
        public LocalDate publishDate() { return publishDate; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof RecordKey)) return false;
            RecordKey that = (RecordKey) o;
            java.util.Objects.equals(BasicNameCleaner.clean(this.company), BasicNameCleaner.clean(that.company));
            return java.util.Objects.equals(BasicNameCleaner.clean(this.company), BasicNameCleaner.clean(that.company))
                && java.util.Objects.equals(BasicNameCleaner.clean(this.position), BasicNameCleaner.clean(that.position))
                && java.util.Objects.equals(this.publishDate, that.publishDate);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(
                BasicNameCleaner.clean(company),
                BasicNameCleaner.clean(position),
                publishDate
            );
        }
    }

    /** 历史已入库的键集合（只读）。 */
    private final Set<RecordKey> history;
    /** 同任务内已录入的键集合。 */
    private final Set<RecordKey> seenKeys = new HashSet<>();

    public DuplicateRecordMatcher(Set<RecordKey> history) {
        // 防御性拷贝，防止外部修改
        this.history = history == null ? Collections.emptySet() : new HashSet<>(history);
    }

    /**
     * 分析一条记录是否重复。
     *
     * @param key 待判定的记录键；若为 null 或必填字段缺失则返回 {@link Result#SKIP}
     * @return {@link Result}
     */
    public Result analyze(RecordKey key) {
        if (key == null) {
            return Result.SKIP;
        }
        // 必填校验：公司/岗位经 trim 后为空 → SKIP
        String company = key.company();
        String position = key.position();
        if (company == null || company.trim().isEmpty()
            || position == null || position.trim().isEmpty()) {
            return Result.SKIP;
        }

        // 历史命中 → 重复
        if (history.contains(key)) {
            return Result.DUPLICATE;
        }
        // 同任务内命中 → 重复
        if (seenKeys.contains(key)) {
            return Result.DUPLICATE;
        }
        // 未命中 → 有效，同时录入 seenKeys
        seenKeys.add(key);
        return Result.EFFECTIVE;
    }
}
