package com.jLu.controller;

// Implements: [REQ-24][AC-30][INV-11] tasks.md T136 — AI 建议生成能力
// 端点：POST /internal/ai/adjustment-suggestions（plan.md#3.4：基于调用方提供的快照生成建议；
//   请求含分析依据周期 analysisPeriod（必填，落 major_suggestion_batch.analysis_period）、目标课程体系（学年+版本号）、
//   建议范围（三类可多选）、补充说明；不直接查询业务数据库）。
// plan.md#2.1：AI 服务不保存建议成果、不缓存（调用方持久化），仅适配一个已配置供应商；
// 失败显式（供应商错误转换复用 ModelProviderAdapter，结构校验复用 ModelResponseValidator，plan.md#1.5）。
// 提示词：plan.md#3.4 专业调整建议生成提示词契约原文（用户裁决 2026-11-27），禁止改写；
// 运行期唯一来源 = Nacos 配置中心 ai.prompts.adjustmentSuggestion（tasks.md T150，plan.md#3.4 提示词存储），本地不留提示词全文默认值；
// {JSON} 占位符替换按契约装配 recommendedTypes/notes/jobs/courseSystem（结构即提示词输入说明）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.config.AiPromptProperties;
import com.jLu.dto.AdjustmentSuggestionItem;
import com.jLu.dto.AdjustmentSuggestionRequest;
import com.jLu.service.ModelProviderAdapter;
import com.jLu.service.support.ModelCallRetry;
import com.jLu.service.support.ModelResponseValidator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class AdjustmentSuggestionAiController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderAdapter adapter;
    private final AiPromptProperties prompts;
    private final ModelResponseValidator validator = new ModelResponseValidator();

    public AdjustmentSuggestionAiController(ModelProviderAdapter adapter, AiPromptProperties prompts) {
        this.adapter = adapter;
        this.prompts = prompts;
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
        dynamicJson.put("tagVocabulary", request.getTagVocabulary());
        String prompt = prompts.getAdjustmentSuggestion().replace("{JSON}", writeJson(dynamicJson));
        return ModelCallRetry.callWithRetry(adapter, prompt, "adjustment-suggestions",
                rawResponse -> validator.validateAdjustmentSuggestions(rawResponse, request));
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
