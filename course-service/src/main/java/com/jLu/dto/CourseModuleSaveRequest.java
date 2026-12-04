package com.jLu.dto;

// Implements: [REQ-21][AC-27] tasks.md T130 — 课程模块新建请求（plan.md#3.3 POST /courses/{id}/modules）
// spec.md#REQ-21/AC-27：课程模块位于课程内，用于分组技能知识点；模块名必填（db-design.md#ENTITY-21）。
public class CourseModuleSaveRequest {

    private String moduleName;
    private Integer sortNo;

    public String getModuleName() { return moduleName; }
    public void setModuleName(String moduleName) { this.moduleName = moduleName; }

    public Integer getSortNo() { return sortNo; }
    public void setSortNo(Integer sortNo) { this.sortNo = sortNo; }
}
