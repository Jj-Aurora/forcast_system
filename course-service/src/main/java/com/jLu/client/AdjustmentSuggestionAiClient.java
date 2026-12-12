package com.jLu.client;

// Implements: [REQ-24][AC-30] tasks.md T138 — AI 建议生成 Feign 客户端
// ai-service 被调端点：POST /internal/ai/adjustment-suggestions（plan.md#3.4 内部 API 表
//   建议生成提示词契约；请求含分析依据周期 analysis_period（必填）、目标课程体系、建议范围、补充说明
//   与调用方数据快照；契约 contracts/internal-ai-adjustment-suggestions.sample.json）。
// 响应每条含 recommendedType/recommendedTypeCode/level(HIGH|MEDIUM|LOW)/title/desc/accordingTo。
// 范式参考 client/StandardTagExistenceClient.java。
import com.jLu.dto.AdjustmentSuggestionItem;
import com.jLu.dto.AdjustmentSuggestionRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

@FeignClient(name = "ai-service", contextId = "adjustmentSuggestionAiClient", path = "/internal/ai",
        configuration = AiServiceTimeoutConfig.class)
public interface AdjustmentSuggestionAiClient {

    /** 调用 AI 生成专业调整建议（10~14 条，每条范围/优先级/依据，plan.md#3.4 契约）。 */
    @PostMapping("/adjustment-suggestions")
    List<AdjustmentSuggestionItem> generate(@RequestBody AdjustmentSuggestionRequest request);
}
