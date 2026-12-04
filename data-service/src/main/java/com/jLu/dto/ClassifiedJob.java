package com.jLu.dto;

// Implements: [REQ-20] tasks.md T090 — AI 服务内部契约岗位分类结果项
// jobFamily 词表：软件研发/数据与 AI/测试运维/其他岗位（plan.md#3.4 翻译表）；
// aiCollaborativeFlag 数字 0/1（INV-04，未判定不以 0 冒充）
public class ClassifiedJob {

    private String id;
    private String jobName;
    private String jobFamily;
    private Integer aiCollaborativeFlag;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getJobName() { return jobName; }
    public void setJobName(String jobName) { this.jobName = jobName; }

    public String getJobFamily() { return jobFamily; }
    public void setJobFamily(String jobFamily) { this.jobFamily = jobFamily; }

    public Integer getAiCollaborativeFlag() { return aiCollaborativeFlag; }
    public void setAiCollaborativeFlag(Integer aiCollaborativeFlag) { this.aiCollaborativeFlag = aiCollaborativeFlag; }
}
