package com.jLu.dto;

// Implements: [REQ-05][AC-44] tasks.md T068 — plan.md#3.4 字段映射提示词契约（请求信封）
// POST /internal/ai/field-mappings 请求体：{databaseFields, headers}
// databaseFields=标准系统字段词表（key=标准编码、value=中文名称，取值域=来源字段映射规范），
// headers=外部文件表头数组；响应六字段契约为 ai-service 侧 FieldMappingItem（"databse" 拼写为契约原文，勿改）
import java.util.List;
import java.util.Map;

public class FieldMappingRequest {

    private Map<String, String> databaseFields;
    private List<String> headers;

    public FieldMappingRequest() {
    }

    public FieldMappingRequest(Map<String, String> databaseFields, List<String> headers) {
        this.databaseFields = databaseFields;
        this.headers = headers;
    }

    public Map<String, String> getDatabaseFields() { return databaseFields; }
    public void setDatabaseFields(Map<String, String> databaseFields) { this.databaseFields = databaseFields; }

    public List<String> getHeaders() { return headers; }
    public void setHeaders(List<String> headers) { this.headers = headers; }
}
