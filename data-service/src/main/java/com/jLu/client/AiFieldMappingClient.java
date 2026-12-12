package com.jLu.client;

// Implements: [REQ-05] tasks.md T068 — plan.md#3.4 AI 服务字段预映射客户端
// POST /internal/ai/field-mappings（同步任务，plan.md#2.3）；请求 {databaseFields, headers}，响应为六字段结构化数组
import com.jLu.dto.AiFieldMappingItem;
import com.jLu.dto.FieldMappingRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

@FeignClient(name = "ai-service", contextId = "aiFieldMappingClient", path = "/internal/ai", url = "${ai.service.url:http://localhost:8083}")
public interface AiFieldMappingClient {

    /**
     * 字段预映射（同步）：{标准系统字段词表, 上传文件表头} → AI 六字段结构化响应（plan.md#3.4）。
     * 失败由调用方按 AC-44 保存诊断并回退人工全量映射，不得静默吞错。
     */
    @PostMapping("/field-mappings")
    List<AiFieldMappingItem> preMapFieldMappings(@RequestBody FieldMappingRequest request);
}
