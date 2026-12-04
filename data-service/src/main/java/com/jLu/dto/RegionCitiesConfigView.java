package com.jLu.dto;

// Implements: [REQ-13] tasks.md T110 — 用户服务 /internal/configs/region-cities 响应（内部 DTO，
// 契约样例 contracts/internal-configs-region-cities.sample.json）：长三角城市清单（value 为城市名数组）。
import java.util.List;

/** 长三角城市清单内部配置视图（B-04：清单存 user_db.sys_region_city）。 */
public class RegionCitiesConfigView {

    private String key;
    private Boolean configured;
    private List<String> value;
    private Long version;

    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }

    public Boolean getConfigured() { return configured; }
    public void setConfigured(Boolean configured) { this.configured = configured; }

    public List<String> getValue() { return value; }
    public void setValue(List<String> value) { this.value = value; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
