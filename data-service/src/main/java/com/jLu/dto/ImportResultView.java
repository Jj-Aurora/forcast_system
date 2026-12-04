package com.jLu.dto;

// Implements: [REQ-07][REQ-16][AC-43] tasks.md T099/T100 — plan.md#3.5 ImportResultView 契约
// （task/counts/rates/jobs）；内嵌 Counts/Rates/JobItem 对应契约内联结构（统一语言）。
// 契约样例：contracts/import-result-view.sample.json
public class ImportResultView {

    private ImportTaskView task;
    private Counts counts;
    private Rates rates;
    private Page<JobItem> jobs;

    public ImportTaskView getTask() { return task; }
    public void setTask(ImportTaskView task) { this.task = task; }

    public Counts getCounts() { return counts; }
    public void setCounts(Counts counts) { this.counts = counts; }

    public Rates getRates() { return rates; }
    public void setRates(Rates rates) { this.rates = rates; }

    public Page<JobItem> getJobs() { return jobs; }
    public void setJobs(Page<JobItem> jobs) { this.jobs = jobs; }

    /** 原始/有效/重复/废弃/软件相关记录数（AC-43） */
    public static class Counts {
        private long raw;
        private long valid;
        private long duplicate;
        private long discarded;
        private long softwareRelated;

        public long getRaw() { return raw; }
        public void setRaw(long raw) { this.raw = raw; }

        public long getValid() { return valid; }
        public void setValid(long valid) { this.valid = valid; }

        public long getDuplicate() { return duplicate; }
        public void setDuplicate(long duplicate) { this.duplicate = duplicate; }

        public long getDiscarded() { return discarded; }
        public void setDiscarded(long discarded) { this.discarded = discarded; }

        public long getSoftwareRelated() { return softwareRelated; }
        public void setSoftwareRelated(long softwareRelated) { this.softwareRelated = softwareRelated; }
    }

    /** 有效率/重复率/废弃率/软件岗位导入占比/AI 打标成功率（AC-43/REQ-16） */
    public static class Rates {
        private RatioValue valid;
        private RatioValue duplicate;
        private RatioValue discarded;
        private RatioValue softwareImport;
        private RatioValue aiTaggingSuccess;

        public RatioValue getValid() { return valid; }
        public void setValid(RatioValue valid) { this.valid = valid; }

        public RatioValue getDuplicate() { return duplicate; }
        public void setDuplicate(RatioValue duplicate) { this.duplicate = duplicate; }

        public RatioValue getDiscarded() { return discarded; }
        public void setDiscarded(RatioValue discarded) { this.discarded = discarded; }

        public RatioValue getSoftwareImport() { return softwareImport; }
        public void setSoftwareImport(RatioValue softwareImport) { this.softwareImport = softwareImport; }

        public RatioValue getAiTaggingSuccess() { return aiTaggingSuccess; }
        public void setAiTaggingSuccess(RatioValue aiTaggingSuccess) { this.aiTaggingSuccess = aiTaggingSuccess; }
    }

    /** 岗位分页行：status=VALID|DUPLICATE|DISCARDED、diagnostic=missing_fields（AC-43） */
    public static class JobItem {
        private String rawRecordId;
        private String enterpriseName;
        private String jobName;
        private String status;
        private String diagnostic;

        public String getRawRecordId() { return rawRecordId; }
        public void setRawRecordId(String rawRecordId) { this.rawRecordId = rawRecordId; }

        public String getEnterpriseName() { return enterpriseName; }
        public void setEnterpriseName(String enterpriseName) { this.enterpriseName = enterpriseName; }

        public String getJobName() { return jobName; }
        public void setJobName(String jobName) { this.jobName = jobName; }

        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }

        public String getDiagnostic() { return diagnostic; }
        public void setDiagnostic(String diagnostic) { this.diagnostic = diagnostic; }
    }
}
