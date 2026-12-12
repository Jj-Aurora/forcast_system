package com.jLu.client;

// Implements: [REQ-22][AC-27][REL-18] tasks.md T132 — plan.md#3.4 内部 API 数据服务
// POST /internal/skills/tags/existence（调用方=课程服务，用户裁决 2026-12-04 选项 B）：
// 批量返回存在且启用的标准标签 ID 子集，供技能知识点关联的业务层存在性校验（REL-18）。
// plan.md#1.7 ADR-04 内部 REST（OpenFeign + Nacos 服务发现）；course-service 首个 Feign 客户端，
// 风格对齐 data-service client/CourseCoverageClient。
// 失败策略（plan.md#1.5 显式失败）：远程失败由调用方显式 503，不静默保存。
import com.jLu.dto.SkillTagExistenceRequest;
import com.jLu.dto.SkillTagExistenceResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "data-service", contextId = "standardTagExistenceClient", path = "/internal/skills/tags",
        configuration = DataServiceTimeoutConfig.class)
public interface StandardTagExistenceClient {

    /** 标准技能标签批量存在性校验：返回存在且启用的 ID 子集。 */
    @PostMapping("/existence")
    SkillTagExistenceResponse checkExistence(@RequestBody SkillTagExistenceRequest request);
}
