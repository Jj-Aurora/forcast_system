package com.jLu.dto;

// Implements: [REQ-21][AC-34] tasks.md T130 — 课程视图（plan.md#3.3 GET /curricula/{id}/courses、GET /courses/{id}）
// db-design.md#ENTITY-20：名称、编码、目录、学期、学分、学时、负责人、目标（objective，课程定位与能力目标）、
// 大纲（syllabus，与目标分列不合并）、新增标记 is_new（AC-34）；
// version=行内容指纹版本令牌（自裁，ENTITY-20 无 version 列，plan.md#3.3 409 防覆盖）；ID/时间戳 String 序列化。
public class CourseView {

    private String id;
    private String curriculumId;
    private String courseName;
    private String courseCode;
    private String catalog;
    private String semester;
    private String credit;
    private Integer hours;
    private String ownerUserId;
    private String objective;
    private String syllabus;
    private boolean isNew;
    private String version;
    private String createdAt;
    private String updatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getCurriculumId() { return curriculumId; }
    public void setCurriculumId(String curriculumId) { this.curriculumId = curriculumId; }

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

    public boolean getIsNew() { return isNew; }
    public void setIsNew(boolean isNew) { this.isNew = isNew; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
