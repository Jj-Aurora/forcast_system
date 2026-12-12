package com.jLu.dto;

// Implements: [REQ-21][AC-27] tasks.md T130 — 课程模块视图（plan.md#3.3 POST /courses/{id}/modules 保存即生效响应）
// db-design.md#ENTITY-21：所属课程、模块名、排序号、新增标记；ID/时间戳 String 序列化（contracts 口径）。
/**
 * 课程模块视图（保存即生效后返回的实体视图）。
 *
 * @author jLU
 * @date 2026-12-11
 */
public class CourseModuleView {

    private String id;
    private String courseId;
    private String moduleName;
    private Integer sortNo;
    private boolean isNew;
    private String createdAt;
    private String updatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getCourseId() { return courseId; }
    public void setCourseId(String courseId) { this.courseId = courseId; }

    public String getModuleName() { return moduleName; }
    public void setModuleName(String moduleName) { this.moduleName = moduleName; }

    public Integer getSortNo() { return sortNo; }
    public void setSortNo(Integer sortNo) { this.sortNo = sortNo; }

    public boolean getIsNew() { return isNew; }
    public void setIsNew(boolean isNew) { this.isNew = isNew; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
