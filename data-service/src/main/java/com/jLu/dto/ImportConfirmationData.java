package com.jLu.dto;

// Implements: [REQ-05][AC-07][AC-44] tasks.md T069 — plan.md#3.5 ImportConfirmationData 契约
// （sourceHeaders、firstRow、rawRecordCount、mappings、diagnostic）
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ImportConfirmationData {

    private List<String> sourceHeaders = new ArrayList<>();
    private Map<String, String> firstRow = new LinkedHashMap<>();
    private int rawRecordCount;
    private List<ImportMappingItem> mappings = new ArrayList<>();
    private String diagnostic;

    public List<String> getSourceHeaders() { return sourceHeaders; }
    public void setSourceHeaders(List<String> sourceHeaders) { this.sourceHeaders = sourceHeaders; }

    public Map<String, String> getFirstRow() { return firstRow; }
    public void setFirstRow(Map<String, String> firstRow) { this.firstRow = firstRow; }

    public int getRawRecordCount() { return rawRecordCount; }
    public void setRawRecordCount(int rawRecordCount) { this.rawRecordCount = rawRecordCount; }

    public List<ImportMappingItem> getMappings() { return mappings; }
    public void setMappings(List<ImportMappingItem> mappings) { this.mappings = mappings; }

    public String getDiagnostic() { return diagnostic; }
    public void setDiagnostic(String diagnostic) { this.diagnostic = diagnostic; }
}
