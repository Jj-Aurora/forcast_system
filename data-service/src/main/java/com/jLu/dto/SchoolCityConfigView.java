package com.jLu.dto;

// Implements: [REQ-13] tasks.md T110 — 用户服务 /internal/configs/school-city 响应（内部 DTO，
// 契约样例 contracts/internal-configs-school-city.sample.json）；未配置 configured=false，不得猜测本地城市。
public class SchoolCityConfigView {

    private String key;
    private Boolean configured;
    private String value;
    private Long version;

    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }

    public Boolean getConfigured() { return configured; }
    public void setConfigured(Boolean configured) { this.configured = configured; }

    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
