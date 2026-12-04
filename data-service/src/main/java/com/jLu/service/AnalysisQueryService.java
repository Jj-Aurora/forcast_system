package com.jLu.service;

// Implements: [REQ-09][AC-11][INV-01] tasks.md T116 — 多维查询聚合服务
// spec.md#REQ-09/AC-11：查询结果符合筛选条件且不包含重复记录；报告数据取自以往全部导入数据汇总、
// 可按条件收窄。聚合在 SQL 层完成（AnalysisQueryMapper），禁止 10 万行载入 JVM（plan.md#4.4）；
// Mapper 只聚合，校验/归一化/口径出数在本服务（plan.md#2.2，INV-13 前端不重算）。
// 响应形状（自裁，plan.md 未细化）：{dimension, items:[{key,count}], totalCount}；
// dimension=jobName|city|company|standardTag，items 按 count 降序（次级 key 升序稳定），
// totalCount=命中记录总数；standardTag 维 key=标准技能标签名称（自裁）。
// 期间语义（已定口径裁决）：from 含、to 不含（服务层归一化 [起始日 00:00, 结束日+1 天)）；
// 无时间范围=全部历史；缺发布时间记录不进期间统计但可进其他适用统计（AC-16）。
import com.fasterxml.jackson.core.type.TypeReference;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.AnalysisQueryRequest;
import com.jLu.dto.AnalysisQueryView;
import com.jLu.mapper.AnalysisQueryMapper;
import com.jLu.mapper.FormalRecordQueryMapper;
import com.jLu.service.support.QueryResultCache;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 多维查询用例服务（组合筛选聚合视图，plan.md#4.4 查询性能）。 */
@Service
public class AnalysisQueryService {

    /** 支持的分组维度（自裁）。 */
    private static final List<String> DIMENSIONS = Arrays.asList("jobName", "city", "company", "standardTag");

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AnalysisQueryMapper analysisQueryMapper;
    private final FormalRecordQueryMapper formalRecordQueryMapper;
    private final QueryResultCache queryResultCache;

    public AnalysisQueryService(AnalysisQueryMapper analysisQueryMapper,
                                FormalRecordQueryMapper formalRecordQueryMapper,
                                QueryResultCache queryResultCache) {
        this.analysisQueryMapper = analysisQueryMapper;
        this.formalRecordQueryMapper = formalRecordQueryMapper;
        this.queryResultCache = queryResultCache;
    }

    /** 组装多维查询聚合视图（AC-11：符合筛选条件、不含重复记录；INV-01 由 SQL 片段施加）。命中查询结果缓存时与回源逐字段一致（T147）。 */
    public AnalysisQueryView buildQuery(AnalysisQueryRequest request) {
        return queryResultCache.getOrCompute("analysis", request,
                new TypeReference<AnalysisQueryView>() {}, () -> computeQuery(request));
    }

    private AnalysisQueryView computeQuery(AnalysisQueryRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空（dimension 必填）");
        }
        String dimension = request.getDimension();
        if (dimension == null || !DIMENSIONS.contains(dimension)) {
            throw new IllegalArgumentException(
                    "dimension 仅支持 jobName/city/company/standardTag：" + dimension);
        }
        AnalysisFilter current = normalize(request.getFilter());
        AnalysisQueryView view = new AnalysisQueryView();
        view.setDimension(dimension);
        List<AnalysisQueryView.Item> items = new ArrayList<AnalysisQueryView.Item>();
        for (Map<String, Object> row : analysisQueryMapper.aggregateBy(current, dimension)) {
            AnalysisQueryView.Item item = new AnalysisQueryView.Item();
            item.setKey(String.valueOf(row.get("item_key")));
            item.setCount(((Number) row.get("cnt")).longValue());
            items.add(item);
        }
        view.setItems(items);
        view.setTotalCount(formalRecordQueryMapper.countFormal(current));
        return view;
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

    private static boolean hasText(String value) {
        return value != null && !value.isEmpty();
    }

    private static LocalDateTime parseDateLoose(String value) {
        try {
            return java.time.LocalDate.parse(value).atStartOfDay();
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
