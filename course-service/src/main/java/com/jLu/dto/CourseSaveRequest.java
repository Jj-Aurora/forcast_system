package com.jLu.dto;

// Implements: [REQ-21][AC-27] tasks.md T130 — 课程新建/修改请求（plan.md#3.3 POST /curricula/{id}/courses、
// PUT /courses/{id}：课程资料、版本）。
// spec.md#REQ-21：课程含名称、编码、目录、学期、学分、学时、负责人、目标、大纲；
// objective（课程定位与能力目标）与 syllabus（课程大纲）分列两字段不合并（db-design.md#ENTITY-20）；
// 必填=课程名称、课程编码（ENTITY-20 NOT NULL）；version 为版本令牌（PUT 时必填）。
public class CourseSaveRequest {

    private String courseName;
    private String courseCode;
    private String catalog;
    private String semester;
    private String credit;
    private Integer hours;
    private String ownerUserId;
    private String objective;
    private String syllabus;
    private String version;

    public String getCourseName() { return courseName; }
    public void setCourseName(String courseName) { this.courseName = courseName; }

    public String getCourseCode() { return courseCode; }
    public void setCourseCode(String courseCode) { this.courseCode = courseCode; }

    public String getCatalog() { return catalog; }
    public void setCatalog(String catalog) { this.catalog = catalog; }

    public String getSemester() { return semester; }
    public void setSemester(String semester) { this.semester = semester; }

    public String getCredit() { return credit; }
    public void setCredit(String credit) { this.credit = credit; }

    public Integer getHours() { return hours; }
    public void setHours(Integer hours) { this.hours = hours; }

    public String getOwnerUserId() { return ownerUserId; }
    public void setOwnerUserId(String ownerUserId) { this.ownerUserId = ownerUserId; }

    public String getObjective() { return objective; }
    public void setObjective(String objective) { this.objective = objective; }

    public String getSyllabus() { return syllabus; }
    public void setSyllabus(String syllabus) { this.syllabus = syllabus; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
}
