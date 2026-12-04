package com.jLu.dto;

// Implements: [REQ-08][REQ-20] tasks.md T090 — AI 服务内部契约 AiJobInput
// plan.md#3.4 技能抽取/岗位分类提示词契约 {dynamicJson} 元素：id/jobName/jd/skills
// 契约形状与 ai-service com.jLu.dto.AiJobInput 一致（内部契约镜像，不得漂移）
public class AiJobInput {

    private String id;
    private String jobName;
    private String jd;
    private java.util.List<String> skills;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getJobName() { return jobName; }
    public void setJobName(String jobName) { this.jobName = jobName; }

    public String getJd() { return jd; }
    public void setJd(String jd) { this.jd = jd; }

    public java.util.List<String> getSkills() { return skills; }
    public void setSkills(java.util.List<String> skills) { this.skills = skills; }
}
