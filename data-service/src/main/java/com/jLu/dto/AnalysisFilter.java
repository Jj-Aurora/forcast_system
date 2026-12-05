package com.jLu.dto;

// Implements: [REQ-09][REQ-10] tasks.md T102/T103 — plan.md#3.5 AnalysisFilter 契约
// （from?/to?/enterpriseNames?/cities?/jobNames?/standardTagIds?）。
// ID 类字段按契约样例字符串序列化（contracts/*.sample.json 为唯一事实来源，tasks.md §1.4）。
// scopeCities 为服务端数据范围下推字段（[REQ-02] [AC-03]，plan.md#2.5 不信任前端范围参数）：
// 由服务层按角色数据范围注入、前端传入忽略，不进入 JSON 契约（@JsonIgnore），缓存键另行携带角色范围。
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;

/** 多维查询筛选条件（plan.md#3.5 AnalysisFilter）。 */
public class AnalysisFilter {

    private String from;
    private String to;
    private List<String> enterpriseNames;
    private List<String> cities;
    private List<String> jobNames;
    private List<String> standardTagIds;
    @JsonIgnore
    private List<String> scopeCities;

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

    /** 数据范围允许城市集合（服务端注入）；null=不限城市，空集合=范围内无城市（SQL 显式 1=0）。 */
    @JsonIgnore
    public List<String> getScopeCities() { return scopeCities; }
    public void setScopeCities(List<String> scopeCities) { this.scopeCities = scopeCities; }
}
