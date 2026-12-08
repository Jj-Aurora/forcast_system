package com.jLu.support;

// Implements: tasks.md T150 — 控制器测试注入的合成提示词：含测试断言所需契约片段与各契约占位符（{dynamicJson}/{JSON}），
// 只验证提示词装配与替换行为（plan.md#3.4 提示词存储），不复制 plan.md#3.4 契约全文。
import com.jLu.config.AiPromptProperties;

public final class SyntheticAiPrompts {

    private SyntheticAiPrompts() {
    }

    public static AiPromptProperties properties() {
        AiPromptProperties prompts = new AiPromptProperties();
        prompts.setFieldMapping("你是字段映射专家。\n输入：{dynamicJson}");
        prompts.setSkillExtraction("你是岗位标签抽取助手。\n输入JSON数组：{dynamicJson}");
        prompts.setTagMapping("你是标签映射专家。\n输入：{dynamicJson}");
        prompts.setJobClassification("你是岗位职责分类助手。\n{dynamicJson}");
        prompts.setAiCollaboration("你是岗位语义识别助手。\n{dynamicJson}");
        prompts.setEnterpriseMarking("你是行业分类识别助手。\n{dynamicJson}");
        prompts.setAdjustmentSuggestion("你是职业教育课程体系分析师。\n{JSON}");
        return prompts;
    }
}
