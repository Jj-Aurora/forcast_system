package com.jLu.entity;

// Implements: [REQ-04] tasks.md T032 — 导入任务六态状态机测试
// plan.md#2.3 核心状态机与生命周期（导入任务与发布）
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 导入任务状态机测试。
 *
 * 六态（db-design.md ENTITY-09 / plan.md §2.3）：
 *   QUEUED（排队中）、PENDING（待处理）、PROCESSED（已处理）、
 *   ANALYZING（分析中）、COMPLETED（已完成）、FAILED（失败）
 *
 * 合法迁移（plan.md §2.3 状态图）：
 *   QUEUED    → PENDING（获得执行权、解析/分批入库/预映射完成）
 *   QUEUED    → FAILED  （文件解析或暂存失败）
 *   PENDING   → PROCESSED（人工确认、校验与判重成功）
 *   PENDING   → FAILED   （必填字段无法映射且用户放弃）
 *   PROCESSED → ANALYZING（自动启动异步打标与分析）
 *   ANALYZING → COMPLETED（全部 AI 成功 + 原子自动发布）
 *   ANALYZING → FAILED   （任一 AI 环节失败）
 *   FAILED    → ANALYZING（仅重试失败或未完成 AI 环节）
 *
 * 不变量：
 *   - PENDING 迁移时记录 pendingAt
 *   - 非法迁移显式抛错，不静默（FAIL-FAST）
 */
class ImportTaskStatusTest {

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-11-30T08:00:00Z"), ZoneId.of("Asia/Shanghai"));
    }

    private static ImportTask newQueuedTask() {
        return ImportTask.createQueued("TASK-001", fixedClock());
    }

    // ---------- 初始态 ----------

    @Test
    @DisplayName("QUEUED 是初始态")
    void shouldStartInQueued() {
        ImportTask t = newQueuedTask();
        assertThat(t.status()).isEqualTo(ImportTask.Status.QUEUED);
    }

    // ---------- 合法迁移 ----------

    @Test
    @DisplayName("QUEUED → PENDING：获得执行权并完成解析/暂存/预映射，记录 pendingAt")
    void queuedToPending() {
        ImportTask t = newQueuedTask();
        ImportTask next = t.obtainExecutionAndPreprocess();
        assertThat(next.status()).isEqualTo(ImportTask.Status.PENDING);
        assertThat(next.pendingAt()).isNotNull();
    }

    @Test
    @DisplayName("QUEUED → FAILED：文件解析失败")
    void queuedToFailedParseError() {
        ImportTask t = newQueuedTask();
        ImportTask next = t.fail("文件解析失败：不是有效的 Excel/CSV");
        assertThat(next.status()).isEqualTo(ImportTask.Status.FAILED);
        assertThat(next.diagnostic()).contains("文件解析失败");
    }

    @Test
    @DisplayName("PENDING → PROCESSED：人工确认、校验与判重成功")
    void pendingToProcessed() {
        ImportTask t = newQueuedTask().obtainExecutionAndPreprocess();
        ImportTask next = t.confirmAndProcess();
        assertThat(next.status()).isEqualTo(ImportTask.Status.PROCESSED);
    }

    @Test
    @DisplayName("PENDING → FAILED：必填字段无法映射且用户放弃")
    void pendingToFailedOnGiveUp() {
        ImportTask t = newQueuedTask().obtainExecutionAndPreprocess();
        ImportTask next = t.fail("必填字段无法映射：company 缺失");
        assertThat(next.status()).isEqualTo(ImportTask.Status.FAILED);
    }

    @Test
    @DisplayName("PROCESSED → ANALYZING：自动启动异步打标")
    void processedToAnalyzing() {
        ImportTask t = newQueuedTask()
            .obtainExecutionAndPreprocess()
            .confirmAndProcess();
        ImportTask next = t.startAnalysis();
        assertThat(next.status()).isEqualTo(ImportTask.Status.ANALYZING);
    }

    @Test
    @DisplayName("ANALYZING → COMPLETED：全部 AI 成功 + 原子自动发布")
    void analyzingToCompleted() {
        ImportTask t = newQueuedTask()
            .obtainExecutionAndPreprocess()
            .confirmAndProcess()
            .startAnalysis();
        ImportTask next = t.markAllAnalysesSuccessfulAndComplete();
        assertThat(next.status()).isEqualTo(ImportTask.Status.COMPLETED);
        assertThat(next.completedAt()).isNotNull();
    }

    @Test
    @DisplayName("ANALYZING → FAILED：任一 AI 环节失败")
    void analyzingToFailed() {
        ImportTask t = newQueuedTask()
            .obtainExecutionAndPreprocess()
            .confirmAndProcess()
            .startAnalysis();
        ImportTask next = t.fail("技能抽取环节失败：HTTP 超时");
        assertThat(next.status()).isEqualTo(ImportTask.Status.FAILED);
    }

    @Test
    @DisplayName("FAILED → ANALYZING：仅重试失败或未完成的 AI 环节")
    void failedToAnalyzingOnRetry() {
        ImportTask t = newQueuedTask()
            .obtainExecutionAndPreprocess()
            .confirmAndProcess()
            .startAnalysis()
            .fail("AI 协同判定环节失败");
        ImportTask next = t.retryAnalysis();
        assertThat(next.status()).isEqualTo(ImportTask.Status.ANALYZING);
    }

    // ---------- 非法迁移（FAIL-FAST）----------

    @Test
    @DisplayName("FAIL-FAST：COMPLETED 不可再迁移（终态幂等）")
    void completedShouldBeTerminal() {
        ImportTask completed = newQueuedTask()
            .obtainExecutionAndPreprocess()
            .confirmAndProcess()
            .startAnalysis()
            .markAllAnalysesSuccessfulAndComplete();

        // 任何操作都显式失败
        assertThatThrownBy(completed::startAnalysis).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> completed.fail("任意失败")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(completed::retryAnalysis).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("FAIL-FAST：PENDING 必须先人工确认才能进入 ANALYZING，不得跳过 PROCESSED")
    void pendingCannotGoDirectlyToAnalyzing() {
        ImportTask pending = newQueuedTask().obtainExecutionAndPreprocess();
        assertThatThrownBy(pending::startAnalysis).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("FAIL-FAST：FAILED 必须重试才能回到 ANALYZING，不得跳过")
    void failedCannotGoDirectlyToCompleted() {
        ImportTask failed = newQueuedTask().fail("解析失败");
        assertThatThrownBy(failed::markAllAnalysesSuccessfulAndComplete)
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("FAIL-FAST：QUEUED 不得人工确认")
    void queuedCannotBeConfirmed() {
        ImportTask queued = newQueuedTask();
        assertThatThrownBy(queued::confirmAndProcess).isInstanceOf(IllegalStateException.class);
    }
}
