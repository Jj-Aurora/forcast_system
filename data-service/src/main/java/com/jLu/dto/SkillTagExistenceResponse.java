package com.jLu.dto;

// Implements: [REQ-22][AC-27][REL-18] tasks.md T132 前置 — plan.md#3.4 数据服务
// POST /internal/skills/tags/existence 响应（用户裁决 2026-12-04 选项 B）：
// 仅返回存在且启用（ACTIVE）的标准标签 ID 子集；ID 字符串序列化（contracts 口径）。
import java.util.ArrayList;
import java.util.List;

/** 标准技能标签批量存在性校验响应。 */
public class SkillTagExistenceResponse {

    private List<String> existingTagIds = new ArrayList<String>();

    public SkillTagExistenceResponse() {
    }

    public SkillTagExistenceResponse(List<String> existingTagIds) {
        this.existingTagIds = existingTagIds;
    }

    public List<String> getExistingTagIds() { return existingTagIds; }
    public void setExistingTagIds(List<String> existingTagIds) { this.existingTagIds = existingTagIds; }
}
