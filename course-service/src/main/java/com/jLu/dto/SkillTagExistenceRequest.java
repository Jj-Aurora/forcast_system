package com.jLu.dto;

// Implements: [REQ-22][AC-27][REL-18] tasks.md T132 — plan.md#3.4 数据服务
// POST /internal/skills/tags/existence 请求（用户裁决 2026-12-04 选项 B，与数据服务同名契约对偶）。
// ID 全部字符串序列化（contracts/*.sample.json 口径）。
import java.util.ArrayList;
import java.util.List;

/** 标准技能标签批量存在性校验请求。 */
public class SkillTagExistenceRequest {

    private List<String> tagIds = new ArrayList<String>();

    public List<String> getTagIds() { return tagIds; }
    public void setTagIds(List<String> tagIds) { this.tagIds = tagIds; }
}
