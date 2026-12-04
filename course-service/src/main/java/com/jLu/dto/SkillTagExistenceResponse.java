package com.jLu.dto;

// Implements: [REQ-22][AC-27][REL-18] tasks.md T132 — plan.md#3.4 数据服务
// POST /internal/skills/tags/existence 响应（用户裁决 2026-12-04 选项 B）：
// existingTagIds=存在且启用（ACTIVE）的标准标签 ID 子集；不存在/已停用不返回，
// 由课程服务显式拒绝（422 点名无效 ID）；ID 字符串序列化。
import java.util.ArrayList;
import java.util.List;

/** 标准技能标签批量存在性校验响应。 */
public class SkillTagExistenceResponse {

    private List<String> existingTagIds = new ArrayList<String>();

    public List<String> getExistingTagIds() { return existingTagIds; }
    public void setExistingTagIds(List<String> existingTagIds) { this.existingTagIds = existingTagIds; }
}
