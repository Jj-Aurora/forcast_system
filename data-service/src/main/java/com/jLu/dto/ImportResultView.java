package com.jLu.dto;

// Implements: [REQ-07][REQ-16][AC-43] tasks.md T099/T100 — plan.md#3.5 ImportResultView 契约
// （task/counts/rates/publishRange/analysisCompanies/jobs）；内嵌 Counts/Rates/PublishRange/JobItem 对应契约内联结构（统一语言）。
// publishRange（2026-12-11 用户裁决）：批次有效记录（is_duplicate=0 AND is_discarded=0）publish_time min/max，
// 格式 yyyy-MM-dd；无有效记录或全无发布日期=null。
// analysisCompanies（2026-12-11 用户裁决，REQ-24/INV-11）：有效记录中软数智云企业（enterprise_track=1）的清洗后企业名称
// 精确去重升序（数据覆盖企业口径，不合并别名）；无分析范围内公司=空数组。
// 契约样例：contracts/import-result-view.sample.json
import java.util.List;

public class ImportResultView {

    private ImportTaskView task;
    private Counts counts;
    private Rates rates;
    private PublishRange publishRange;
    private List<String> analysisCompanies;
    private Page<JobItem> jobs;

    public ImportTaskView getTask() { return task; }
    public void setTask(ImportTaskView task) { this.task = task; }

    public Counts getCounts() { return counts; }
    public void setCounts(Counts counts) { this.counts = counts; }

    public Rates getRates() { return rates; }
    public void setRates(Rates rates) { this.rates = rates; }

    public PublishRange getPublishRange() { return publishRange; }
    public void setPublishRange(PublishRange publishRange) { this.publishRange = publishRange; }

    public List<String> getAnalysisCompanies() { return analysisCompanies; }
    public void setAnalysisCompanies(List<String> analysisCompanies) { this.analysisCompanies = analysisCompanies; }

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

    /** 批次有效记录发布日期范围（2026-12-11 用户裁决）：min/max=yyyy-MM-dd，无有效发布日期=null */
    public static class PublishRange {
        private String min;
        private String max;

        public String getMin() { return min; }
        public void setMin(String min) { this.min = min; }

        public String getMax() { return max; }
        public void setMax(String max) { this.max = max; }
    }

    /** 岗位分页行：status=VALID|DUPLICATE|DISCARDED、diagnostic=missing_fields、skills=原文技能标签（AC-43/INV-03） */
    public static class JobItem {
        private String rawRecordId;
        private String enterpriseName;
        private String jobName;
        private String status;
        private String diagnostic;
        private List<String> skills;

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

        public List<String> getSkills() { return skills; }
        public void setSkills(List<String> skills) { this.skills = skills; }
    }
}
