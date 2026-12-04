package com.jLu.dto;

// Implements: [REQ-07][REQ-08][AC-42][AC-50] tasks.md T093/T094 — plan.md#3.5 TaggingTaskView 契约
// type 五类相位（SKILL_EXTRACTION/TAG_MAPPING/JOB_CLASSIFICATION/AI_COLLABORATION/ENTERPRISE_MARKING），
// status 四态（PENDING/RUNNING/SUCCEEDED/FAILED）；计数派生口径见 TaggingTaskViewBuilder。
// 契约样例：contracts/tagging-task-view.sample.json
public class TaggingTaskView {

    /** 打标子任务编码（ai_tagging_task.id 字符串；SKILL_EXTRACT_MAP 两相位行共享同一编码） */
    private String id;
    /** SKILL_EXTRACTION | TAG_MAPPING | JOB_CLASSIFICATION | AI_COLLABORATION | ENTERPRISE_MARKING */
    private String type;
    /** PENDING | RUNNING | SUCCEEDED | FAILED（存储 SUCCESS → SUCCEEDED） */
    private String status;
    private long total;
    private long succeeded;
    private long failed;
    private String diagnostic;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }

    public long getSucceeded() { return succeeded; }
    public void setSucceeded(long succeeded) { this.succeeded = succeeded; }

    public long getFailed() { return failed; }
    public void setFailed(long failed) { this.failed = failed; }

    public String getDiagnostic() { return diagnostic; }
    public void setDiagnostic(String diagnostic) { this.diagnostic = diagnostic; }
}
