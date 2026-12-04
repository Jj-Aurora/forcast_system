package com.jLu.dto;

// Implements: [REQ-18] tasks.md T084 — plan.md#3.4 技能抽取提示词契约
// 技能抽取请求：jobs=岗位数组（元素 {id: 岗位编码, jobName: 岗位名称, jd: 岗位详情}）。
import java.util.List;
import javax.validation.constraints.NotNull;

public class SkillExtractionRequest {

    @NotNull
    private List<AiJobInput> jobs;

    public List<AiJobInput> getJobs() {
        return jobs;
    }

    public void setJobs(List<AiJobInput> jobs) {
        this.jobs = jobs;
    }
}
