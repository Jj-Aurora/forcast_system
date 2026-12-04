package com.jLu.dto;

// Implements: [REQ-24][INV-11] tasks.md T136 — plan.md#3.4 /internal/ai/adjustment-suggestions 请求
// 请求含分析依据周期 analysisPeriod（必填，落 major_suggestion_batch.analysis_period）、
// 目标课程体系（学年+版本号）、建议范围（专业方向/课程内容/知识技能点，可多选）、补充说明，
// 以及调用方数据快照（jobs/courseSystem，AI 服务仅基于调用方快照、不直查业务数据库，plan.md#2.1）。
// 快照元素命名严格对齐 plan.md#3.4 提示词输入说明（jobId/jobName/jd/skills、courseSystemId/majorName/remark、
// courseId/courseName/outline/positioning、spId/spName/goal/skills）。
import java.util.List;

/** 专业调整建议生成请求（plan.md#3.4 内部 API）。 */
public class AdjustmentSuggestionRequest {

    /** 岗位数据集元素（提示词输入：jobId 岗位编码、jobName 岗位名称、jd 岗位详情、skills 标准技能标签）。 */
    public static class Job {
        private String jobId;
        private String jobName;
        private String jd;
        private List<String> skills;

        public String getJobId() { return jobId; }
        public void setJobId(String jobId) { this.jobId = jobId; }

        public String getJobName() { return jobName; }
        public void setJobName(String jobName) { this.jobName = jobName; }

        public String getJd() { return jd; }
        public void setJd(String jd) { this.jd = jd; }

        public List<String> getSkills() { return skills; }
        public void setSkills(List<String> skills) { this.skills = skills; }
    }

    /** 技能知识点元素（spId/spName 技能点名、goal 能力目标、skills 技能标签）。 */
    public static class SkillPoint {
        private String spId;
        private String spName;
        private String goal;
        private List<String> skills;

        public String getSpId() { return spId; }
        public void setSpId(String spId) { this.spId = spId; }

        public String getSpName() { return spName; }
        public void setSpName(String spName) { this.spName = spName; }

        public String getGoal() { return goal; }
        public void setGoal(String goal) { this.goal = goal; }

        public List<String> getSkills() { return skills; }
        public void setSkills(List<String> skills) { this.skills = skills; }
    }

    /** 课程元素（courseId/courseName/outline 课程大纲、positioning 课程定位、skillPoints）。 */
    public static class Course {
        private String courseId;
        private String courseName;
        private String outline;
        private String positioning;
        private List<SkillPoint> skillPoints;

        public String getCourseId() { return courseId; }
        public void setCourseId(String courseId) { this.courseId = courseId; }

        public String getCourseName() { return courseName; }
        public void setCourseName(String courseName) { this.courseName = courseName; }

        public String getOutline() { return outline; }
        public void setOutline(String outline) { this.outline = outline; }

        public String getPositioning() { return positioning; }
        public void setPositioning(String positioning) { this.positioning = positioning; }

        public List<SkillPoint> getSkillPoints() { return skillPoints; }
        public void setSkillPoints(List<SkillPoint> skillPoints) { this.skillPoints = skillPoints; }
    }

    /** 课程体系元素（courseSystemId 体系编码、majorName 专业名称、remark 专业备注、courses 课程列表）。 */
    public static class CourseSystem {
        private String courseSystemId;
        private String majorName;
        private String remark;
        private List<Course> courses;

        public String getCourseSystemId() { return courseSystemId; }
        public void setCourseSystemId(String courseSystemId) { this.courseSystemId = courseSystemId; }

        public String getMajorName() { return majorName; }
        public void setMajorName(String majorName) { this.majorName = majorName; }

        public String getRemark() { return remark; }
        public void setRemark(String remark) { this.remark = remark; }

        public List<Course> getCourses() { return courses; }
        public void setCourses(List<Course> courses) { this.courses = courses; }
    }

    /** 分析依据周期（必填，如 "2026 Q1-Q2"，可多个季度合并分析；落 major_suggestion_batch.analysis_period）。 */
    private String analysisPeriod;
    /** 目标课程体系：学年。 */
    private String academicYear;
    /** 目标课程体系：版本号。 */
    private String versionNo;
    /** 建议范围（专业方向/课程内容/知识技能点，可多选）。 */
    private List<String> recommendedTypes;
    /** 补充说明（有值则分析时必须参考）。 */
    private String notes;
    /** 调用方快照：外部招聘岗位数据集。 */
    private List<Job> jobs;
    /** 调用方快照：本校现有课程体系（含课程与技能知识点）。 */
    private CourseSystem courseSystem;

    public String getAnalysisPeriod() { return analysisPeriod; }
    public void setAnalysisPeriod(String analysisPeriod) { this.analysisPeriod = analysisPeriod; }

    public String getAcademicYear() { return academicYear; }
    public void setAcademicYear(String academicYear) { this.academicYear = academicYear; }

    public String getVersionNo() { return versionNo; }
    public void setVersionNo(String versionNo) { this.versionNo = versionNo; }

    public List<String> getRecommendedTypes() { return recommendedTypes; }
    public void setRecommendedTypes(List<String> recommendedTypes) { this.recommendedTypes = recommendedTypes; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public List<Job> getJobs() { return jobs; }
    public void setJobs(List<Job> jobs) { this.jobs = jobs; }

    public CourseSystem getCourseSystem() { return courseSystem; }
    public void setCourseSystem(CourseSystem courseSystem) { this.courseSystem = courseSystem; }
}
