package com.jLu.service;

// Implements: [REQ-10][AC-12][AC-13][AC-14][AC-15][AC-22][INV-13][INV-14] tasks.md T104 — 看板四指标卡服务
// spec.md#REQ-10（岗位需求总量去重计数、技能卡、AI 协同卡、企业卡）、spec.md#REQ-17（同比/环比/PP/零基期）。
// 口径承接（2026-12-03 用户裁决）：courseUncoveredCount=课程技能知识点关联的标准标签（课程服务覆盖快照）
// 中未出现在筛选范围岗位数据中的标签数（spec.md 术语表，方向与 AC-35 缺口相反，字段不复用）；
// 课程服务不可用时显式 503，不以 0 冒充（plan.md#1.5）。
// 期间语义（自裁，spec 未细化）：from 含、to 不含（按日归一化）；同比基期=去年同区间；
// 环比基期=紧邻等长区间；未给时间范围时统计全部历史、对比不可用。
// 比率格式（自裁，与 ImportResultView 一致）：百分数两位小数 HALF_UP + "%"；PP=带符号两位小数 + "个百分点"。
// 前端不重算指标（INV-13/14）：所有比率/对比在本服务出数。
import com.fasterxml.jackson.core.type.TypeReference;
import com.jLu.client.CourseCoverageClient;
import com.jLu.client.UserConfigClient;
import com.jLu.dto.AiCollaborationRingView;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.ComparisonValue;
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.dto.CourseCoverageSnapshot;
import com.jLu.dto.DashboardMetrics;
import com.jLu.dto.JobDemandView;
import com.jLu.dto.Page;
import com.jLu.dto.RegionCitiesConfigView;
import com.jLu.dto.RegionComparisonView;
import com.jLu.dto.SchoolCityConfigView;
import com.jLu.dto.SkillHotnessItem;
import com.jLu.dto.SoftwareTrendView;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.DashboardMetricsMapper;
import com.jLu.mapper.FormalRecordQueryMapper;
import com.jLu.mapper.StandardSkillTagMapper;
import com.jLu.mapper.TargetEnterpriseMapper;
import com.jLu.service.support.ComparisonCalculator;
import com.jLu.service.support.DataScopePolicy;
import com.jLu.service.support.QueryResultCache;
import com.jLu.service.support.SkillHotnessCalculator;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 看板四指标卡用例服务（业务规则与口径集中在此，Mapper 只聚合，plan.md#2.2）。 */
@Service
public class DashboardService {

    private static final java.time.format.DateTimeFormatter DATE_TIME =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 软件三类（spec.md 术语表-软件相关岗位：软件研发/数据与 AI/测试运维三类并集）。 */
    private static final String[] SOFTWARE_CATEGORIES = {"SOFTWARE_DEV", "DATA_AI", "TEST_OPS"};

    private final FormalRecordQueryMapper formalRecordQueryMapper;
    private final DashboardMetricsMapper dashboardMetricsMapper;
    private final TargetEnterpriseMapper targetEnterpriseMapper;
    private final StandardSkillTagMapper standardSkillTagMapper;
    private final CourseCoverageClient courseCoverageClient;
    private final UserConfigClient userConfigClient;
    private final Clock clock;
    private final QueryResultCache queryResultCache;

    public DashboardService(FormalRecordQueryMapper formalRecordQueryMapper,
                            DashboardMetricsMapper dashboardMetricsMapper,
                            TargetEnterpriseMapper targetEnterpriseMapper,
                            StandardSkillTagMapper standardSkillTagMapper,
                            CourseCoverageClient courseCoverageClient,
                            UserConfigClient userConfigClient,
                            Clock clock,
                            QueryResultCache queryResultCache) {
        this.formalRecordQueryMapper = formalRecordQueryMapper;
        this.dashboardMetricsMapper = dashboardMetricsMapper;
        this.targetEnterpriseMapper = targetEnterpriseMapper;
        this.standardSkillTagMapper = standardSkillTagMapper;
        this.courseCoverageClient = courseCoverageClient;
        this.userConfigClient = userConfigClient;
        this.clock = clock;
        this.queryResultCache = queryResultCache;
    }

    /** 组装四指标卡（AC-12/13/14/15）。命中查询结果缓存时与回源逐字段一致（T147）。 */
    public DashboardMetrics buildMetrics(AnalysisFilter filter, String userRoles) {
        // 数据范围（[REQ-02] [AC-03] plan.md#2.5）：公开统计聚合同样按记录城市归属过滤（教师=本校）；
        // 学校所在城市未配置 → 教师 409 显式拒绝不猜测（REQ-13）；显式请求范围外城市 → 403 不降级空列表
        // （plan.md#错误处理）；缓存键含角色范围（防跨角色缓存污染）。
        DataScopePolicy.DataScope scope = resolveDataScope(userRoles);
        scope.checkRequest(filter == null ? null : filter.getCities());
        return queryResultCache.getOrCompute("dashboard/metrics",
                Arrays.<Object>asList(scope.cacheKey(), filter),
                new TypeReference<DashboardMetrics>() {}, () -> computeMetrics(filter, scope));
    }

    /** 解析角色数据范围（plan.md#2.5：用户服务提供范围）；配置获取失败显式 503，不默认放行（plan.md#1.5）。 */
    private DataScopePolicy.DataScope resolveDataScope(String userRoles) {
        SchoolCityConfigView schoolCity;
        RegionCitiesConfigView regionCities;
        try {
            schoolCity = userConfigClient.getSchoolCity();
            regionCities = userConfigClient.getRegionCities();
        } catch (RuntimeException e) {
            throw new RemoteServiceUnavailableException("user-service",
                    "用户服务配置获取失败（/internal/configs/school-city、/internal/configs/region-cities）："
                            + e.getMessage());
        }
        return DataScopePolicy.resolve(userRoles, schoolCity, regionCities);
    }

    private DashboardMetrics computeMetrics(AnalysisFilter filter, DataScopePolicy.DataScope scope) {
        AnalysisFilter current = normalize(filter);
        current.setScopeCities(scope.getCities());
        boolean periodAvailable = current.getFrom() != null && current.getTo() != null;

        DashboardMetrics metrics = new DashboardMetrics();
        metrics.setJobDemandTotal(buildJobDemandTotal(current, periodAvailable));
        metrics.setSkillTags(buildSkillTags(current, periodAvailable));
        metrics.setAiCollaboration(buildAiCollaboration(current, periodAvailable));
        metrics.setEnterprises(buildEnterprises(current));
        return metrics;
    }

    // ================= 岗位需求总量卡（AC-12/AC-22） =================

    private DashboardMetrics.JobDemandTotal buildJobDemandTotal(AnalysisFilter current, boolean periodAvailable) {
        long count = formalRecordQueryMapper.countFormal(current);
        DashboardMetrics.JobDemandTotal total = new DashboardMetrics.JobDemandTotal();
        total.setCount(count);
        if (periodAvailable) {
            total.setYearOnYear(toComparison(count, formalRecordQueryMapper.countFormal(shiftYear(current, -1)), true));
            AnalysisFilter previous = previousEqualLength(current);
            total.setMonthOnMonth(toComparison(count, formalRecordQueryMapper.countFormal(previous), true));
        } else {
            total.setYearOnYear(toComparison(count, 0, false));
            total.setMonthOnMonth(toComparison(count, 0, false));
        }
        return total;
    }

    // ================= 技能标签热度卡（AC-13） =================

    private DashboardMetrics.SkillTags buildSkillTags(AnalysisFilter current, boolean periodAvailable) {
        DashboardMetrics.SkillTags tags = new DashboardMetrics.SkillTags();
        long distinctCount = dashboardMetricsMapper.countDistinctTags(current);
        tags.setDistinctCount(distinctCount);
        tags.setNewCount(periodAvailable ? dashboardMetricsMapper.countNewTags(current) : distinctCount);
        tags.setCourseUncoveredCount(countCourseUncoveredTags(current));
        tags.setMonthly(buildMonthly(current, periodAvailable));
        return tags;
    }

    /**
     * 课程未覆盖标签数（spec.md 术语表）：课程技能知识点关联的标准标签中，
     * 未出现在筛选范围岗位数据中的数量。方向与 AC-35 岗位需求缺口相反，字段不复用（plan.md#1.3 风险①）。
     */
    private long countCourseUncoveredTags(AnalysisFilter current) {
        List<Map<String, Object>> activeTags = standardSkillTagMapper.findActiveStandardTags();
        if (activeTags.isEmpty()) {
            return 0L;
        }
        List<String> activeTagIds = new ArrayList<String>();
        for (Map<String, Object> tag : activeTags) {
            activeTagIds.add(String.valueOf(((Number) tag.get("id")).longValue()));
        }
        CourseCoverageRequest request = new CourseCoverageRequest();
        request.setStandardTagIds(activeTagIds);
        CourseCoverageSnapshot snapshot;
        try {
            snapshot = courseCoverageClient.getCoverage(request);
        } catch (RuntimeException e) {
            // 显式失败（plan.md#1.5）：课程服务不可用不得以 0 冒充"课程未覆盖标签数"
            throw new RemoteServiceUnavailableException("course-service",
                    "课程服务覆盖快照获取失败（/internal/course-coverage）：" + e.getMessage());
        }
        if (snapshot == null) {
            throw new RemoteServiceUnavailableException("course-service",
                    "课程服务覆盖快照为空（/internal/course-coverage）");
        }
        Set<String> covered = new HashSet<String>();
        if (snapshot.getCoveredTagIds() != null) {
            covered.addAll(snapshot.getCoveredTagIds());
        }
        Set<String> inScope = new HashSet<String>();
        for (Long tagId : dashboardMetricsMapper.findDistinctTagIds(current)) {
            inScope.add(String.valueOf(tagId));
        }
        covered.removeAll(inScope);
        return covered.size();
    }

    private List<DashboardMetrics.MonthlyCount> buildMonthly(AnalysisFilter current, boolean periodAvailable) {
        List<DashboardMetrics.MonthlyCount> monthly = new ArrayList<DashboardMetrics.MonthlyCount>();
        Map<String, Long> observed = new HashMap<String, Long>();
        for (Map<String, Object> row : dashboardMetricsMapper.monthlyTagCounts(current)) {
            observed.put(String.valueOf(row.get("month")), ((Number) row.get("tag_count")).longValue());
        }
        if (!periodAvailable) {
            for (Map.Entry<String, Long> entry : observed.entrySet()) {
                monthly.add(new DashboardMetrics.MonthlyCount(entry.getKey(), entry.getValue()));
            }
            monthly.sort((a, b) -> a.getMonth().compareTo(b.getMonth()));
            return monthly;
        }
        // 期间内逐月零填充（柱状图横轴连续）
        YearMonth cursor = YearMonth.from(parseDateLoose(current.getFrom()));
        YearMonth end = YearMonth.from(parseDateLoose(current.getTo()).minusDays(1));
        while (!cursor.isAfter(end)) {
            String key = cursor.toString();
            monthly.add(new DashboardMetrics.MonthlyCount(key, observed.containsKey(key) ? observed.get(key) : 0L));
            cursor = cursor.plusMonths(1);
        }
        return monthly;
    }

    // ================= AI 协同岗位占比卡（AC-14/INV-14） =================

    private DashboardMetrics.AiCollaboration buildAiCollaboration(AnalysisFilter current, boolean periodAvailable) {
        DashboardMetrics.AiCollaboration card = new DashboardMetrics.AiCollaboration();
        long numerator = dashboardMetricsMapper.countAiCollaborative(current);
        long denominator = formalRecordQueryMapper.countFormal(current);
        card.setNumerator(numerator);
        card.setDenominator(denominator);
        // 分母=全部岗位（INV-14 与环形图口径隔离）；零分母不冒充 0%（AC-22 精神）
        card.setRatio(denominator > 0 ? formatPercent(numerator * 100.0 / denominator) : null);
        if (periodAvailable) {
            AnalysisFilter lastYear = shiftYear(current, -1);
            long lastYearNumerator = dashboardMetricsMapper.countAiCollaborative(lastYear);
            long lastYearDenominator = formalRecordQueryMapper.countFormal(lastYear);
            if (lastYearDenominator > 0) {
                double currentPct = numerator * 100.0 / denominator;
                double lastYearPct = lastYearNumerator * 100.0 / lastYearDenominator;
                ComparisonCalculator.Value pp = ComparisonCalculator.percentagePoint(lastYearPct, currentPct);
                card.setPpToLastYear(formatPercentagePoint(pp.rate()));
                card.setComparisonAvailable(true);
            } else {
                // 零基期：暂无对比（AC-22），不给 PP
                card.setComparisonAvailable(false);
            }
        } else {
            card.setComparisonAvailable(false);
        }
        return card;
    }

    // ================= 数据覆盖企业卡（AC-15） =================

    private DashboardMetrics.Enterprises buildEnterprises(AnalysisFilter current) {
        DashboardMetrics.Enterprises card = new DashboardMetrics.Enterprises();
        card.setDistinctCount(dashboardMetricsMapper.countDistinctCompanies(current));
        card.setCityCount(dashboardMetricsMapper.countDistinctCities(current));
        card.setQuarterlyNewCount(dashboardMetricsMapper.countCompaniesFirstAppearedIn(
                current, quarterStart(), quarterEnd()));
        long targetTotal = targetEnterpriseMapper.countAll();
        if (targetTotal == 0) {
            // 清单为空显示"暂无覆盖率"（AC-15）：available=false 且不给数值
            card.setTargetCoverageAvailable(false);
        } else {
            long covered = targetEnterpriseMapper.countCovered(current);
            card.setTargetCoverageRate(formatPercent(covered * 100.0 / targetTotal));
            card.setTargetCoverageAvailable(true);
        }
        return card;
    }

    // ================= 软件岗位趋势（AC-16/REQ-11，T105/T106） =================

    /**
     * 软件岗位趋势（REQ-11）：近 months 个自然月（含当前时钟月，自裁）按发布时间逐月聚合
     * softwareCount（软件三类并集）/otherCount/softwareRatio，悬浮环比=相邻自然月软件岗位数环比
     * （baseline=上月新增数）；底部三类总量及同比（基期=去年同区间，口径 1）；
     * 缺发布时间记录不进趋势桶，以 missingPublishTimeCount 标记缺失（AC-16，自裁：
     * 仅统计软件相关人群，其他岗位不进入该趋势，T106 完成判据）。
     * 数据范围（[REQ-02] [AC-03] plan.md#2.5）：同 buildMetrics，范围下推 formalScope，缓存键含角色范围。
     */
    public SoftwareTrendView buildSoftwareTrend(AnalysisFilter filter, int months, String userRoles) {
        DataScopePolicy.DataScope scope = resolveDataScope(userRoles);
        scope.checkRequest(filter == null ? null : filter.getCities());
        return queryResultCache.getOrCompute("software-trend",
                Arrays.<Object>asList(scope.cacheKey(), filter, months),
                new TypeReference<SoftwareTrendView>() {}, () -> computeSoftwareTrend(filter, months, scope));
    }

    private SoftwareTrendView computeSoftwareTrend(AnalysisFilter filter, int months, DataScopePolicy.DataScope scope) {
        if (months != 3 && months != 12) {
            throw new IllegalArgumentException("months 仅支持 3 或 12（REQ-11 近 3/12 个月趋势）：" + months);
        }
        AnalysisFilter current = normalize(filter);
        current.setScopeCities(scope.getCities());
        YearMonth endMonth = YearMonth.from(LocalDate.now(clock));
        YearMonth startMonth = endMonth.minusMonths(months - 1);
        String winFrom = formatDateTime(startMonth.atDay(1).atStartOfDay());
        String winTo = formatDateTime(endMonth.plusMonths(1).atDay(1).atStartOfDay());

        // 比窗口多聚合前 1 个自然月：首月"上月新增数与环比"基线（REQ-11 悬浮展示）
        String prevFrom = formatDateTime(startMonth.minusMonths(1).atDay(1).atStartOfDay());
        Map<String, long[]> observed = new HashMap<String, long[]>();
        for (Map<String, Object> row : dashboardMetricsMapper.monthlySoftwareCounts(current, prevFrom, winTo)) {
            observed.put(String.valueOf(row.get("month")), new long[]{
                    ((Number) row.get("software_count")).longValue(),
                    ((Number) row.get("other_count")).longValue()});
        }

        SoftwareTrendView view = new SoftwareTrendView();
        List<SoftwareTrendView.MonthlyPoint> monthly = new ArrayList<SoftwareTrendView.MonthlyPoint>();
        YearMonth cursor = startMonth;
        while (!cursor.isAfter(endMonth)) {
            long[] counts = observed.containsKey(cursor.toString())
                    ? observed.get(cursor.toString()) : new long[]{0L, 0L};
            String prevKey = cursor.minusMonths(1).toString();
            long prevSoftware = observed.containsKey(prevKey) ? observed.get(prevKey)[0] : 0L;
            SoftwareTrendView.MonthlyPoint point = new SoftwareTrendView.MonthlyPoint();
            point.setMonth(cursor.toString());
            point.setSoftwareCount(counts[0]);
            point.setOtherCount(counts[1]);
            long total = counts[0] + counts[1];
            // 零数据月份无占比可算，显式 null 空态，不冒充 0%（AC-22 精神）
            point.setSoftwareRatio(total > 0 ? formatPercent(counts[0] * 100.0 / total) : null);
            point.setMonthOnMonth(toComparison(counts[0], prevSoftware, true));
            monthly.add(point);
            cursor = cursor.plusMonths(1);
        }
        view.setMonthly(monthly);

        String lastYearFrom = formatDateTime(startMonth.minusYears(1).atDay(1).atStartOfDay());
        String lastYearTo = formatDateTime(endMonth.plusMonths(1).minusYears(1).atDay(1).atStartOfDay());
        Map<String, Long> currentCounts = countsByCategory(
                dashboardMetricsMapper.categoryCounts(current, winFrom, winTo));
        Map<String, Long> lastYearCounts = countsByCategory(
                dashboardMetricsMapper.categoryCounts(current, lastYearFrom, lastYearTo));
        List<SoftwareTrendView.CategoryTotal> totals = new ArrayList<SoftwareTrendView.CategoryTotal>();
        for (String category : SOFTWARE_CATEGORIES) {
            SoftwareTrendView.CategoryTotal total = new SoftwareTrendView.CategoryTotal();
            total.setCategory(category);
            total.setCount(currentCounts.containsKey(category) ? currentCounts.get(category) : 0L);
            long baseline = lastYearCounts.containsKey(category) ? lastYearCounts.get(category) : 0L;
            total.setYearOnYear(toComparison(total.getCount(), baseline, true));
            totals.add(total);
        }
        view.setCategoryTotals(totals);
        view.setMissingPublishTimeCount(dashboardMetricsMapper.countMissingPublishTime(current));
        return view;
    }

    private static Map<String, Long> countsByCategory(List<Map<String, Object>> rows) {
        Map<String, Long> counts = new HashMap<String, Long>();
        for (Map<String, Object> row : rows) {
            counts.put(String.valueOf(row.get("category")), ((Number) row.get("cnt")).longValue());
        }
        return counts;
    }

    // ================= 技能热度排行（AC-17/REQ-12，T107/T108） =================

    /**
     * 技能热度排行（REQ-12/AC-17）：Mapper 只聚合频次/薪资/增速输入，归一化加权评分由
     * SkillHotnessCalculator 出数（INV-13 前端不重算，plan.md#2.2）。薪资溢价口径按 plan.md#B-02：
     * 代表值=（下限+上限）÷2（单边取该边）、比较集合=该技能外全部有效岗位（含未提技能要求岗位）；
     * 负溢价/负增速截 0、因子最大值为 0 全 0、无薪资技能 50:20 放大并标记弱可比（计算器口径）。
     * 需求同比增速基期=去年同区间（口径 1）；未给时间范围时增速不可用（对比不可用）。
     * 数据范围（[REQ-02] [AC-03] plan.md#2.5）：同 buildMetrics，范围下推 formalScope，缓存键含角色范围。
     */
    public Page<SkillHotnessItem> buildSkillHotness(AnalysisFilter filter, int page, int size, String userRoles) {
        DataScopePolicy.DataScope scope = resolveDataScope(userRoles);
        scope.checkRequest(filter == null ? null : filter.getCities());
        return queryResultCache.getOrCompute("skill-hotness",
                Arrays.<Object>asList(scope.cacheKey(), filter, page, size),
                new TypeReference<Page<SkillHotnessItem>>() {}, () -> computeSkillHotness(filter, page, size, scope));
    }

    private Page<SkillHotnessItem> computeSkillHotness(AnalysisFilter filter, int page, int size,
                                                       DataScopePolicy.DataScope scope) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("page/size 必须为正整数：" + page + "/" + size);
        }
        AnalysisFilter current = normalize(filter);
        current.setScopeCities(scope.getCities());
        boolean periodAvailable = current.getFrom() != null && current.getTo() != null;

        List<Map<String, Object>> freqRows = dashboardMetricsMapper.skillFrequencies(current);
        Page<SkillHotnessItem> result = new Page<SkillHotnessItem>();
        result.setPage(page);
        result.setSize(size);
        if (freqRows.isEmpty()) {
            result.setItems(new ArrayList<SkillHotnessItem>());
            result.setTotal(0L);
            return result;
        }

        Map<Long, String> tagNames = new LinkedHashMap<Long, String>();
        Map<String, Long> nameToId = new HashMap<String, Long>();
        Map<Long, Integer> frequencies = new HashMap<Long, Integer>();
        for (Map<String, Object> row : freqRows) {
            long tagId = ((Number) row.get("tag_id")).longValue();
            String tagName = String.valueOf(row.get("tag_name"));
            tagNames.put(tagId, tagName);
            nameToId.put(tagName, tagId);
            frequencies.put(tagId, ((Number) row.get("frequency")).intValue());
        }

        Map<Long, double[]> salaryStats = new HashMap<Long, double[]>();
        for (Map<String, Object> row : dashboardMetricsMapper.skillSalaryStats(current)) {
            salaryStats.put(((Number) row.get("tag_id")).longValue(),
                    new double[]{((Number) row.get("salary_count")).doubleValue(),
                                 ((Number) row.get("salary_sum")).doubleValue()});
        }
        Map<String, Object> global = dashboardMetricsMapper.globalSalaryStats(current);
        double globalCount = ((Number) global.get("salary_count")).doubleValue();
        double globalSum = ((Number) global.get("salary_sum")).doubleValue();

        Map<Long, Long> lastYearFrequencies = new HashMap<Long, Long>();
        if (periodAvailable) {
            for (Map<String, Object> row : dashboardMetricsMapper.skillFrequencies(shiftYear(current, -1))) {
                lastYearFrequencies.put(((Number) row.get("tag_id")).longValue(),
                        ((Number) row.get("frequency")).longValue());
            }
        }

        List<SkillHotnessCalculator.SkillMetric> metrics = new ArrayList<SkillHotnessCalculator.SkillMetric>();
        for (Map.Entry<Long, String> entry : tagNames.entrySet()) {
            long tagId = entry.getKey();
            int frequency = frequencies.get(tagId);
            // B-02 薪资溢价 =（该技能岗位均薪 − 其他技能岗位均薪）÷ 其他技能岗位均薪 × 100%
            Double salaryPremium = null;
            double[] salary = salaryStats.get(tagId);
            if (salary != null && salary[0] > 0 && globalCount - salary[0] > 0) {
                double avgWith = salary[1] / salary[0];
                double avgWithout = (globalSum - salary[1]) / (globalCount - salary[0]);
                if (avgWithout != 0.0) {
                    salaryPremium = (avgWith - avgWithout) / avgWithout * 100.0;
                }
            }
            // 需求同比增速（口径 1：基期=去年同区间）；零基期不可比 → null，计算器按 0 分
            Double growthRate = null;
            if (periodAvailable) {
                long baseline = lastYearFrequencies.containsKey(tagId) ? lastYearFrequencies.get(tagId) : 0L;
                if (baseline > 0) {
                    growthRate = (frequency - baseline) * 100.0 / baseline;
                }
            }
            metrics.add(new SkillHotnessCalculator.SkillMetric(
                    entry.getValue(), frequency, salaryPremium, growthRate));
        }

        List<SkillHotnessCalculator.SkillHotness> hotnessList = SkillHotnessCalculator.calculate(metrics);
        List<SkillHotnessItem> items = new ArrayList<SkillHotnessItem>();
        for (SkillHotnessCalculator.SkillHotness hotness : hotnessList) {
            SkillHotnessItem item = new SkillHotnessItem();
            item.setTagId(String.valueOf(nameToId.get(hotness.skillName())));
            item.setTagName(hotness.skillName());
            item.setFrequencyScore(formatScore(hotness.frequencyScore()));
            item.setSalaryPremiumScore(hotness.salaryScore() == null ? null : formatScore(hotness.salaryScore()));
            item.setGrowthScore(formatScore(hotness.growthScore()));
            item.setScore(formatScore(hotness.totalScore()));
            item.setSalaryFactorAvailable(hotness.salaryScore() != null);
            item.setComparabilityWeak(hotness.comparabilityWeak());
            items.add(item);
        }
        result.setTotal(items.size());
        int fromIndex = (page - 1) * size;
        result.setItems(fromIndex >= items.size()
                ? new ArrayList<SkillHotnessItem>()
                : new ArrayList<SkillHotnessItem>(
                        items.subList(fromIndex, Math.min(fromIndex + size, items.size()))));
        return result;
    }

    /** 归一化得分格式（0-100 得分非百分比，HALF_UP 两位小数字符串，自裁）；-0.0 归一为 0.0。 */
    private static String formatScore(double value) {
        double normalized = value == 0.0 ? 0.0 : value;
        return BigDecimal.valueOf(normalized).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    // ================= 区域对比（AC-18/REQ-13，T109/T110） =================

    /** 三范围名称（spec 术语表：本地样本 / 长三角区域样本 / 公开统计数据）。 */
    private static final String REGION_SCHOOL = "本校";
    private static final String REGION_DELTA = "长三角";
    private static final String REGION_PUBLIC = "公开";

    /**
     * 区域对比（REQ-13/AC-18）：按城市汇总岗位数（降序）、三范围标识（本校=city==schoolCity、
     * 长三角=city∈清单、公开=全部，三范围可重叠）与区域极差（max−min，spec 术语表口径，不展示倍数）。
     * 学校城市与长三角清单来自用户服务 /internal/configs（plan.md#3.4，B-04）：
     * 未配置本地城市 → StateConflictException(409) 明确提示，不猜测（T109 完成判据）；
     * 远程不可用 → RemoteServiceUnavailableException(503) 显式失败（T110 完成判据，不猜默认城市）。
     * 空结果返回有效结构（cities 空数组、regions 3 行、regionExtremum 空态 null，自裁）。
     * 数据范围（[REQ-02] [AC-03] plan.md#2.5）：公开统计聚合同样按记录城市归属过滤（教师=本校），
     * 范围下推 formalScope；显式请求范围外城市 → 403 不降级空列表；缓存键含角色范围（防跨角色缓存污染）。
     */
    public RegionComparisonView buildRegionComparison(AnalysisFilter filter, String userRoles) {
        DataScopePolicy.DataScope scope = resolveDataScope(userRoles);
        scope.checkRequest(filter == null ? null : filter.getCities());
        return queryResultCache.getOrCompute("regions", Arrays.<Object>asList(scope.cacheKey(), filter),
                new TypeReference<RegionComparisonView>() {}, () -> computeRegionComparison(filter, scope));
    }

    private RegionComparisonView computeRegionComparison(AnalysisFilter filter, DataScopePolicy.DataScope scope) {
        AnalysisFilter current = normalize(filter);
        current.setScopeCities(scope.getCities());
        SchoolCityConfigView schoolCity;
        RegionCitiesConfigView regionCities;
        try {
            schoolCity = userConfigClient.getSchoolCity();
            regionCities = userConfigClient.getRegionCities();
        } catch (RuntimeException e) {
            throw new RemoteServiceUnavailableException("user-service",
                    "用户服务配置获取失败（/internal/configs/school-city、/internal/configs/region-cities）："
                            + e.getMessage());
        }
        if (schoolCity == null || !Boolean.TRUE.equals(schoolCity.getConfigured())
                || schoolCity.getValue() == null || schoolCity.getValue().trim().isEmpty()) {
            throw new StateConflictException(
                    "学校所在城市未配置，无法标记本地城市；请系统管理员先配置后再查看区域对比（REQ-13 不猜测本地城市）");
        }
        String schoolCityName = schoolCity.getValue().trim();
        List<String> deltaCities = (regionCities == null || regionCities.getValue() == null)
                ? new ArrayList<String>() : regionCities.getValue();

        List<Map<String, Object>> rows = dashboardMetricsMapper.cityCounts(current);
        List<RegionComparisonView.CityRow> cities = new ArrayList<RegionComparisonView.CityRow>();
        long localCount = 0L;
        long deltaCount = 0L;
        Long max = null;
        Long min = null;
        for (Map<String, Object> row : rows) {
            String city = String.valueOf(row.get("city"));
            long count = ((Number) row.get("cnt")).longValue();
            boolean local = schoolCityName.equals(city);
            boolean inDelta = deltaCities.contains(city);
            RegionComparisonView.CityRow cityRow = new RegionComparisonView.CityRow();
            cityRow.setCity(city);
            cityRow.setCount(count);
            cityRow.setLocal(local);
            cityRow.setYangtzeDelta(inDelta);
            cities.add(cityRow);
            if (local) {
                localCount += count;
            }
            if (inDelta) {
                deltaCount += count;
            }
            max = (max == null || count > max) ? count : max;
            min = (min == null || count < min) ? count : min;
        }

        RegionComparisonView view = new RegionComparisonView();
        List<RegionComparisonView.RegionRow> regions = new ArrayList<RegionComparisonView.RegionRow>();
        regions.add(regionRow(REGION_SCHOOL, localCount));
        regions.add(regionRow(REGION_DELTA, deltaCount));
        regions.add(regionRow(REGION_PUBLIC, formalRecordQueryMapper.countFormal(current)));
        view.setRegions(regions);
        view.setCities(cities);
        view.setRegionExtremum(max == null ? null : max - min);
        view.setSchoolCityConfigured(true);
        return view;
    }

    private static RegionComparisonView.RegionRow regionRow(String name, long count) {
        RegionComparisonView.RegionRow row = new RegionComparisonView.RegionRow();
        row.setName(name);
        row.setCount(count);
        return row;
    }

    // ================= 软件岗位 AI 协同占比环形图（AC-19/REQ-14，T111/T112） =================

    /**
     * 软件岗位 AI 协同占比环形图（spec.md 术语表）：占比=当期 AI 协同类软件岗位数 ÷ 当期全部
     * 软件岗位需求数量（分子=AI 协同且软件相关、分母=软件三类并集，与指标卡"分母=全部岗位"
     * 口径隔离，INV-14）；其他岗位不计入该图（AC-19）；JD 信息不足判断不出按非协同计；
     * 分母 0 → ratio=null（无匹配数据不算 0%，前端空态）。
     * 数据范围（[REQ-02] [AC-03] plan.md#2.5）：公开统计聚合同样按记录城市归属过滤，缓存键含角色范围。
     */
    public AiCollaborationRingView buildAiCollaborationRing(AnalysisFilter filter, String userRoles) {
        DataScopePolicy.DataScope scope = resolveDataScope(userRoles);
        scope.checkRequest(filter == null ? null : filter.getCities());
        return queryResultCache.getOrCompute("ai-collaboration-structure",
                Arrays.<Object>asList(scope.cacheKey(), filter),
                new TypeReference<AiCollaborationRingView>() {}, () -> computeAiCollaborationRing(filter, scope));
    }

    private AiCollaborationRingView computeAiCollaborationRing(AnalysisFilter filter, DataScopePolicy.DataScope scope) {
        AnalysisFilter current = normalize(filter);
        current.setScopeCities(scope.getCities());
        Map<String, Object> counts = dashboardMetricsMapper.ringCounts(current);
        long softwareTotal = ((Number) counts.get("software_total")).longValue();
        long collaborative = ((Number) counts.get("collaborative_count")).longValue();
        AiCollaborationRingView view = new AiCollaborationRingView();
        view.setCollaborativeCount(collaborative);
        view.setNonCollaborativeCount(softwareTotal - collaborative);
        view.setRatio(softwareTotal > 0 ? formatPercent(collaborative * 100.0 / softwareTotal) : null);
        return view;
    }

    // ================= 岗位需求明细（AC-20/REQ-15，T113/T114） =================

    /**
     * 岗位需求明细（REQ-15/AC-20）：岗位名称仅基础清洗精确分组（不合并同义/别名），count=命中记录数
     * （非招聘人数）、total=企业命中数（组内去重企业数）、latest=最新发布时间；count 降序 + 名称升序
     * 稳定分页（T114 完成判据）；同比基期=去年同区间（口径 1），零基期暂无对比（AC-22/REQ-17）。
     * totalCount=查询命中记录总数（不是页大小），hasMore=还有下一页（jobs 为当前页条目）；
     * 不出现紧缺指数/紧缺状态字段（spec.md#REQ-15）。
     * 数据范围（[REQ-02] [AC-03] plan.md#2.5）：同 buildMetrics，范围下推 formalScope，缓存键含角色范围。
     */
    public JobDemandView buildJobDemand(AnalysisFilter filter, int page, int size, String userRoles) {
        DataScopePolicy.DataScope scope = resolveDataScope(userRoles);
        scope.checkRequest(filter == null ? null : filter.getCities());
        return queryResultCache.getOrCompute("jobs",
                Arrays.<Object>asList(scope.cacheKey(), filter, page, size),
                new TypeReference<JobDemandView>() {}, () -> computeJobDemand(filter, page, size, scope));
    }

    private JobDemandView computeJobDemand(AnalysisFilter filter, int page, int size, DataScopePolicy.DataScope scope) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("page/size 必须为正整数：" + page + "/" + size);
        }
        AnalysisFilter current = normalize(filter);
        current.setScopeCities(scope.getCities());
        boolean periodAvailable = current.getFrom() != null && current.getTo() != null;
        Map<String, Long> baselineCounts = new HashMap<String, Long>();
        if (periodAvailable) {
            for (Map<String, Object> row : dashboardMetricsMapper.jobDemandCounts(shiftYear(current, -1))) {
                baselineCounts.put(String.valueOf(row.get("name")), ((Number) row.get("cnt")).longValue());
            }
        }
        JobDemandView view = new JobDemandView();
        List<JobDemandView.Item> jobs = new ArrayList<JobDemandView.Item>();
        for (Map<String, Object> row : dashboardMetricsMapper.jobDemandRows(current, (long) (page - 1) * size, size)) {
            JobDemandView.Item item = new JobDemandView.Item();
            String name = String.valueOf(row.get("name"));
            long count = ((Number) row.get("cnt")).longValue();
            Long baseline = baselineCounts.get(name);
            item.setName(name);
            item.setCount(count);
            item.setTotal(((Number) row.get("company_cnt")).longValue());
            item.setLatest(row.get("latest") == null ? null : String.valueOf(row.get("latest")));
            item.setYearOnYear(toComparison(count, baseline == null ? 0L : baseline, periodAvailable));
            jobs.add(item);
        }
        view.setJobs(jobs);
        view.setPage(page);
        view.setSize(size);
        view.setTotalCount(formalRecordQueryMapper.countFormal(current));
        view.setHasMore((long) page * size < dashboardMetricsMapper.countJobDemandGroups(current));
        return view;
    }

    // ================= 期间与格式工具 =================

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

    private AnalysisFilter shiftYear(AnalysisFilter current, int years) {
        AnalysisFilter shifted = copyFilter(current);
        if (current.getFrom() != null) {
            shifted.setFrom(formatDateTime(parseDateTime(current.getFrom()).plusYears(years)));
        }
        if (current.getTo() != null) {
            shifted.setTo(formatDateTime(parseDateTime(current.getTo()).plusYears(years)));
        }
        return shifted;
    }

    private AnalysisFilter previousEqualLength(AnalysisFilter current) {
        AnalysisFilter previous = copyFilter(current);
        LocalDateTime from = parseDateTime(current.getFrom());
        LocalDateTime to = parseDateTime(current.getTo());
        Duration duration = Duration.between(from, to);
        previous.setFrom(formatDateTime(from.minus(duration)));
        previous.setTo(formatDateTime(from));
        return previous;
    }

    private AnalysisFilter copyFilter(AnalysisFilter source) {
        AnalysisFilter copy = new AnalysisFilter();
        copy.setFrom(source.getFrom());
        copy.setTo(source.getTo());
        copy.setEnterpriseNames(source.getEnterpriseNames());
        copy.setCities(source.getCities());
        copy.setJobNames(source.getJobNames());
        copy.setStandardTagIds(source.getStandardTagIds());
        copy.setScopeCities(source.getScopeCities());
        return copy;
    }

    /** 本季度（含 clock 当天所在自然季度）起点（季度新增企业数口径，自裁）。 */
    private String quarterStart() {
        YearMonth month = YearMonth.from(LocalDate.now(clock));
        int firstMonth = ((month.getMonthValue() - 1) / 3) * 3 + 1;
        return formatDateTime(YearMonth.of(month.getYear(), firstMonth).atDay(1).atStartOfDay());
    }

    /** 本季度末（不含）= 下季度首日 00:00。 */
    private String quarterEnd() {
        YearMonth month = YearMonth.from(LocalDate.now(clock));
        int firstMonth = ((month.getMonthValue() - 1) / 3) * 3 + 1;
        return formatDateTime(YearMonth.of(month.getYear(), firstMonth).plusMonths(3).atDay(1).atStartOfDay());
    }

    private ComparisonValue toComparison(long current, long baseline, boolean periodsAvailable) {
        ComparisonValue value = new ComparisonValue();
        value.setCurrent(String.valueOf(current));
        if (!periodsAvailable) {
            value.setComparisonAvailable(false);
            return value;
        }
        value.setBaseline(String.valueOf(baseline));
        ComparisonCalculator.Value calc = ComparisonCalculator.absolute((double) baseline, (double) current);
        if (calc.comparisonAvailable()) {
            value.setRate(formatPercent(calc.rate()));
            value.setComparisonAvailable(true);
        } else {
            // 零基期：展示本期值和"暂无对比"，rate 不给（AC-22/REQ-17）
            value.setComparisonAvailable(false);
        }
        return value;
    }

    private static String formatPercent(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private static String formatPercentagePoint(double value) {
        BigDecimal rounded = BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
        return (rounded.compareTo(BigDecimal.ZERO) >= 0 ? "+" : "") + rounded.toPlainString() + "个百分点";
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
