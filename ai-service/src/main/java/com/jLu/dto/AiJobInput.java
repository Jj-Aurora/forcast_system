package com.jLu.dto;

// Implements: [REQ-18][REQ-19] tasks.md T084 — plan.md#3.4 技能抽取提示词契约输入元素
// 技能抽取输入元素仅序列化 id/jobName/jd（契约元素形状 {id, jobName, jd}）；
// skills=岗位已映射标准技能标签（plan.md#3.4 AI 协同/岗位分类提示词契约输入），技能抽取不序列化。
import java.util.List;

public class AiJobInput {

    private String id;
    private String jobName;
    private String jd;
    private List<String> skills;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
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
