package com.jLu.dto;

// Implements: [REQ-19][AC-25] tasks.md T119/T120 — plan.md#3.3 标准技能标签维护请求（标签资料、版本）
// 五类固定分类名（AI 工程、基础架构与云服务、数据工程、测试与质量、安全合规与其他）；
// version=乐观版本令牌（版本不匹配 → 409 防覆盖，plan.md#3.3）。
/** 标准技能标签新增/修改请求。 */
public class SkillTagSaveRequest {

    private String tagName;
    private String categoryName;
    /** 乐观版本令牌（修改必填；新增忽略）。 */
    private String version;

    public String getTagName() { return tagName; }
    public void setTagName(String tagName) { this.tagName = tagName; }

    public String getCategoryName() { return categoryName; }
    public void setCategoryName(String categoryName) { this.categoryName = categoryName; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
}
