package com.jLu.dto;

// Implements: [REQ-21][AC-27] tasks.md T130 — 课程体系新建请求（plan.md#3.3 POST /curricula）
// spec.md#REQ-21：课程体系含专业名称、学年、版本号、备注；前三者必填（db-design.md#ENTITY-19 NOT NULL）。
public class CurriculumSaveRequest {

    private String majorName;
    private String academicYear;
    private String versionNo;
    private String remark;

    public String getMajorName() { return majorName; }
    public void setMajorName(String majorName) { this.majorName = majorName; }

    public String getAcademicYear() { return academicYear; }
    public void setAcademicYear(String academicYear) { this.academicYear = academicYear; }

    public String getVersionNo() { return versionNo; }
    public void setVersionNo(String versionNo) { this.versionNo = versionNo; }

    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }
}
