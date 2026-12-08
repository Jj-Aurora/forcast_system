package com.jLu.config;

// Implements: [ARCH-ADR-01] tasks.md T150 — plan.md#3.4 提示词存储（用户裁决 2026-12-07）
// 7 个 AI 提示词以 Nacos 配置中心为唯一来源（dataId ai-service.yaml / DEFAULT_GROUP / ai.prompts.*），
// 不设本地全文默认值：缺键或 Nacos 不可用 → 启动失败显式（plan.md#3.4、constitution.md#6）。
// 提示词契约原文见 plan.md#3.4，Nacos 值须与契约逐字一致（含 {dynamicJson}/{JSON} 占位符）。
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "ai.prompts")
public class AiPromptProperties implements InitializingBean {

    /** 字段预映射提示词（plan.md#3.4 字段映射提示词契约），占位符 {dynamicJson}。 */
    private String fieldMapping;

    /** 技能抽取提示词（plan.md#3.4 技能抽取提示词契约），占位符 {dynamicJson}。 */
    private String skillExtraction;

    /** 标签映射提示词（plan.md#3.4 标签映射提示词契约），占位符 {dynamicJson}。 */
    private String tagMapping;

    /** 岗位分类提示词（plan.md#3.4 岗位分类提示词契约），占位符 {dynamicJson}。 */
    private String jobClassification;

    /** AI 协同岗位判定提示词（plan.md#3.4 AI 协同岗位判定提示词契约），占位符 {dynamicJson}。 */
    private String aiCollaboration;

    /** 软数智云企业判定提示词（plan.md#3.4 软数智云企业判定提示词契约），导入打标与目标企业归属共用，占位符 {dynamicJson}。 */
    private String enterpriseMarking;

    /** 专业调整建议生成提示词（plan.md#3.4 专业调整建议生成提示词契约），占位符 {JSON}。 */
    private String adjustmentSuggestion;

    /** 启动期校验：7 键非空且含各自占位符，任一不满足即启动失败显式（plan.md#3.4 提示词存储）。 */
    @Override
    public void afterPropertiesSet() {
        List<String> violations = new ArrayList<>();
        check(violations, "ai.prompts.fieldMapping", fieldMapping, "{dynamicJson}");
        check(violations, "ai.prompts.skillExtraction", skillExtraction, "{dynamicJson}");
        check(violations, "ai.prompts.tagMapping", tagMapping, "{dynamicJson}");
        check(violations, "ai.prompts.jobClassification", jobClassification, "{dynamicJson}");
        check(violations, "ai.prompts.aiCollaboration", aiCollaboration, "{dynamicJson}");
        check(violations, "ai.prompts.enterpriseMarking", enterpriseMarking, "{dynamicJson}");
        check(violations, "ai.prompts.adjustmentSuggestion", adjustmentSuggestion, "{JSON}");
        if (!violations.isEmpty()) {
            throw new IllegalStateException(
                    "AI 提示词配置校验失败，AI 服务拒绝启动（plan.md#3.4 提示词存储，唯一来源=Nacos 配置中心 ai-service.yaml/DEFAULT_GROUP）："
                            + String.join("；", violations));
        }
    }

    private static void check(List<String> violations, String key, String value, String placeholder) {
        if (value == null || value.trim().isEmpty()) {
            violations.add(key + " 缺失或为空");
        } else if (!value.contains(placeholder)) {
            violations.add(key + " 缺少占位符 " + placeholder);
        }
    }

    public String getFieldMapping() {
        return fieldMapping;
    }

    public void setFieldMapping(String fieldMapping) {
        this.fieldMapping = fieldMapping;
    }

    public String getSkillExtraction() {
        return skillExtraction;
    }

    public void setSkillExtraction(String skillExtraction) {
        this.skillExtraction = skillExtraction;
    }

    public String getTagMapping() {
        return tagMapping;
    }

    public void setTagMapping(String tagMapping) {
        this.tagMapping = tagMapping;
    }

    public String getJobClassification() {
        return jobClassification;
    }

    public void setJobClassification(String jobClassification) {
        this.jobClassification = jobClassification;
    }

    public String getAiCollaboration() {
        return aiCollaboration;
    }

    public void setAiCollaboration(String aiCollaboration) {
        this.aiCollaboration = aiCollaboration;
    }

    public String getEnterpriseMarking() {
        return enterpriseMarking;
    }

    public void setEnterpriseMarking(String enterpriseMarking) {
        this.enterpriseMarking = enterpriseMarking;
    }

    public String getAdjustmentSuggestion() {
        return adjustmentSuggestion;
    }

    public void setAdjustmentSuggestion(String adjustmentSuggestion) {
        this.adjustmentSuggestion = adjustmentSuggestion;
    }
}
