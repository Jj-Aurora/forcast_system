package com.jLu.controller;

// Implements: [REQ-18][REQ-19] tasks.md T084 — plan.md#3.4 技能抽取提示词契约、标签映射提示词契约
// 端点：POST /internal/ai/skill-extractions（技能抽取）、POST /internal/ai/tag-mappings（标准标签映射）
// 提示词原文见 plan.md#3.4 契约，运行期唯一来源 = Nacos 配置中心 ai.prompts.skillExtraction / ai.prompts.tagMapping
// （tasks.md T150，plan.md#3.4 提示词存储），本地不留提示词全文默认值：
// 技能抽取 {dynamicJson} 以元素 {id, jobName, jd} 数组替换；
// 标签映射 {dynamicJson} 以 {standardTags 标准标签字典, rawTags 原始标签数组} 替换。
// AI 服务不保存业务数据、不提供默认标签（plan.md#2.1）；网络失败不得默认其他标签（plan.md#1.5）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.config.AiPromptProperties;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.RawTagInput;
import com.jLu.dto.SkillExtractionItem;
import com.jLu.dto.SkillExtractionRequest;
import com.jLu.dto.TagMappingItem;
import com.jLu.dto.TagMappingRequest;
import com.jLu.service.ModelProviderAdapter;
import com.jLu.service.support.ModelCallRetry;
import com.jLu.service.support.ModelResponseValidator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class SkillTagAiController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderAdapter adapter;
    private final AiPromptProperties prompts;
    private final ModelResponseValidator validator = new ModelResponseValidator();

    public SkillTagAiController(ModelProviderAdapter adapter, AiPromptProperties prompts) {
        this.adapter = adapter;
        this.prompts = prompts;
    }

    /** 技能抽取：组装 {dynamicJson}（元素 {id, jobName, jd}）调用模型并做结构化响应校验（plan.md#3.4）。 */
    @PostMapping("/internal/ai/skill-extractions")
    public List<SkillExtractionItem> extractSkills(@Valid @RequestBody SkillExtractionRequest request) {
        if (request == null || request.getJobs() == null || request.getJobs().isEmpty()) {
            throw new IllegalArgumentException("jobs 为必填（plan.md#3.4 技能抽取提示词契约）");
        }
        List<Map<String, Object>> dynamicJobs = new ArrayList<Map<String, Object>>();
        for (AiJobInput job : request.getJobs()) {
            if (job == null || job.getId() == null || job.getJobName() == null || job.getJd() == null) {
                throw new IllegalArgumentException("岗位 id/jobName/jd 为必填（plan.md#3.4 技能抽取提示词契约）");
            }
            Map<String, Object> element = new LinkedHashMap<String, Object>();
            element.put("id", job.getId());
            element.put("jobName", job.getJobName());
            element.put("jd", job.getJd());
            dynamicJobs.add(element);
        }
        String prompt = prompts.getSkillExtraction().replace("{dynamicJson}", writeJson(dynamicJobs));
        return ModelCallRetry.callWithRetry(adapter, prompt, "skill-extractions",
                rawResponse -> validator.validateSkillExtractions(rawResponse, request.getJobs()));
    }

    /** 标准标签映射：组装 {dynamicJson}（standardTags 字典 + rawTags 数组）调用模型并做结构化响应校验（plan.md#3.4）。 */
    @PostMapping("/internal/ai/tag-mappings")
    public List<TagMappingItem> mapTags(@Valid @RequestBody TagMappingRequest request) {
        if (request == null || request.getStandardTags() == null || request.getRawTags() == null
                || request.getRawTags().isEmpty()) {
            throw new IllegalArgumentException("standardTags 与 rawTags 为必填（plan.md#3.4 标签映射提示词契约）");
        }
        List<Map<String, Object>> dynamicRawTags = new ArrayList<Map<String, Object>>();
        for (RawTagInput rawTag : request.getRawTags()) {
            if (rawTag == null || rawTag.getId() == null || rawTag.getTagText() == null) {
                throw new IllegalArgumentException("原始标签 id/tagText 为必填（plan.md#3.4 标签映射提示词契约）");
            }
            Map<String, Object> element = new LinkedHashMap<String, Object>();
            element.put("id", rawTag.getId());
            element.put("tagText", rawTag.getTagText());
            dynamicRawTags.add(element);
        }
        Map<String, Object> dynamicJson = new LinkedHashMap<String, Object>();
        dynamicJson.put("standardTags", request.getStandardTags());
        dynamicJson.put("rawTags", dynamicRawTags);
        String prompt = prompts.getTagMapping().replace("{dynamicJson}", writeJson(dynamicJson));
        return ModelCallRetry.callWithRetry(adapter, prompt, "tag-mappings",
                rawResponse -> validator.validateTagMappings(rawResponse, request.getStandardTags(), request.getRawTags()));
    }

    private static String writeJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("dynamicJson 序列化失败", ex);
        }
    }
}
