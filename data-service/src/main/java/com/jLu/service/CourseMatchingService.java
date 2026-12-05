package com.jLu.service;

// Implements: [REQ-27][AC-35][INV-01] tasks.md T134 — 课程匹配分析服务
// spec.md#REQ-27（按相同标准技能标签比较岗位需求与课程技能知识点关联，识别课程覆盖和缺口；
//   技能知识点与技能标签是不同对象；数据不足时明确提示无法形成完整匹配结论）、
// spec.md#AC-35（缺口=岗位标准技能标签未被任何课程技能知识点关联，作为调整建议依据）。
// 组合计算（plan.md#2.6/6.3 独立 schema）：需求侧聚合在数据服务（Mapper 只聚合，INV-01），课程覆盖快照经
// 课程服务 /internal/course-coverage 远程获取，禁止跨库 Join；远程失败 → 整体显式不可用 503，
// 不伪造覆盖/缺口结论（plan.md#1.5）。
// 口径风险（plan.md#1.3 风险①，严禁违反）：本服务缺口=筛选范围内岗位需求标签中未被课程技能知识点覆盖的标签
//   （AC-35 方向）；与 DashboardMetrics.courseUncoveredCount（课程关联标签−筛选范围岗位标签，spec 术语表
//   "课程未覆盖标签"）方向相反，不复用其字段或 SQL，独立实现。
// 数据充分性（REQ-27）：无岗位需求标签或课程关联数据不足（覆盖快照 dataSufficient=false）时，
//   显式"无法形成完整匹配结论"，不给伪 0 覆盖/缺口结论。
// 期间口径：from 含、to 不含，归一化 [日 00:00, 日+1)（与 AdjustmentSnapshotService 同口径）。
// 数据范围（[REQ-02] [AC-03] plan.md#2.5）：经 UserConfigClient 解析 school-city/region-cities 后由
//   DataScopePolicy 判定允许城市集合，下推 formalScope 按记录城市归属过滤（结果仅含范围内数据）；
//   学校所在城市未配置 → 教师 409 显式拒绝不猜测（REQ-13）；显式请求范围外城市 → 403 不降级空列表；
//   用户服务配置获取失败 → 503 显式失败不默认放行（plan.md#1.5）。本入口无查询结果缓存，无缓存键口径。
import com.jLu.client.CourseCoverageClient;
import com.jLu.client.UserConfigClient;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.dto.CourseCoverageSnapshot;
import com.jLu.dto.CourseMatchingView;
import com.jLu.dto.RegionCitiesConfigView;
import com.jLu.dto.SchoolCityConfigView;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.mapper.CourseMatchingMapper;
import com.jLu.service.support.DataScopePolicy;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 课程匹配分析用例服务（业务口径集中在此，Mapper 只聚合，plan.md#2.2）。 */
@Service
public class CourseMatchingService {

    private static final DateTimeFormatter SQL_DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final CourseMatchingMapper courseMatchingMapper;
    private final CourseCoverageClient courseCoverageClient;
    private final UserConfigClient userConfigClient;

    public CourseMatchingService(CourseMatchingMapper courseMatchingMapper,
                                 CourseCoverageClient courseCoverageClient,
                                 UserConfigClient userConfigClient) {
        this.courseMatchingMapper = courseMatchingMapper;
        this.courseCoverageClient = courseCoverageClient;
        this.userConfigClient = userConfigClient;
    }

    /**
     * 课程匹配分析（REQ-27/AC-35）：按相同标准技能标签比较筛选范围内岗位需求与课程技能知识点关联，
     * 输出覆盖/缺口/数据充分性三要素。数据范围（[REQ-02] [AC-03] plan.md#2.5）由服务端执行过滤/拒绝。
     *
     * @throws IllegalArgumentException 筛选参数非法（400）
     * @throws RemoteServiceUnavailableException 课程服务覆盖快照失败 → 整体显式不可用（503）
     */
    public CourseMatchingView buildCourseMatching(AnalysisFilter filter, Long curriculumId, String userRoles) {
        // 数据范围（[REQ-02] [AC-03]）：学校所在城市未配置 → 教师 409 显式拒绝不猜测（REQ-13）；
        // 显式请求范围外城市 → 403 不降级空列表（plan.md#错误处理）；配置获取失败 → 503（plan.md#1.5）
        DataScopePolicy.DataScope scope = resolveDataScope(userRoles);
        scope.checkRequest(filter == null ? null : filter.getCities());
        AnalysisFilter current = normalize(filter);
        current.setScopeCities(scope.getCities());
        List<Map<String, Object>> demandRows = courseMatchingMapper.findDemandTagCounts(current);
        if (demandRows.isEmpty()) {
            // 数据不足（无岗位需求标签）：显式"无法形成完整匹配结论"，不给伪 0（REQ-27）
            return insufficient("无法形成完整匹配结论：筛选范围内无岗位需求标签（REQ-27 数据不足）");
        }

        List<CourseMatchingView.Item> demandTags = new ArrayList<CourseMatchingView.Item>();
        List<String> demandTagIds = new ArrayList<String>();
        for (Map<String, Object> row : demandRows) {
            CourseMatchingView.Item item = new CourseMatchingView.Item();
            item.setStandardTagId(String.valueOf(((Number) row.get("tag_id")).longValue()));
            item.setTagName(String.valueOf(row.get("tag_name")));
            item.setDemandCount(((Number) row.get("demand_count")).longValue());
            demandTags.add(item);
            demandTagIds.add(item.getStandardTagId());
        }

        CourseCoverageRequest request = new CourseCoverageRequest();
        request.setStandardTagIds(demandTagIds);
        request.setCurriculumId(curriculumId);
        CourseCoverageSnapshot snapshot;
        try {
            snapshot = courseCoverageClient.getCoverage(request);
        } catch (RuntimeException e) {
            // 显式失败（plan.md#1.5/2.6）：远程失败整体不可用，不伪造覆盖/缺口结论
            throw new RemoteServiceUnavailableException("course-service",
                    "课程服务覆盖快照获取失败（/internal/course-coverage）：" + e.getMessage());
        }
        if (snapshot == null) {
            throw new RemoteServiceUnavailableException("course-service",
                    "课程服务覆盖快照为空（/internal/course-coverage）");
        }
        if (!snapshot.getDataSufficient()) {
            // 数据不足（课程关联数据不足）：显式"无法形成完整匹配结论"，不伪造覆盖/缺口（REQ-27）
            return insufficient("无法形成完整匹配结论：课程技能知识点关联数据不足（REQ-27 数据不足）");
        }

        Set<String> coveredIds = new HashSet<String>();
        if (snapshot.getCoveredTagIds() != null) {
            coveredIds.addAll(snapshot.getCoveredTagIds());
        }
        CourseMatchingView view = new CourseMatchingView();
        for (CourseMatchingView.Item item : demandTags) {
            // 缺口（AC-35）= 筛选范围内岗位需求标签中未被课程技能知识点覆盖的标签；
            // 与"课程未覆盖标签"方向相反（plan.md#1.3），此处独立按需求侧判定
            if (coveredIds.contains(item.getStandardTagId())) {
                view.getCoveredTags().add(item);
            } else {
                view.getGapTags().add(item);
            }
        }
        view.setDataSufficient(true);
        view.setDataSufficiencyNote("");
        return view;
    }

    private static CourseMatchingView insufficient(String note) {
        CourseMatchingView view = new CourseMatchingView();
        view.setDataSufficient(false);
        view.setDataSufficiencyNote(note);
        return view;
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

    /** 归一化筛选：标准标签 ID 数字校验（400）、时间归一化为 [from 日 00:00, to 日+1 00:00) 字符串。 */
    private static AnalysisFilter normalize(AnalysisFilter filter) {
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
            normalized.setFrom(SQL_DATE_TIME.format(parseDateLoose(filter.getFrom()).toLocalDate().atStartOfDay()));
        }
        if (hasText(filter.getTo())) {
            normalized.setTo(SQL_DATE_TIME.format(
                    parseDateLoose(filter.getTo()).toLocalDate().plusDays(1).atStartOfDay()));
        }
        return normalized;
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
