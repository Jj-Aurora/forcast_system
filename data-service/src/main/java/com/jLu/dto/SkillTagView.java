package com.jLu.dto;

// Implements: [REQ-19][AC-25] tasks.md T120 — 标准技能标签视图（ID/时间戳 String 序列化，contracts 口径）
// status：ACTIVE/DISABLED（INV-18 合并后停用）；version=乐观版本令牌（版本不匹配 → 409 防覆盖）。
/** 标准技能标签视图。 */
public class SkillTagView {

    /** 标签 ID（字符串序列化） */
    private String id;
    private String tagName;
    private String categoryName;
    /** ACTIVE | DISABLED */
    private String status;
    /** 乐观版本令牌（内容指纹，随标签资料变化） */
    private String version;
    private String createdAt;
    private String updatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getTagName() { return tagName; }
    public void setTagName(String tagName) { this.tagName = tagName; }

    public String getCategoryName() { return categoryName; }
    public void setCategoryName(String categoryName) { this.categoryName = categoryName; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
