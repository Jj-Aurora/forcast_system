package com.jLu.dto;

// Implements: [REQ-26][AC-33] tasks.md T141/T142 — 提交/放弃请求（plan.md#3.3 submission、abandonment：版本）。
// version=乐观锁版本（plan.md#2.7 防丢失更新，失配 409）。
public class CourseUpdateActionRequest {

    private Integer version;

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
