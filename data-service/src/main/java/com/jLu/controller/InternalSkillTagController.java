package com.jLu.controller;

// Implements: [REQ-22][AC-27][REL-18] tasks.md T132 前置 — plan.md#3.4 内部 API 数据服务
// POST /internal/skills/tags/existence（调用方=课程服务，用户裁决 2026-12-04 选项 B）：
// 批量返回存在且启用的标准标签 ID 子集，供技能知识点关联的业务层存在性校验（REL-18）。
// /internal/** 不对外路由（plan.md#3.2/3.4），只做内部适配（plan.md#2.4，风格同
//   InternalAnalyticsController）；失败显式（plan.md#1.5）：参数非法 → 400 {"error":msg}。
// ArchUnit: 经 Service 间接访问 Mapper。
import com.jLu.dto.SkillTagExistenceRequest;
import com.jLu.service.SkillTagExistenceService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/internal/skills/tags")
public class InternalSkillTagController {

    private final SkillTagExistenceService skillTagExistenceService;

    public InternalSkillTagController(SkillTagExistenceService skillTagExistenceService) {
        this.skillTagExistenceService = skillTagExistenceService;
    }

    /** 标准技能标签批量存在性校验：返回存在且启用的 ID 子集（plan.md#3.4）。 */
    @PostMapping("/existence")
    public ResponseEntity<?> checkExistence(@RequestBody SkillTagExistenceRequest request) {
        try {
            return ResponseEntity.ok(skillTagExistenceService.findExistingActiveTagIds(request));
        } catch (IllegalArgumentException e) {
            Map<String, Object> body = new HashMap<String, Object>();
            body.put("error", e.getMessage());
            return ResponseEntity.status(400).body(body);
        }
    }
}
