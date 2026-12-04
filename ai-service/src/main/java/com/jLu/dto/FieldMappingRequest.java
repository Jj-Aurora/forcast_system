package com.jLu.dto;

// Implements: [REQ-05][AC-44] tasks.md T082 — plan.md#3.4 字段映射提示词契约
// 字段预映射请求：databaseFields=系统标准字段字典（key=标准编码、value=编码对应的中文名称）、headers=外部文件表头数组。
import java.util.List;
import java.util.Map;
import javax.validation.constraints.NotNull;

public class FieldMappingRequest {

    @NotNull
    private Map<String, String> databaseFields;
    @NotNull
    private List<String> headers;

    public Map<String, String> getDatabaseFields() {
        return databaseFields;
    }

    public void setDatabaseFields(Map<String, String> databaseFields) {
        this.databaseFields = databaseFields;
    }

    public List<String> getHeaders() {
        return headers;
    }

    public void setHeaders(List<String> headers) {
        this.headers = headers;
    }
}
