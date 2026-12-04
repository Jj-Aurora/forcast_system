package com.jLu.service;

// Implements: [REQ-09][AC-11][INV-01] tasks.md T118 — 报告编制用例服务
// spec.md#REQ-09/AC-11：数据分析员编制报告；报告内容取自以往全部导入数据汇总、可按查询条件收窄，
// 与所选范围一致；仅使用有效正式数据；无结果明确显示无匹配数据，不得伪造结果。
// plan.md#B-05（已裁决）：固定四章节（封面/元信息/建设成效指标卡/年度关键结论列表），
// "实践项目成果"指标已裁决移除。
// 统计口径（与测试一致）：
//   - 正式数据过滤=FormalRecordQueryMapper.formalScope 片段（INV-01：is_formal=1 且非重复非废弃），
//     本服务仅组合既有聚合 Mapper（countFormal/ringCounts/countDistinctCompanies/countDistinctCities），
//     不新增 SQL、不重新计算另一套业务口径（plan.md#2.5）；
//   - 期间=from 含、to 不含（归一化 [from 日 00:00, to 日+1)，与 DashboardService/AnalysisQueryService
//     同口径）；同比基期=去年同区间（口径 1）；未给时间范围时对比不可用；
//   - 软件相关=software_category∈{SOFTWARE_DEV,DATA_AI,TEST_OPS}（ringCounts 同口径）；
//   - 百分数 "12.34%"（HALF_UP 2位+%）、PP "+5.00个百分点"；零基期 comparisonAvailable=false
//     不给 rate（REQ-17/AC-22/INV-13，ComparisonCalculator 出数）。
// 用户裁决（2026-12-03）：建议采纳执行率/课程更新完成率属课程域指标、暂无内部端点，
// 留空显式标注"暂无数据（课程域指标未接入）"，严禁新增端点、严禁伪造数值。
import com.jLu.dto.AnalysisFilter;
import com.jLu.mapper.DashboardMetricsMapper;
import com.jLu.mapper.FormalRecordQueryMapper;
import com.jLu.service.support.ComparisonCalculator;
import com.jLu.service.support.ReportExporter;
import com.jLu.service.support.ReportTemplateRenderer;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 报告编制用例服务（固定模板出数：Mapper 只聚合，口径与出数在本服务，plan.md#2.2）。 */
@Service
public class ReportService {

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter PUBLISH_NO =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    // 固定分析报告模板常量（B-05；标题/编制单位/密级为模板固定内容，取值自裁）
    private static final String REPORT_TITLE = "人才智库系统产业数据分析年度报告";
    private static final String ORGANIZATION = "人才智库系统数据服务";
    private static final String CLASSIFICATION = "内部资料";
    private static final String VERSION = "V1.0";
    private static final String REVIEW_STATUS = "待评审";

    private final FormalRecordQueryMapper formalRecordQueryMapper;
    private final DashboardMetricsMapper dashboardMetricsMapper;
    private final Clock clock;
    private final ReportExporter exporter = new ReportExporter(new ReportTemplateRenderer());

    public ReportService(FormalRecordQueryMapper formalRecordQueryMapper,
                         DashboardMetricsMapper dashboardMetricsMapper,
                         Clock clock) {
        this.formalRecordQueryMapper = formalRecordQueryMapper;
        this.dashboardMetricsMapper = dashboardMetricsMapper;
        this.clock = clock;
    }

    /** 编制并导出固定模板报告（AC-11：内容取自以往全部导入数据汇总，可按查询条件收窄）。 */
    public ReportExporter.Document generate(AnalysisFilter filter, String format) {
        AnalysisFilter current = normalize(filter);
        boolean periodAvailable = current.getFrom() != null && current.getTo() != null;
        long total = formalRecordQueryMapper.countFormal(current);
        Map<String, Object> ring = dashboardMetricsMapper.ringCounts(current);
        long software = ((Number) ring.get("software_total")).longValue();
        long companies = dashboardMetricsMapper.countDistinctCompanies(current);
        long cities = dashboardMetricsMapper.countDistinctCities(current);

        long lastTotal = 0L;
        long lastSoftware = 0L;
        long lastCompanies = 0L;
        if (total > 0 && periodAvailable) {
            AnalysisFilter lastYear = shiftYear(current, -1);
            lastTotal = formalRecordQueryMapper.countFormal(lastYear);
            lastSoftware = ((Number) dashboardMetricsMapper.ringCounts(lastYear).get("software_total")).longValue();
            lastCompanies = dashboardMetricsMapper.countDistinctCompanies(lastYear);
        }
        return exporter.export(buildReport(filter, total, software, companies, cities,
                lastTotal, lastSoftware, lastCompanies, periodAvailable), format);
    }

    private ReportTemplateRenderer.Report buildReport(AnalysisFilter filter, long total, long software,
                                                      long companies, long cities, long lastTotal,
                                                      long lastSoftware, long lastCompanies,
                                                      boolean periodAvailable) {
        LocalDateTime now = LocalDateTime.now(clock);
        ReportTemplateRenderer.Report report = new ReportTemplateRenderer.Report();
        // 封面
        report.setTitle(REPORT_TITLE);
        report.setYear(String.valueOf(LocalDate.now(clock).getYear()));
        report.setOrganization(ORGANIZATION);
        report.setClassification(CLASSIFICATION);
        // 元信息
        report.setVersion(VERSION);
        report.setPublishNo("REP-" + PUBLISH_NO.format(now));
        report.setSummary(total > 0
                ? "本报告取自以往全部导入数据汇总，共 " + total + " 条有效正式岗位需求记录（可按查询条件收窄）。"
                : ReportTemplateRenderer.NO_MATCHED_DATA + "。");
        report.setCoverage(describeCoverage(filter));
        report.setGeneratedAt(DATE_TIME.format(now));
        report.setReviewStatus(REVIEW_STATUS);
        // 建设成效指标卡（年度汇总报告出数；课程域指标留空显式标注，用户裁决 2026-12-03）
        report.setAnnualSummaryReport(new ReportTemplateRenderer.IndicatorCard("年度汇总报告",
                total > 0 ? "岗位需求 " + total + " 条、企业 " + companies + " 家、城市 " + cities + " 个"
                        : ReportTemplateRenderer.NO_MATCHED_DATA,
                "数据来源：以往全部导入数据汇总，可按查询条件收窄（AC-11）"));
        report.setSuggestionAdoptionRate(new ReportTemplateRenderer.IndicatorCard("建议采纳执行率",
                ReportTemplateRenderer.COURSE_DOMAIN_UNAVAILABLE,
                "课程域指标暂无内部端点，按用户裁决（2026-12-03）留空标注，不伪造数值"));
        report.setCourseUpdateCompletionRate(new ReportTemplateRenderer.IndicatorCard("课程更新完成率",
                ReportTemplateRenderer.COURSE_DOMAIN_UNAVAILABLE,
                "课程域指标暂无内部端点，按用户裁决（2026-12-03）留空标注，不伪造数值"));
        // 年度关键结论列表（无匹配数据时留空，由模板显式标注，不伪造结论）
        if (total > 0) {
            List<ReportTemplateRenderer.KeyConclusion> conclusions = new ArrayList<ReportTemplateRenderer.KeyConclusion>();
            ComparisonCalculator.Value demand = ComparisonCalculator.absolute((double) lastTotal, (double) total);
            conclusions.add(new ReportTemplateRenderer.KeyConclusion("1", "岗位需求总量",
                    total + " 条",
                    new ReportTemplateRenderer.Trend(ReportTemplateRenderer.Trend.Kind.RATE,
                            demand.rate(), demand.comparisonAvailable()),
                    "有效正式岗位需求记录数（INV-01 排除重复、废弃与未发布记录）"));
            conclusions.add(new ReportTemplateRenderer.KeyConclusion("2", "软件相关岗位占比",
                    ReportTemplateRenderer.formatPercent(software * 100.0 / total),
                    softwareTrend(total, software, lastTotal, lastSoftware, periodAvailable),
                    "软件研发、数据与 AI、测试运维三类并集 ÷ 全部岗位需求（REQ-11 软件相关岗位口径）"));
            ComparisonCalculator.Value company = ComparisonCalculator.absolute(
                    (double) lastCompanies, (double) companies);
            conclusions.add(new ReportTemplateRenderer.KeyConclusion("3", "企业覆盖",
                    "企业 " + companies + " 家、城市 " + cities + " 个",
                    new ReportTemplateRenderer.Trend(ReportTemplateRenderer.Trend.Kind.RATE,
                            company.rate(), company.comparisonAvailable()),
                    "清洗后企业名称精确去重，不合并同义/别名（REQ-15 口径）"));
            report.setConclusions(conclusions);
        }
        return report;
    }

    /** 软件相关岗位占比同比（PP）：去年零基期不可比 → comparisonAvailable=false 不给 rate（AC-22）。 */
    private ReportTemplateRenderer.Trend softwareTrend(long total, long software,
                                                       long lastTotal, long lastSoftware,
                                                       boolean periodAvailable) {
        if (!periodAvailable || lastTotal <= 0) {
            return new ReportTemplateRenderer.Trend(ReportTemplateRenderer.Trend.Kind.PP, null, false);
        }
        ComparisonCalculator.Value pp = ComparisonCalculator.percentagePoint(
                lastSoftware * 100.0 / lastTotal, software * 100.0 / total);
        return new ReportTemplateRenderer.Trend(ReportTemplateRenderer.Trend.Kind.PP, pp.rate(), true);
    }

    /** 覆盖范围描述（元信息）：仅列所选条件，未列维度不限定；无条件=全部导入数据。 */
    private static String describeCoverage(AnalysisFilter filter) {
        List<String> parts = new ArrayList<String>();
        if (filter == null) {
            return "全部导入数据（未设置查询条件）";
        }
        if (hasText(filter.getFrom()) || hasText(filter.getTo())) {
            parts.add("时间：" + (hasText(filter.getFrom()) ? filter.getFrom() : "全部")
                    + " 至 " + (hasText(filter.getTo()) ? filter.getTo() : "全部"));
        }
        if (notEmpty(filter.getEnterpriseNames())) {
            parts.add("企业：" + join(filter.getEnterpriseNames()));
        }
        if (notEmpty(filter.getCities())) {
            parts.add("城市：" + join(filter.getCities()));
        }
        if (notEmpty(filter.getJobNames())) {
            parts.add("岗位：" + join(filter.getJobNames()));
        }
        if (notEmpty(filter.getStandardTagIds())) {
            parts.add("技能标签：" + join(filter.getStandardTagIds()));
        }
        return parts.isEmpty() ? "全部导入数据（未设置查询条件）" : join(parts);
    }

    private static String join(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append('、');
            }
            sb.append(values.get(i));
        }
        return sb.toString();
    }

    private static boolean notEmpty(List<String> values) {
        return values != null && !values.isEmpty();
    }

    // ================= 期间与校验工具（口径同 DashboardService.normalize） =================

    /** 归一化筛选：标准标签 ID 数字校验（400）、时间归一化为 [from 日 00:00, to 日+1) 字符串。 */
    private AnalysisFilter normalize(AnalysisFilter filter) {
        AnalysisFilter normalized = new AnalysisFilter();
        if (filter == null) {
            return normalized;
        }
        normalized.setEnterpriseNames(filter.getEnterpriseNames());
        normalized.setCities(filter.getCities());
        normalized.setJobNames(filter.getJobNames());
        if (filter.getStandardTagIds() != null) {
            for (String tagId : filter.getStandardTagIds()) {
                try {
                    Long.parseLong(tagId);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("standardTagIds 必须为数字 ID：" + tagId);
                }
            }
            normalized.setStandardTagIds(filter.getStandardTagIds());
        }
        if (hasText(filter.getFrom())) {
            normalized.setFrom(formatDateTime(parseDateLoose(filter.getFrom()).toLocalDate().atStartOfDay()));
        }
        if (hasText(filter.getTo())) {
            normalized.setTo(formatDateTime(parseDateLoose(filter.getTo()).toLocalDate().plusDays(1).atStartOfDay()));
        }
        return normalized;
    }

    private static AnalysisFilter shiftYear(AnalysisFilter current, int years) {
        AnalysisFilter shifted = new AnalysisFilter();
        shifted.setEnterpriseNames(current.getEnterpriseNames());
        shifted.setCities(current.getCities());
        shifted.setJobNames(current.getJobNames());
        shifted.setStandardTagIds(current.getStandardTagIds());
        if (current.getFrom() != null) {
            shifted.setFrom(formatDateTime(parseDateTime(current.getFrom()).plusYears(years)));
        }
        if (current.getTo() != null) {
            shifted.setTo(formatDateTime(parseDateTime(current.getTo()).plusYears(years)));
        }
        return shifted;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isEmpty();
    }

    private static LocalDateTime parseDateLoose(String value) {
        try {
            return LocalDate.parse(value).atStartOfDay();
        } catch (DateTimeParseException e) {
            return parseDateTime(value);
        }
    }

    private static LocalDateTime parseDateTime(String value) {
        try {
            return LocalDateTime.parse(value, DATE_TIME);
        } catch (DateTimeParseException e) {
            try {
                return LocalDateTime.parse(value);
            } catch (DateTimeParseException e2) {
                throw new IllegalArgumentException("时间格式非法（ISO 8601）：" + value);
            }
        }
    }

    private static String formatDateTime(LocalDateTime value) {
        return DATE_TIME.format(value);
    }
}
