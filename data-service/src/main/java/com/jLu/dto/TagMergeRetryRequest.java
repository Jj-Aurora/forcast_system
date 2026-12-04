package com.jLu.dto;

// Implements: [REQ-19][AC-46] tasks.md T122 — plan.md#3.3 幂等重试未完成合并步骤请求（版本）
// version=合并单乐观锁版本；不匹配 → 409（防止并发重复重试）。
/** 标签合并重试请求。 */
public class TagMergeRetryRequest {

    private Integer version;

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
