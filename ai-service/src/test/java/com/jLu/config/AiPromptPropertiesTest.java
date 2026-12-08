package com.jLu.config;

// Implements: tasks.md T150 — plan.md#3.4 提示词存储（用户裁决 2026-12-07）
// 可执行规范：7 个提示词以 Nacos 为唯一来源，缺键 / 缺占位符 / 空值 → 启动失败显式（constitution.md#6、plan.md#1.5），
// 不保留本地全文默认值。
import com.jLu.support.SyntheticAiPrompts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiPromptPropertiesTest {

    @Test
    @DisplayName("[T150][plan.md#3.4 提示词存储] 7 键齐全且含占位符时校验通过")
    void completePrompts_shouldPassValidation() {
        assertThatCode(() -> SyntheticAiPrompts.properties().afterPropertiesSet())
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"fieldMapping", "skillExtraction", "tagMapping", "jobClassification",
            "aiCollaboration", "enterpriseMarking", "adjustmentSuggestion"})
    @DisplayName("[T150][plan.md#3.4 提示词存储] 任一提示词键缺失 → 启动失败显式（缺键不得静默降级）")
    void missingKey_shouldFailStartupExplicitly(String missingKey) {
        AiPromptProperties prompts = SyntheticAiPrompts.properties();
        if ("fieldMapping".equals(missingKey)) {
            prompts.setFieldMapping(null);
        } else if ("skillExtraction".equals(missingKey)) {
            prompts.setSkillExtraction(null);
        } else if ("tagMapping".equals(missingKey)) {
            prompts.setTagMapping(null);
        } else if ("jobClassification".equals(missingKey)) {
            prompts.setJobClassification(null);
        } else if ("aiCollaboration".equals(missingKey)) {
            prompts.setAiCollaboration(null);
        } else if ("enterpriseMarking".equals(missingKey)) {
            prompts.setEnterpriseMarking(null);
        } else {
            prompts.setAdjustmentSuggestion(null);
        }

        assertThatThrownBy(prompts::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ai.prompts." + missingKey)
                .hasMessageContaining("缺失或为空");
    }

    @Test
    @DisplayName("[T150][plan.md#3.4 提示词存储] 提示词为空白字符串 → 启动失败显式")
    void blankValue_shouldFailStartupExplicitly() {
        AiPromptProperties prompts = SyntheticAiPrompts.properties();
        prompts.setTagMapping("   ");

        assertThatThrownBy(prompts::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ai.prompts.tagMapping")
                .hasMessageContaining("缺失或为空");
    }

    @Test
    @DisplayName("[T150][plan.md#3.4 提示词存储] 缺少 {dynamicJson} 占位符 → 启动失败显式")
    void missingDynamicJsonPlaceholder_shouldFailStartupExplicitly() {
        AiPromptProperties prompts = SyntheticAiPrompts.properties();
        prompts.setFieldMapping("你是字段映射专家。");

        assertThatThrownBy(prompts::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ai.prompts.fieldMapping")
                .hasMessageContaining("{dynamicJson}");
    }

    @Test
    @DisplayName("[T150][plan.md#3.4 提示词存储] 调整建议缺少 {JSON} 占位符 → 启动失败显式")
    void missingJsonPlaceholder_shouldFailStartupExplicitly() {
        AiPromptProperties prompts = SyntheticAiPrompts.properties();
        prompts.setAdjustmentSuggestion("你是职业教育课程体系分析师。");

        assertThatThrownBy(prompts::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ai.prompts.adjustmentSuggestion")
                .hasMessageContaining("{JSON}");
    }

    @Test
    @DisplayName("[T150][plan.md#3.4 提示词存储] 多键违规时一次性全部显式暴露")
    void multipleViolations_shouldAllBeReported() {
        AiPromptProperties prompts = SyntheticAiPrompts.properties();
        prompts.setFieldMapping(null);
        prompts.setJobClassification("你是岗位职责分类助手。");

        assertThatThrownBy(prompts::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ai.prompts.fieldMapping")
                .hasMessageContaining("ai.prompts.jobClassification");
    }
}
