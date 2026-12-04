package com.jLu.controller;

// Implements: [REQ-24][AC-30][INV-11] tasks.md T136 — AI 建议生成能力
// 端点：POST /internal/ai/adjustment-suggestions（plan.md#3.4：基于调用方提供的快照生成建议；
//   请求含分析依据周期 analysisPeriod（必填，落 major_suggestion_batch.analysis_period）、目标课程体系（学年+版本号）、
//   建议范围（三类可多选）、补充说明；不直接查询业务数据库）。
// plan.md#2.1：AI 服务不保存建议成果、不缓存（调用方持久化），仅适配一个已配置供应商；
// 失败显式（供应商错误转换复用 ModelProviderAdapter，结构校验复用 ModelResponseValidator，plan.md#1.5）。
// 提示词：plan.md#3.4 专业调整建议生成提示词契约原文（用户裁决 2026-11-27），禁止改写；
// {JSON} 占位符替换按契约装配 recommendedTypes/notes/jobs/courseSystem（结构即提示词输入说明）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.AdjustmentSuggestionItem;
import com.jLu.dto.AdjustmentSuggestionRequest;
import com.jLu.service.ModelProviderAdapter;
import com.jLu.service.support.ModelResponseValidator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class AdjustmentSuggestionAiController {

    /** plan.md#3.4 专业调整建议生成提示词契约原文（{JSON} 为数据占位符，契约"占位符替换"条目）。 */
    private static final String ADJUSTMENT_SUGGESTION_PROMPT =
            "你是职业教育课程体系分析师。\n"
            + "输入包含一段JSON数据，JSON内包含：\n"
            + "1. recommendedTypes：本次分析需要产出建议的范围，可选值：专业方向、课程内容、知识技能点；\n"
            + "2. notes：附加补充说明，有值则分析时必须参考；\n"
            + "3. jobs：外部招聘岗位数据集，jobId岗位编码、jobName岗位名称、jd岗位详情、skills岗位映射的标准技能标签；\n"
            + "4. courseSystem：本校现有课程体系，courseSystemId体系编码、majorName专业名称、remark专业备注；"
            + "courses课程列表，每门课包含courseId、courseName、outline课程大纲、positioning课程定位；"
            + "skillPoints课程技能点，spId、spName技能点名、goal能力目标、skills技能标签。\n"
            + "\n"
            + "分析规则严格遵守：\n"
            + "1. 如果 recommendedTypes 包含【专业方向】：\n"
            + "   分析对象：courseSystem所属专业方向。\n"
            + "   输出建议类型：新增/调整/合并/裁撤专业方向；\n"
            + "   调整依据必须包含：对应岗位数量、岗位增长占比、岗位增速、现有课程体系对目标岗位的技能覆盖率；\n"
            + "2. 如果 recommendedTypes 包含【课程内容】：\n"
            + "   分析对象：courseSystem.courses 单门课程；\n"
            + "   优先匹配 jobs.skills 和 skillPoints.skills；\n"
            + "   输出建议类型：新增课程、删减课程、调整课程大纲/定位；\n"
            + "   调整依据必须包含：课程内容陈旧度、岗位技能匹配缺口；\n"
            + "3. 如果 recommendedTypes 包含【知识技能点】：\n"
            + "   分析对象：courseSystem.courses.skillPoints；\n"
            + "   优先匹配 jobs.skills 和 skillPoints.skills；\n"
            + "   输出建议类型：新增技能点、修改技能点能力目标、移除过时技能点；\n"
            + "   调整依据必须包含：建议新增/修改/移除的技能点清单、岗位技能缺口；\n"
            + "\n"
            + "输出格式强制为JSON数组，不输出任何多余解释、前言、markdown、注释，只返回JSON：\n"
            + "数组内每一项结构：\n"
            + "{\n"
            + "    \"recommendedType\": \"专业方向 / 课程内容 / 知识技能点\",\n"
            + "    \"level\": \"高优先级 / 中优先级 / 低优先级\",\n"
            + "    \"title\": \"建议简短标题\",\n"
            + "    \"desc\": \"详细建议描述，写清楚做什么、落地方式\",\n"
            + "    \"accordingTo\": [\n"
            + "        \"依据1\",\n"
            + "        \"依据2\"\n"
            + "    ]\n"
            + "}\n"
            + "\n"
            + "优先级判定规则：\n"
            + "高优先级：岗位缺口大、当前课程完全缺失核心技能，直接影响学生就业匹配；\n"
            + "中优先级：部分技能匹配不足，课程存在内容滞后，需要迭代优化；\n"
            + "低优先级：属于加分技能、小众岗位需求，可选增补，不强制改造。\n"
            + "{JSON}";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderAdapter adapter;
    private final ModelResponseValidator validator = new ModelResponseValidator();

    public AdjustmentSuggestionAiController(ModelProviderAdapter adapter) {
        this.adapter = adapter;
    }

    /**
     * 专业调整建议生成（plan.md#3.4）：仅基于调用方快照组装 {JSON} 调用模型，
     * 结构化响应校验并按落库翻译表输出（不保存建议成果，plan.md#2.1）。
     *
     * @throws IllegalArgumentException 请求结构校验失败（analysis_period 必填等）
     */
    @PostMapping("/internal/ai/adjustment-suggestions")
    public List<AdjustmentSuggestionItem> generate(@RequestBody AdjustmentSuggestionRequest request) {
        validateRequest(request);
        Map<String, Object> dynamicJson = new LinkedHashMap<String, Object>();
        dynamicJson.put("recommendedTypes", request.getRecommendedTypes());
        dynamicJson.put("notes", request.getNotes());
        dynamicJson.put("jobs", request.getJobs());
        dynamicJson.put("courseSystem", request.getCourseSystem());
        String prompt = ADJUSTMENT_SUGGESTION_PROMPT.replace("{JSON}", writeJson(dynamicJson));
        String rawResponse = adapter.complete(prompt);
        return validator.validateAdjustmentSuggestions(rawResponse, request.getRecommendedTypes());
    }

    /** 请求结构校验（Fail-Fast，plan.md#3.6）：analysis_period 必填、目标课程体系（学年+版本号）、建议范围、快照必带。 */
    private static void validateRequest(AdjustmentSuggestionRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求结构校验失败：请求体必填（plan.md#3.4 专业调整建议生成提示词契约）");
        }
        if (!hasText(request.getAnalysisPeriod())) {
            throw new IllegalArgumentException(
                    "请求结构校验失败：analysisPeriod 为必填（plan.md#3.4，落 major_suggestion_batch.analysis_period）");
        }
        if (!hasText(request.getAcademicYear())) {
            throw new IllegalArgumentException(
                    "请求结构校验失败：academicYear 为必填（目标课程体系学年，plan.md#3.4）");
        }
        if (!hasText(request.getVersionNo())) {
            throw new IllegalArgumentException(
                    "请求结构校验失败：versionNo 为必填（目标课程体系版本号，plan.md#3.4）");
        }
        if (request.getRecommendedTypes() == null || request.getRecommendedTypes().isEmpty()) {
            throw new IllegalArgumentException(
                    "请求结构校验失败：recommendedTypes 为必填（专业方向/课程内容/知识技能点，可多选，plan.md#3.4）");
        }
        for (String recommendedType : request.getRecommendedTypes()) {
            if (!ModelResponseValidator.RECOMMENDED_TYPE_TO_DB_CODE.containsKey(recommendedType)) {
                throw new IllegalArgumentException(
                        "请求结构校验失败：recommendedTypes 越界词表（专业方向/课程内容/知识技能点）：" + recommendedType);
            }
        }
        if (request.getJobs() == null) {
            throw new IllegalArgumentException(
                    "请求结构校验失败：jobs 为必填（仅基于调用方快照，plan.md#2.1）");
        }
        if (request.getCourseSystem() == null) {
            throw new IllegalArgumentException(
                    "请求结构校验失败：courseSystem 为必填（仅基于调用方快照，plan.md#2.1）");
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String writeJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON 序列化失败", ex);
        }
    }
}
