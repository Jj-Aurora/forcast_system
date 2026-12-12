package com.jLu.dto;

// Implements: [REQ-24][AC-30] tasks.md T138 — AI 建议生成请求（POST /internal/ai/adjustment-suggestions）
// 契约：contracts/internal-ai-adjustment-suggestions.sample.json（字段同形，样例为类型唯一事实来源）；
//   请求含分析依据周期 analysis_period（必填，落 major_suggestion_batch.analysis_period，如 "2026 Q1-Q2"）、
//   目标课程体系（学年+版本号）、建议范围 recommendedTypes（中文三类，可多选）、补充说明 notes、
//   以及调用方数据快照（jobs/courseSystem/tagVocabulary），仅基于调用方快照（plan.md#3.4 建议生成提示词契约）。
import java.util.ArrayList;
import java.util.List;

public class AdjustmentSuggestionRequest {

    private String analysisPeriod;
    private String academicYear;
    private String versionNo;
    private List<String> recommendedTypes = new ArrayList<String>();
    private String notes;
    private List<Job> jobs = new ArrayList<Job>();
    private CourseSystem courseSystem;
    private List<TagVocabulary> tagVocabulary = new ArrayList<TagVocabulary>();

    public String getAnalysisPeriod() {
        return analysisPeriod;
    }

    public void setAnalysisPeriod(String analysisPeriod) {
        this.analysisPeriod = analysisPeriod;
    }

    public String getAcademicYear() {
        return academicYear;
    }

    public void setAcademicYear(String academicYear) {
        this.academicYear = academicYear;
    }

    public String getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(String versionNo) {
        this.versionNo = versionNo;
    }

    public List<String> getRecommendedTypes() {
        return recommendedTypes;
    }

    public void setRecommendedTypes(List<String> recommendedTypes) {
        this.recommendedTypes = recommendedTypes;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public List<Job> getJobs() {
        return jobs;
    }

    public void setJobs(List<Job> jobs) {
        this.jobs = jobs;
    }

    public CourseSystem getCourseSystem() {
        return courseSystem;
    }

    public void setCourseSystem(CourseSystem courseSystem) {
        this.courseSystem = courseSystem;
    }

    /** 期间标准技能需求词表（changeItems 的 tagIds 取值域，plan.md#3.4）。 */
    public List<TagVocabulary> getTagVocabulary() {
        return tagVocabulary;
    }

    public void setTagVocabulary(List<TagVocabulary> tagVocabulary) {
        this.tagVocabulary = tagVocabulary;
    }

    /** 外部招聘岗位数据集（jobId 岗位编码、jobName 岗位名称、jd 岗位详情、skills 岗位映射的标准技能标签）。 */
    public static class Job {
        private String jobId;
        private String jobName;
        private String jd;
        private List<String> skills = new ArrayList<String>();

        public String getJobId() {
            return jobId;
        }

        public void setJobId(String jobId) {
            this.jobId = jobId;
        }

        public String getJobName() {
            return jobName;
        }

        public void setJobName(String jobName) {
            this.jobName = jobName;
        }

        public String getJd() {
            return jd;
        }

        public void setJd(String jd) {
            this.jd = jd;
        }

        public List<String> getSkills() {
            return skills;
        }

        public void setSkills(List<String> skills) {
            this.skills = skills;
        }
    }

    /** 目标课程体系（courseSystemId 课程体系 ID、majorName、remark 专业备注、courses 课程列表）。 */
    public static class CourseSystem {
        private String courseSystemId;
        private String majorName;
        private String remark;
        private List<Course> courses = new ArrayList<Course>();

        public String getCourseSystemId() {
            return courseSystemId;
        }

        public void setCourseSystemId(String courseSystemId) {
            this.courseSystemId = courseSystemId;
        }

        public String getMajorName() {
            return majorName;
        }

        public void setMajorName(String majorName) {
            this.majorName = majorName;
        }

        public String getRemark() {
            return remark;
        }

        public void setRemark(String remark) {
            this.remark = remark;
        }

        public List<Course> getCourses() {
            return courses;
        }

        public void setCourses(List<Course> courses) {
            this.courses = courses;
        }
    }

    /** 课程（courseId、courseCode 课程编码、courseName、outline 课程大纲、positioning 课程定位、modules/skillPoints）。 */
    public static class Course {
        private String courseId;
        private String courseCode;
        private String courseName;
        private String outline;
        private String positioning;
        private List<Module> modules = new ArrayList<Module>();
        private List<SkillPoint> skillPoints = new ArrayList<SkillPoint>();

        public String getCourseId() {
            return courseId;
        }

        public void setCourseId(String courseId) {
            this.courseId = courseId;
        }

        public String getCourseCode() {
            return courseCode;
        }

        public void setCourseCode(String courseCode) {
            this.courseCode = courseCode;
        }

        public String getCourseName() {
            return courseName;
        }

        public void setCourseName(String courseName) {
            this.courseName = courseName;
        }

        public String getOutline() {
            return outline;
        }

        public void setOutline(String outline) {
            this.outline = outline;
        }

        public String getPositioning() {
            return positioning;
        }

        public void setPositioning(String positioning) {
            this.positioning = positioning;
        }

        public List<Module> getModules() {
            return modules;
        }

        public void setModules(List<Module> modules) {
            this.modules = modules;
        }

        public List<SkillPoint> getSkillPoints() {
            return skillPoints;
        }

        public void setSkillPoints(List<SkillPoint> skillPoints) {
            this.skillPoints = skillPoints;
        }
    }

    /** 课程技能点（spId、spCode 技能点编码、moduleId 所属模块、spName 技能点名、goal 能力目标、skills 技能标签）。 */
    public static class SkillPoint {
        private String spId;
        private String spCode;
        private String moduleId;
        private String spName;
        private String goal;
        private List<String> skills = new ArrayList<String>();

        public String getSpId() {
            return spId;
        }

        public void setSpId(String spId) {
            this.spId = spId;
        }

        public String getSpCode() {
            return spCode;
        }

        public void setSpCode(String spCode) {
            this.spCode = spCode;
        }

        public String getModuleId() {
            return moduleId;
        }

        public void setModuleId(String moduleId) {
            this.moduleId = moduleId;
        }

        public String getSpName() {
            return spName;
        }

        public void setSpName(String spName) {
            this.spName = spName;
        }

        public String getGoal() {
            return goal;
        }

        public void setGoal(String goal) {
            this.goal = goal;
        }

        public List<String> getSkills() {
            return skills;
        }

        public void setSkills(List<String> skills) {
            this.skills = skills;
        }
    }

    /** 课程模块（moduleId 模块编码、moduleName 模块名；changeItems 修改/新增技能点的父引用清单）。 */
    public static class Module {
        private String moduleId;
        private String moduleName;

        public String getModuleId() {
            return moduleId;
        }

        public void setModuleId(String moduleId) {
            this.moduleId = moduleId;
        }

        public String getModuleName() {
            return moduleName;
        }

        public void setModuleName(String moduleName) {
            this.moduleName = moduleName;
        }
    }

    /** 期间标准技能需求词表元素（tagId 标准技能标签 ID、tagName 标签名；changeItems 的 tagIds 取值域）。 */
    public static class TagVocabulary {
        private String tagId;
        private String tagName;

        public String getTagId() {
            return tagId;
        }

        public void setTagId(String tagId) {
            this.tagId = tagId;
        }

        public String getTagName() {
            return tagName;
        }

        public void setTagName(String tagName) {
            this.tagName = tagName;
        }
    }
}
