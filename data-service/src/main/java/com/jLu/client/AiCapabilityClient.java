package com.jLu.client;

// Implements: [REQ-08][REQ-18][REQ-19][REQ-20][REQ-10] tasks.md T090 — plan.md#2.5 AiCapabilityClient
// 数据服务调用 AI 服务的 OpenFeign 客户端（plan.md#1.7 ADR-04 内部 REST；requestId 透传见 config/AiFeignConfig，
// 固定超时见 application.yml feign.client.config.aiCapabilityClient（OpenFeign 按 contextId 查配置））。
// 失败策略（plan.md#1.6 显式失败）：远程调用失败由调用方保留服务、请求 ID、超时/响应摘要，不使用默认值掩盖。
import com.jLu.dto.EnterpriseMarkingRequest;
import com.jLu.dto.JobClassificationRequest;
import com.jLu.dto.JobClassificationResult;
import com.jLu.dto.MarkedCompany;
import com.jLu.dto.SkillExtractionRequest;
import com.jLu.dto.SkillExtractionItem;
import com.jLu.dto.TagMappingItem;
import com.jLu.dto.TagMappingRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

@FeignClient(name = "ai-service", contextId = "aiCapabilityClient", path = "/internal/ai", url = "${ai.service.url:http://localhost:8083}")
public interface AiCapabilityClient {

    /** 技能抽取（REQ-18）：{jobs} → [{id, jobName, tags[]}]，tags 为原文子串，允许空数组。 */
    @PostMapping("/skill-extractions")
    List<SkillExtractionItem> extractSkills(@RequestBody SkillExtractionRequest request);

    /** 标签映射（REQ-19）：{standardTags, rawTags} → 七字段映射项；结构化响应失败即任务失败。 */
    @PostMapping("/tag-mappings")
    List<TagMappingItem> mapTags(@RequestBody TagMappingRequest request);

    /** 岗位分类与 AI 协同（REQ-20）：{jobs, companies} → {jobs, companies}；网络失败不得默认其他岗位。 */
    @PostMapping("/job-classifications")
    JobClassificationResult classifyJobs(@RequestBody JobClassificationRequest request);

    /** 目标企业/企业软数智云判定（REQ-10）：{companies} → [{id, companyName, aiFlag}]。 */
    @PostMapping("/enterprise-markings")
    List<MarkedCompany> markEnterprises(@RequestBody EnterpriseMarkingRequest request);
}
