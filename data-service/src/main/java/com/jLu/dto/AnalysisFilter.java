package com.jLu.dto;

// Implements: [REQ-09][REQ-10] tasks.md T102/T103 — plan.md#3.5 AnalysisFilter 契约
// （from?/to?/enterpriseNames?/cities?/jobNames?/standardTagIds?）。
// ID 类字段按契约样例字符串序列化（contracts/*.sample.json 为唯一事实来源，tasks.md §1.4）。
import java.util.List;

/** 多维查询筛选条件（plan.md#3.5 AnalysisFilter）。 */
public class AnalysisFilter {

    private String from;
    private String to;
    private List<String> enterpriseNames;
    private List<String> cities;
    private List<String> jobNames;
    private List<String> standardTagIds;

    public String getFrom() { return from; }
    public void setFrom(String from) { this.from = from; }

    public String getTo() { return to; }
    public void setTo(String to) { this.to = to; }

    public List<String> getEnterpriseNames() { return enterpriseNames; }
    public void setEnterpriseNames(List<String> enterpriseNames) { this.enterpriseNames = enterpriseNames; }

    public List<String> getCities() { return cities; }
    public void setCities(List<String> cities) { this.cities = cities; }

    public List<String> getJobNames() { return jobNames; }
    public void setJobNames(List<String> jobNames) { this.jobNames = jobNames; }

    public List<String> getStandardTagIds() { return standardTagIds; }
    public void setStandardTagIds(List<String> standardTagIds) { this.standardTagIds = standardTagIds; }
}
