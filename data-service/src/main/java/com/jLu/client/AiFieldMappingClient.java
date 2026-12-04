package com.jLu.client;

// Implements: [REQ-05] tasks.md T068 — plan.md#3.4 AI 服务字段预映射客户端
// POST /internal/ai/field-mappings（同步任务，plan.md#2.3）；响应为六字段结构化数组
import com.jLu.dto.AiFieldMappingItem;

import java.util.List;

public interface AiFieldMappingClient {

    /**
     * 字段预映射（同步）：上传文件表头 → AI 六字段结构化响应（plan.md#3.4）。
     * 失败由调用方按 AC-44 保存诊断并回退人工全量映射，不得静默吞错。
     */
    List<AiFieldMappingItem> preMapFieldMappings(List<String> sourceHeaders);
}
