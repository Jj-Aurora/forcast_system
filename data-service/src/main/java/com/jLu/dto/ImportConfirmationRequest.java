package com.jLu.dto;

// Implements: [REQ-05][REQ-07] tasks.md T406-⑤ — plan.md#3.3 POST /imports/{id}/confirmation 请求契约
// 字段=映射项、版本（plan.md#3.3"映射项、版本"列）；"版本"沿用 T074/T098 先例：接受但不做强版本校验（备注 tasks.md）。
// 前端契约：frontend/src/services/importClient.ts ConfirmImportInput {mappings, version}
import java.util.List;

public class ImportConfirmationRequest {

    /** 确认或修正后的最终映射项（ImportMappingItem；未映射表头可不出现在列表，AC-07 不静默忽略） */
    private List<ImportMappingItem> mappings;
    /** 版本（plan.md#3.3）：沿用 T074/T098 先例接受但不强校验 */
    private Integer version;

    public List<ImportMappingItem> getMappings() { return mappings; }
    public void setMappings(List<ImportMappingItem> mappings) { this.mappings = mappings; }

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
