package com.jLu.service;

// Implements: [REQ-24][REQ-27][INV-11][INV-01] tasks.md T126 — 专业调整建议分析快照服务
// spec.md#REQ-24（建议及其依据只使用 AI 判定为软数智云企业的岗位数据分析）、INV-11（依据可追溯：
//   来源导入批次溯源 + 分析周期回显）、AC-35/REQ-27（数据不足显式标记，不得伪造完整结论）。
// plan.md#3.4：/internal/analytics/adjustment-snapshot 返回建议所需的正式分析快照，不暴露数据库
//   （仅聚合口径，Controller/Service/Mapper 均不向调用方输出原始记录明细）。
// 统计口径（spec.md#REQ-17 派生）：期间=from 含、to 不含，归一化 [日 00:00, 日+1)；
//   百分数=HALF_UP 两位小数 + "%"；同比基期=去年同区间，零基期 comparisonAvailable=false 不给 rate。
// 参数/分页非法显式 400（IllegalArgumentException）；数据不足 → dataSufficient=false 显式标记。
import com.jLu.dto.AdjustmentSnapshot;
import com.jLu.dto.AdjustmentSnapshotRequest;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.AnalysisPeriod;
import com.jLu.dto.ComparisonValue;
import com.jLu.dto.Page;
import com.jLu.mapper.AdjustmentSnapshotMapper;
import com.jLu.service.support.ComparisonCalculator;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 专业调整建议分析快照用例服务（业务口径集中在此，Mapper 只聚合，plan.md#2.2）。 */
@Service
public class AdjustmentSnapshotService {

    private static final DateTimeFormatter SQL_DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter ISO_DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /** 分析范围标记（REQ-24/INV-11：仅软数智云企业数据，spec.md 术语表"软数智云"）。 */
    static final String SCOPE_SOFT_DATA_INTEL_CLOUD = "软数智云企业";

    static final int DEFAULT_PAGE = 1;
    static final int DEFAULT_PAGE_SIZE = 50;
    static final int MAX_PAGE_SIZE = 500;

    private final AdjustmentSnapshotMapper adjustmentSnapshotMapper;

    public AdjustmentSnapshotService(AdjustmentSnapshotMapper adjustmentSnapshotMapper) {
        this.adjustmentSnapshotMapper = adjustmentSnapshotMapper;
    }

    /**
     * 构建专业调整建议正式分析快照（plan.md#3.4）：仅软数智云企业正式数据聚合。
     *
     * @throws IllegalArgumentException 分析周期/分页参数非法（400）
     */
    public AdjustmentSnapshot buildAdjustmentSnapshot(AdjustmentSnapshotRequest request) {
        AnalysisPeriod period = request == null ? null : request.getAnalysisPeriod();
        if (period == null || !hasText(period.getFrom()) || !hasText(period.getTo())) {
            throw new IllegalArgumentException("analysisPeriod.from/to 必填（REQ-24 分析依据周期）");
        }
        // 期间归一化：from 含、to 不含 → [from 日 00:00, to 日+1 00:00)
        LocalDateTime from = parseDateLoose(period.getFrom()).toLocalDate().atStartOfDay();
        LocalDateTime to = parseDateLoose(period.getTo()).toLocalDate().plusDays(1).atStartOfDay();
        if (!from.isBefore(to)) {
            throw new IllegalArgumentException("分析依据期间非法：from 必须早于 to（from 含 to 不含）");
        }
        int page = request.getPage() == null ? DEFAULT_PAGE : request.getPage().intValue();
        int size = request.getPageSize() == null ? DEFAULT_PAGE_SIZE : request.getPageSize().intValue();
        if (page < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException(
                    "page/pageSize 必须为正整数且 pageSize 不超过 " + MAX_PAGE_SIZE + "：" + page + "/" + size);
        }

        AnalysisFilter current = filterOf(from, to);
        long jobDemandTotal = adjustmentSnapshotMapper.countSoftFormal(current);
        long jobGroupTotal = adjustmentSnapshotMapper.countJobGroups(current);
        long skillDemandTotal = adjustmentSnapshotMapper.countSkillDemands(current);

        AdjustmentSnapshot snapshot = new AdjustmentSnapshot();
        snapshot.setAnalysisPeriod(new AnalysisPeriod(
                ISO_DATE_TIME.format(from), ISO_DATE_TIME.format(to)));
        snapshot.setScope(SCOPE_SOFT_DATA_INTEL_CLOUD);
        snapshot.setJobDemandTotal(jobDemandTotal);
        snapshot.setJobGroups(buildJobGroups(current, from, to, page, size, jobGroupTotal));
        snapshot.setSkillDemands(buildSkillDemands(current, page, size, skillDemandTotal));
        snapshot.setSourceImportBatches(buildSourceImportBatches(current));
        // 数据充分性（AC-35/REQ-27）：岗位与技能依据齐备才可形成完整建议依据，否则显式不足
        snapshot.setDataSufficient(jobDemandTotal > 0 && jobGroupTotal > 0 && skillDemandTotal > 0);
        return snapshot;
    }

    // ================= 聚合视图组装 =================

    private Page<AdjustmentSnapshot.JobGroup> buildJobGroups(AnalysisFilter current, LocalDateTime from,
                                                             LocalDateTime to, int page, int size, long total) {
        // 同比基期=去年同区间（REQ-17 同比），零基期 comparisonAvailable=false 不给 rate
        Map<String, Long> baselineCounts = new HashMap<String, Long>();
        AnalysisFilter baseline = filterOf(from.minusYears(1), to.minusYears(1));
        for (Map<String, Object> row : adjustmentSnapshotMapper.jobGroupCounts(baseline)) {
            baselineCounts.put(String.valueOf(row.get("name")), ((Number) row.get("cnt")).longValue());
        }
        List<AdjustmentSnapshot.JobGroup> groups = new ArrayList<AdjustmentSnapshot.JobGroup>();
        for (Map<String, Object> row : adjustmentSnapshotMapper.jobGroupRows(current, size, (long) (page - 1) * size)) {
            String name = String.valueOf(row.get("name"));
            long count = ((Number) row.get("cnt")).longValue();
            Long baselineCount = baselineCounts.get(name);
            AdjustmentSnapshot.JobGroup group = new AdjustmentSnapshot.JobGroup();
            group.setJobName(name);
            group.setDemandCount(count);
            group.setYearOnYear(toComparison(count, baselineCount == null ? 0L : baselineCount.longValue()));
            groups.add(group);
        }
        return pageOf(page, size, total, groups);
    }

    private Page<AdjustmentSnapshot.SkillDemand> buildSkillDemands(AnalysisFilter current, int page, int size, long total) {
        List<AdjustmentSnapshot.SkillDemand> demands = new ArrayList<AdjustmentSnapshot.SkillDemand>();
        for (Map<String, Object> row : adjustmentSnapshotMapper.skillDemandRows(current, size, (long) (page - 1) * size)) {
            AdjustmentSnapshot.SkillDemand demand = new AdjustmentSnapshot.SkillDemand();
            demand.setStandardTagId(String.valueOf(((Number) row.get("tag_id")).longValue()));
            demand.setTagName(String.valueOf(row.get("tag_name")));
            demand.setDemandCount(((Number) row.get("cnt")).longValue());
            demands.add(demand);
        }
        return pageOf(page, size, total, demands);
    }

    private List<AdjustmentSnapshot.SourceImportBatch> buildSourceImportBatches(AnalysisFilter current) {
        List<AdjustmentSnapshot.SourceImportBatch> batches = new ArrayList<AdjustmentSnapshot.SourceImportBatch>();
        for (Map<String, Object> row : adjustmentSnapshotMapper.sourceImportBatches(current)) {
            AdjustmentSnapshot.SourceImportBatch batch = new AdjustmentSnapshot.SourceImportBatch();
            batch.setTaskId(String.valueOf(((Number) row.get("task_id")).longValue()));
            batch.setTaskCode(String.valueOf(row.get("task_code")));
            batches.add(batch);
        }
        return batches;
    }

    private static <T> Page<T> pageOf(int page, int size, long total, List<T> items) {
        Page<T> result = new Page<T>();
        result.setPage(page);
        result.setSize(size);
        result.setTotal(total);
        result.setItems(items);
        return result;
    }

    // ================= 期间与格式工具 =================

    private static AnalysisFilter filterOf(LocalDateTime from, LocalDateTime to) {
        AnalysisFilter filter = new AnalysisFilter();
        filter.setFrom(SQL_DATE_TIME.format(from));
        filter.setTo(SQL_DATE_TIME.format(to));
        return filter;
    }

    /** 同比（REQ-17）：(本期-基期)/基期；零基期 comparisonAvailable=false 不给 rate（AC-22）。 */
    private static ComparisonValue toComparison(long current, long baseline) {
        ComparisonValue value = new ComparisonValue();
        value.setCurrent(String.valueOf(current));
        value.setBaseline(String.valueOf(baseline));
        ComparisonCalculator.Value calc = ComparisonCalculator.absolute((double) baseline, (double) current);
        if (calc.comparisonAvailable()) {
            value.setRate(formatPercent(calc.rate()));
            value.setComparisonAvailable(true);
        } else {
            value.setComparisonAvailable(false);
        }
        return value;
    }

    private static String formatPercent(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isEmpty();
    }

    private static LocalDateTime parseDateLoose(String value) {
        try {
            return LocalDate.parse(value).atStartOfDay();
        } catch (DateTimeParseException e) {
            try {
                return LocalDateTime.parse(value, SQL_DATE_TIME);
            } catch (DateTimeParseException e2) {
                try {
                    return LocalDateTime.parse(value);
                } catch (DateTimeParseException e3) {
                    throw new IllegalArgumentException("时间格式非法（ISO 8601）：" + value);
                }
            }
        }
    }
}
