package com.jLu.dto;

// Implements: [REQ-24][REQ-27][INV-11] tasks.md T125/T126 — plan.md#3.4 专业调整建议正式分析快照（仅聚合口径）
// 不暴露数据库：仅聚合口径，不返回任何原始记录明细（契约样例
//   contracts/internal-analytics-snapshot.sample.json 为前端/课程服务类型唯一事实来源，
//   ID/时间戳 String 序列化）。分析范围仅限软数智云企业数据（REQ-24/INV-11）：
//   scope 固定标记、来源导入批次可溯源。
// 字段集（自裁收敛到最小）：岗位依据=jobDemandTotal + jobGroups（含同比增速，REQ-24 调整依据）；
//   技能依据=skillDemands；溯源=sourceImportBatches；充分性=dataSufficient（AC-35 数据不足显式标记）。
import java.util.ArrayList;
import java.util.List;

/** 专业调整建议正式分析聚合快照。 */
public class AdjustmentSnapshot {

    /** 分析依据周期（归一化 [from 日 00:00, to 日+1)，String 序列化） */
    private AnalysisPeriod analysisPeriod;
    /** 分析范围标记（固定"软数智云企业"，REQ-24/INV-11） */
    private String scope;
    /** 期间内软数智云企业正式岗位需求量（去重记录数，INV-01） */
    private long jobDemandTotal;
    /** 岗位依据：岗位名精确分组需求量（含同比增速） */
    private Page<JobGroup> jobGroups;
    /** 技能依据：标准技能标签需求聚合 */
    private Page<SkillDemand> skillDemands;
    /** 来源导入批次溯源（INV-11） */
    private List<SourceImportBatch> sourceImportBatches = new ArrayList<SourceImportBatch>();
    /** 数据充分性标记（false=依据不足，不得伪造完整结论，AC-35） */
    private boolean dataSufficient;

    public AnalysisPeriod getAnalysisPeriod() { return analysisPeriod; }
    public void setAnalysisPeriod(AnalysisPeriod analysisPeriod) { this.analysisPeriod = analysisPeriod; }

    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }

    public long getJobDemandTotal() { return jobDemandTotal; }
    public void setJobDemandTotal(long jobDemandTotal) { this.jobDemandTotal = jobDemandTotal; }

    public Page<JobGroup> getJobGroups() { return jobGroups; }
    public void setJobGroups(Page<JobGroup> jobGroups) { this.jobGroups = jobGroups; }

    public Page<SkillDemand> getSkillDemands() { return skillDemands; }
    public void setSkillDemands(Page<SkillDemand> skillDemands) { this.skillDemands = skillDemands; }

    public List<SourceImportBatch> getSourceImportBatches() { return sourceImportBatches; }
    public void setSourceImportBatches(List<SourceImportBatch> sourceImportBatches) {
        this.sourceImportBatches = sourceImportBatches;
    }

    public boolean getDataSufficient() { return dataSufficient; }
    public void setDataSufficient(boolean dataSufficient) { this.dataSufficient = dataSufficient; }

    /** 岗位依据（岗位名精确分组，不合并同义/别名，REQ-15 同口径）。 */
    public static class JobGroup {
        private String jobName;
        private long demandCount;
        /** 同比（基期=去年同区间；零基期 comparisonAvailable=false 不给 rate，REQ-17/AC-22） */
        private ComparisonValue yearOnYear;

        public String getJobName() { return jobName; }
        public void setJobName(String jobName) { this.jobName = jobName; }

        public long getDemandCount() { return demandCount; }
        public void setDemandCount(long demandCount) { this.demandCount = demandCount; }

        public ComparisonValue getYearOnYear() { return yearOnYear; }
        public void setYearOnYear(ComparisonValue yearOnYear) { this.yearOnYear = yearOnYear; }
    }

    /** 技能依据（标准技能标签需求聚合，ID String 序列化）。 */
    public static class SkillDemand {
        private String standardTagId;
        private String tagName;
        private long demandCount;

        public String getStandardTagId() { return standardTagId; }
        public void setStandardTagId(String standardTagId) { this.standardTagId = standardTagId; }

        public String getTagName() { return tagName; }
        public void setTagName(String tagName) { this.tagName = tagName; }

        public long getDemandCount() { return demandCount; }
        public void setDemandCount(long demandCount) { this.demandCount = demandCount; }
    }

    /** 来源导入批次溯源（INV-11，ID String 序列化）。 */
    public static class SourceImportBatch {
        private String taskId;
        private String taskCode;

        public String getTaskId() { return taskId; }
        public void setTaskId(String taskId) { this.taskId = taskId; }

        public String getTaskCode() { return taskCode; }
        public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    }
}
