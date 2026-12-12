package com.jLu.controller;

// Implements: [REQ-05][REQ-08][AC-44] tasks.md T082 — plan.md#3.4 字段映射提示词契约
// 端点：POST /internal/ai/field-mappings（plan.md#3.4 内部 API 骨架，字段预映射同步任务）
// 提示词原文见 plan.md#3.4 契约，运行期唯一来源 = Nacos 配置中心 ai.prompts.fieldMapping（tasks.md T150，plan.md#3.4 提示词存储），
// 本地不留提示词全文默认值；{dynamicJson} 以 databaseFields（数据库字段及注释）+ headers（上传文件表头）替换。
// AI 服务不保存业务数据、不提供默认标签（plan.md#2.1）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.config.AiPromptProperties;
import com.jLu.dto.FieldMappingItem;
import com.jLu.dto.FieldMappingRequest;
import com.jLu.service.ModelProviderAdapter;
import com.jLu.service.support.ModelCallRetry;
import com.jLu.service.support.ModelResponseValidator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class FieldMappingAiController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderAdapter adapter;
    private final AiPromptProperties prompts;
    private final ModelResponseValidator validator = new ModelResponseValidator();

    public FieldMappingAiController(ModelProviderAdapter adapter, AiPromptProperties prompts) {
        this.adapter = adapter;
        this.prompts = prompts;
    }

    /** 字段预映射：组装 {dynamicJson} 调用模型并做结构化响应校验（plan.md#3.4）。 */
    @PostMapping("/internal/ai/field-mappings")
    public List<FieldMappingItem> mapFields(@Valid @RequestBody FieldMappingRequest request) {
        if (request == null || request.getDatabaseFields() == null || request.getHeaders() == null) {
            throw new IllegalArgumentException("databaseFields 与 headers 为必填（plan.md#3.4 字段映射提示词契约）");
        }
        Map<String, Object> dynamicJson = new LinkedHashMap<String, Object>();
        dynamicJson.put("databaseFields", request.getDatabaseFields());
        dynamicJson.put("headers", request.getHeaders());
        String prompt = prompts.getFieldMapping().replace("{dynamicJson}", writeJson(dynamicJson));
        return ModelCallRetry.callWithRetry(adapter, prompt, "field-mappings",
                rawResponse -> validator.validateFieldMappings(rawResponse, request.getDatabaseFields(), request.getHeaders()));
    }

    private static String writeJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("dynamicJson 序列化失败", ex);
        }
    }
}
