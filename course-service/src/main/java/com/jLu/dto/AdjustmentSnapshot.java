package com.jLu.dto;

// Implements: [REQ-24][INV-11] tasks.md T138 — 数据快照响应（POST /internal/analytics/adjustment-snapshot）
// 契约：contracts/internal-analytics-snapshot.sample.json（字段同形，样例为类型唯一事实来源）
// 调整依据（AC-30：对应岗位数量、岗位增长占比、岗位增速、技能覆盖/缺口）来源；
// sourceImportBatches（来源批次，INV-11 溯源）；dataSufficient=false 时调用方显式提示数据不足。
import java.util.ArrayList;
import java.util.List;

public class AdjustmentSnapshot {

    private AnalysisPeriod analysisPeriod;
    private String scope;
    private long jobDemandTotal;
    private Page<JobGroup> jobGroups;
    private Page<SkillDemand> skillDemands;
    private List<SourceImportBatch> sourceImportBatches = new ArrayList<SourceImportBatch>();
    private boolean dataSufficient;

    public AnalysisPeriod getAnalysisPeriod() {
        return analysisPeriod;
    }

    public void setAnalysisPeriod(AnalysisPeriod analysisPeriod) {
        this.analysisPeriod = analysisPeriod;
    }

    public String getScope() {
        return scope;
    }

    public void setScope(String scope) {
        this.scope = scope;
    }

    public long getJobDemandTotal() {
        return jobDemandTotal;
    }

    public void setJobDemandTotal(long jobDemandTotal) {
        this.jobDemandTotal = jobDemandTotal;
    }

    public Page<JobGroup> getJobGroups() {
        return jobGroups;
    }

    public void setJobGroups(Page<JobGroup> jobGroups) {
        this.jobGroups = jobGroups;
    }

    public Page<SkillDemand> getSkillDemands() {
        return skillDemands;
    }

    public void setSkillDemands(Page<SkillDemand> skillDemands) {
        this.skillDemands = skillDemands;
    }

    public List<SourceImportBatch> getSourceImportBatches() {
        return sourceImportBatches;
    }

    public void setSourceImportBatches(List<SourceImportBatch> sourceImportBatches) {
        this.sourceImportBatches = sourceImportBatches;
    }

    public boolean getDataSufficient() {
        return dataSufficient;
    }

    public void setDataSufficient(boolean dataSufficient) {
        this.dataSufficient = dataSufficient;
    }

    /** 有界分页容器（契约 jobGroups/skillDemands 结构）。 */
    public static class Page<T> {
        private List<T> items = new ArrayList<T>();
        private int page;
        private int size;
        private long total;

        public List<T> getItems() {
            return items;
        }

        public void setItems(List<T> items) {
            this.items = items;
        }

        public int getPage() {
            return page;
        }

        public void setPage(int page) {
            this.page = page;
        }

        public int getSize() {
            return size;
        }

        public void setSize(int size) {
            this.size = size;
        }

        public long getTotal() {
            return total;
        }

        public void setTotal(long total) {
            this.total = total;
        }
    }

    /** 岗位组（岗位名、需求数量、岗位增长占比/增速）。 */
    public static class JobGroup {
        private String jobName;
        private int demandCount;
        private ComparisonValue yearOnYear;

        public String getJobName() {
            return jobName;
        }

        public void setJobName(String jobName) {
            this.jobName = jobName;
        }

        public int getDemandCount() {
            return demandCount;
        }

        public void setDemandCount(int demandCount) {
            this.demandCount = demandCount;
        }

        public ComparisonValue getYearOnYear() {
            return yearOnYear;
        }

        public void setYearOnYear(ComparisonValue yearOnYear) {
            this.yearOnYear = yearOnYear;
        }
    }

    /** 同比值（current/baseline/rate/comparisonAvailable）。 */
    public static class ComparisonValue {
        private String current;
        private String baseline;
        private String rate;
        private boolean comparisonAvailable;

        public String getCurrent() {
            return current;
        }

        public void setCurrent(String current) {
            this.current = current;
        }

        public String getBaseline() {
            return baseline;
        }

        public void setBaseline(String baseline) {
            this.baseline = baseline;
        }

        public String getRate() {
            return rate;
        }

        public void setRate(String rate) {
            this.rate = rate;
        }

        public boolean getComparisonAvailable() {
            return comparisonAvailable;
        }

        public void setComparisonAvailable(boolean comparisonAvailable) {
            this.comparisonAvailable = comparisonAvailable;
        }
    }

    /** 标准技能标签需求（含标准标签 ID，与课程侧技能点标签 ID 同源可匹配）。 */
    public static class SkillDemand {
        private String standardTagId;
        private String tagName;
        private int demandCount;

        public String getStandardTagId() {
            return standardTagId;
        }

        public void setStandardTagId(String standardTagId) {
            this.standardTagId = standardTagId;
        }

        public String getTagName() {
            return tagName;
        }

        public void setTagName(String tagName) {
            this.tagName = tagName;
        }

        public int getDemandCount() {
            return demandCount;
        }

        public void setDemandCount(int demandCount) {
            this.demandCount = demandCount;
        }
    }

    /** 来源导入批次（INV-11 建议可追溯产生依据）。 */
    public static class SourceImportBatch {
        private String taskId;
        private String taskCode;

        public String getTaskId() {
            return taskId;
        }

        public void setTaskId(String taskId) {
            this.taskId = taskId;
        }

        public String getTaskCode() {
            return taskCode;
        }

        public void setTaskCode(String taskCode) {
            this.taskCode = taskCode;
        }
    }
}
