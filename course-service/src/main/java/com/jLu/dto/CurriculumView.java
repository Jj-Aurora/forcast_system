package com.jLu.dto;

// Implements: [REQ-21] tasks.md T130 — 课程体系视图（plan.md#3.3 GET /curricula）
// db-design.md#ENTITY-19：专业名称、学年、版本号、备注；ID/时间戳 String 序列化（contracts 口径）。
public class CurriculumView {

    private String id;
    private String majorName;
    private String academicYear;
    private String versionNo;
    private String remark;
    private String createdAt;
    private String updatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getMajorName() { return majorName; }
    public void setMajorName(String majorName) { this.majorName = majorName; }

    public String getAcademicYear() { return academicYear; }
    public void setAcademicYear(String academicYear) { this.academicYear = academicYear; }

    public String getVersionNo() { return versionNo; }
    public void setVersionNo(String versionNo) { this.versionNo = versionNo; }

    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
