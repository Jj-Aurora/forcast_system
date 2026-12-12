package com.jLu.service;

// Implements: [REQ-04][REQ-07][AC-05][AC-42] plan.md#2.7 后台领取驱动 — 导入队列调度单元测试
// plan.md#2.7：数据服务按创建顺序从持久化队列单消费者领取执行权（串行解析）、AI 批次领取（条件更新领取）
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ImportQueueScheduler（plan.md#2.7 后台领取驱动）单元测试。
 *
 * 覆盖场景：
 *   1. 持续领取串行解析队列直到排空（AC-05 全程状态可见依赖解析推进）
 *   2. 解析领取抛错不阻断打标领取（任务已由队列标记 FAILED 并留诊断，调度线程存活）
 *   3. 打标领取抛错终止本轮领取、不热循环（下一调度节奏再试）
 *   4. 已处理任务自动启动分析后进入打标领取（plan.md#2.7 自动启动）
 */
class ImportQueueSchedulerTest {

    private final ImportParsingQueue parsingQueue = mock(ImportParsingQueue.class);
    private final AiTaggingOrchestrationService tagging = mock(AiTaggingOrchestrationService.class);

    private ImportQueueScheduler scheduler() {
        return new ImportQueueScheduler(parsingQueue, tagging);
    }

    @Test
    @DisplayName("持续领取串行解析队列、自动启动分析与打标队列直到各自排空（plan.md#2.7 后台批次领取）")
    void dispatch_shouldClaimBothQueuesUntilExhausted() {
        when(parsingQueue.processNext()).thenReturn(true, true, false);
        when(tagging.startNextAnalysis()).thenReturn(true, false);
        when(tagging.processNext()).thenReturn(true, false);

        scheduler().dispatch();

        verify(parsingQueue, times(3)).processNext();
        verify(tagging, times(2)).startNextAnalysis();
        verify(tagging, times(2)).processNext();
    }

    @Test
    @DisplayName("解析领取抛错仍继续打标领取，调度线程不被异常终止（AC-42 打标子任务独立推进）")
    void dispatch_shouldContinueToTaggingWhenParsingThrows() {
        when(parsingQueue.processNext()).thenThrow(new RuntimeException("解析失败"));
        when(tagging.processNext()).thenReturn(false);

        assertThatCode(() -> scheduler().dispatch()).doesNotThrowAnyException();
        verify(tagging, times(1)).processNext();
    }

    @Test
    @DisplayName("打标领取抛错终止本轮领取、不热循环重试（失败显式、下轮再试）")
    void dispatch_shouldBreakTaggingDrainOnException() {
        when(parsingQueue.processNext()).thenReturn(false);
        when(tagging.processNext()).thenReturn(true).thenThrow(new RuntimeException("AI 调用失败"));

        assertThatCode(() -> scheduler().dispatch()).doesNotThrowAnyException();
        verify(tagging, times(2)).processNext();
    }

    @Test
    @DisplayName("自动启动分析抛错不终止调度线程，仍继续打标领取（plan.md#2.7 失败显式、下轮再试）")
    void dispatch_shouldContinueToTaggingWhenAutoStartThrows() {
        when(parsingQueue.processNext()).thenReturn(false);
        when(tagging.startNextAnalysis()).thenThrow(new RuntimeException("启动失败"));
        when(tagging.processNext()).thenReturn(false);

        assertThatCode(() -> scheduler().dispatch()).doesNotThrowAnyException();
        verify(tagging, times(1)).processNext();
    }
}
