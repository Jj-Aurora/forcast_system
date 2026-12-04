package com.jLu.service;

// Implements: [REQ-22][AC-27][REL-18] tasks.md T132 前置 — plan.md#3.4 数据服务
// POST /internal/skills/tags/existence（用户裁决 2026-12-04 选项 B）：
// 批量返回存在且启用（ACTIVE）的标准标签 ID 子集，供课程服务技能知识点关联的业务层存在性校验；
// 不存在/已停用不返回，由调用方显式拒绝（422 点名无效 ID）。
import com.jLu.dto.SkillTagExistenceRequest;
import com.jLu.dto.SkillTagExistenceResponse;
import com.jLu.mapper.SkillTagAdminMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** 标准技能标签批量存在性校验服务（内部 API）。 */
@Service
public class SkillTagExistenceService {

    private final SkillTagAdminMapper skillTagAdminMapper;

    public SkillTagExistenceService(SkillTagAdminMapper skillTagAdminMapper) {
        this.skillTagAdminMapper = skillTagAdminMapper;
    }

    /**
     * 返回存在且启用的标准标签 ID 子集。
     *
     * @throws IllegalArgumentException tagIds 为空或含非数字 ID（调用方映射 400）
     */
    public SkillTagExistenceResponse findExistingActiveTagIds(SkillTagExistenceRequest request) {
        if (request == null || request.getTagIds() == null || request.getTagIds().isEmpty()) {
            throw new IllegalArgumentException("tagIds 不能为空（plan.md#3.4 内部 API）");
        }
        List<Long> tagIds = new ArrayList<Long>();
        for (String raw : request.getTagIds()) {
            tagIds.add(parseTagId(raw));
        }
        List<String> existingTagIds = new ArrayList<String>();
        for (Long id : skillTagAdminMapper.findExistingActiveIds(tagIds)) {
            existingTagIds.add(String.valueOf(id));
        }
        return new SkillTagExistenceResponse(existingTagIds);
    }

    private static Long parseTagId(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("tagIds 含空 ID（plan.md#3.4 内部 API）");
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("tagIds 必须为数字 ID：" + raw, e);
        }
    }
}
