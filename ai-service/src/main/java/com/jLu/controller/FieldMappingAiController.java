package com.jLu.controller;

// Implements: [REQ-05][REQ-08][AC-44] tasks.md T082 — plan.md#3.4 字段映射提示词契约
// 端点：POST /internal/ai/field-mappings（plan.md#3.4 内部 API 骨架，字段预映射同步任务）
// 提示词原文按 plan.md#3.4 契约固定，{dynamicJson} 以 databaseFields（数据库字段及注释）+ headers（上传文件表头）替换。
// AI 服务不保存业务数据、不提供默认标签（plan.md#2.1）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.FieldMappingItem;
import com.jLu.dto.FieldMappingRequest;
import com.jLu.service.ModelProviderAdapter;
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

    /** plan.md#3.4 字段映射提示词契约原文（databseFieldKey/databseFieldValue 拼写按原文）。 */
    private static final String PROMPT_TEMPLATE =
            "你是字段映射专家。\n"
            + "输入：{dynamicJson}\n"
            + "说明：\n"
            + "1. databaseFields：系统标准字段字典，key是标准编码，value是编码对应的中文名称。\n"
            + "2. headers：外部文件表头数组，需要对每一个表头做映射匹配。\n"
            + "\n"
            + "匹配规则：\n"
            + "1. 优先全文精确匹配表头中文和databaseFields里的value：\n"
            + "   - 匹配成功：matchType=\"完全匹配\"，level=\"100%\"，status=\"已映射\"\n"
            + "2. 无精确匹配时，使用语义相似度匹配：\n"
            + "   - 【强制约束】语义匹配只能从 databaseFields 存在的key中选择，禁止编造不存在的databseFieldKey；\n"
            + "   - 找到语义最接近的标准字段：matchType=\"AI 语义匹配\"，level输出0~100%之间合理置信百分比，status=\"已映射\"\n"
            + "3. 找不到任何可匹配的标准字段：\n"
            + "   - matchType=\"待确认\"，level=\"-\"，status=\"待映射\"\n"
            + "\n"
            + "输出强制要求：\n"
            + "- 只返回标准JSON数组，禁止任何解释、备注、markdown、额外文字；\n"
            + "- 数组内每个对象固定结构：\n"
            + "{\n"
            + "    \"mappingField\": \"外部表头\",\n"
            + "    \"databseFieldKey\": \"匹配到的标准编码\",\n"
            + "    \"databseFieldValue\": \"匹配编码对应的中文名称\",\n"
            + "    \"matchType\": \"\",\n"
            + "    \"level\": \"\",\n"
            + "    \"status\": \"\"\n"
            + "}\n"
            + "- 每个headers里的表头必须单独生成一条，顺序保持headers顺序；\n"
            + "- level是字符串类型，带百分号；无匹配时固定为\"-\"；\n"
            + "- databseFieldKey、databseFieldValue必须成对来自databaseFields，不能自行构造。";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderAdapter adapter;
    private final ModelResponseValidator validator = new ModelResponseValidator();

    public FieldMappingAiController(ModelProviderAdapter adapter) {
        this.adapter = adapter;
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
        String prompt = PROMPT_TEMPLATE.replace("{dynamicJson}", writeJson(dynamicJson));
        String rawResponse = adapter.complete(prompt);
        return validator.validateFieldMappings(rawResponse, request.getDatabaseFields(), request.getHeaders());
    }

    private static String writeJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("dynamicJson 序列化失败", ex);
        }
    }
}
