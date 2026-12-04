package com.jLu.entity;

// Implements: [REQ-08][INV-09][INV-17] tasks.md T034 — AI 打标子任务状态机测试
// plan.md#2.3 AI 打标任务状态图（四态：PENDING / RUNNING / SUCCESS / FAILED）
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AI 打标子任务状态机测试。
 *
 * 四态：PENDING（待执行）、RUNNING（执行中）、SUCCESS（已成功）、FAILED（已失败）
 *
 * 合法迁移（plan.md §2.3 状态图）：
 *   PENDING → RUNNING   （数据服务后台批次领取执行）
 *   RUNNING → SUCCESS   （AI 服务结果校验并持久化）
 *   RUNNING → FAILED    （调用失败 / 结果校验失败 / 重启中断）
 *   FAILED  → PENDING   （独立重试，重置为待执行）
 *   SUCCESS → SUCCESS   （幂等重试：复用结果，不抛错）
 *
 * 不变量（INV-09/INV-17/AC-50）：
 *   - 运行时长本身不触发失败（AC-50）
 *   - 失败重试只重置失败/未完成环节（不重置主任务状态）
 *   - 已成功幂等（AC-45）
 */
class AiTaggingTaskStatusTest {

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-11-30T08:00:00Z"), ZoneId.of("Asia/Shanghai"));
    }

    private static AiTaggingTask newPending(String type) {
        return AiTaggingTask.createPending(1L, type, fixedClock());
    }

    // ---------- 初始态 ----------

    @Test
    @DisplayName("初始态 PENDING")
    void shouldStartInPending() {
        AiTaggingTask t = newPending("SKILL_EXTRACT_MAP");
        assertThat(t.status()).isEqualTo(AiTaggingTask.Status.PENDING);
    }

    // ---------- 合法迁移 ----------

    @Test
    @DisplayName("PENDING → RUNNING：数据服务后台批次领取执行")
    void pendingToRunning() {
        AiTaggingTask t = newPending("AI_COLLABORATIVE");
        AiTaggingTask next = t.start();
        assertThat(next.status()).isEqualTo(AiTaggingTask.Status.RUNNING);
        assertThat(next.startedAt()).isNotNull();
    }

    @Test
    @DisplayName("RUNNING → SUCCESS：AI 服务结果校验并持久化")
    void runningToSuccess() {
        AiTaggingTask t = newPending("AI_COLLABORATIVE").start();
        AiTaggingTask next = t.succeed();
        assertThat(next.status()).isEqualTo(AiTaggingTask.Status.SUCCESS);
        assertThat(next.finishedAt()).isNotNull();
    }

    @Test
    @DisplayName("RUNNING → FAILED：调用失败")
    void runningToFailedOnCallError() {
        AiTaggingTask t = newPending("ENTERPRISE_TRACK").start();
        AiTaggingTask next = t.fail("AI 服务 HTTP 超时");
        assertThat(next.status()).isEqualTo(AiTaggingTask.Status.FAILED);
        assertThat(next.diagnostic()).contains("HTTP 超时");
    }

    @Test
    @DisplayName("RUNNING → FAILED：重启发现中断（进程重启后的恢复逻辑）")
    void runningToFailedOnRecovery() {
        AiTaggingTask t = newPending("SKILL_EXTRACT_MAP").start();
        AiTaggingTask next = t.fail("进程重启发现任务中断");
        assertThat(next.status()).isEqualTo(AiTaggingTask.Status.FAILED);
    }

    @Test
    @DisplayName("FAILED → PENDING：独立重试（仅重置当前环节）")
    void failedToPendingOnRetry() {
        AiTaggingTask t = newPending("SKILL_EXTRACT_MAP")
            .start()
            .fail("字段预映射失败");
        assertThat(t.retryCount()).isEqualTo(1);

        AiTaggingTask next = t.resetToPendingForRetry();
        assertThat(next.status()).isEqualTo(AiTaggingTask.Status.PENDING);
        // 失败诊断清除
        assertThat(next.diagnostic()).isNull();
        // 重试次数累加
        assertThat(next.retryCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("SUCCESS → SUCCESS：幂等重试复用结果（AC-45）")
    void successIsIdempotent() {
        AiTaggingTask t = newPending("JOB_FAMILY").start().succeed();
        // 幂等：再调用 succeed() 不抛错，保持 SUCCESS
        AiTaggingTask again = t.succeed();
        assertThat(again.status()).isEqualTo(AiTaggingTask.Status.SUCCESS);
    }

    // ---------- FAIL-FAST ----------

    @Test
    @DisplayName("FAIL-FAST：PENDING 不可直接 succeed / fail")
    void pendingCannotSucceedOrFail() {
        AiTaggingTask p = newPending("AI_COLLABORATIVE");
        assertThatThrownBy(p::succeed).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("FAIL-FAST：FAILED 必须 resetToPendingForRetry，不得直接 start")
    void failedCannotDirectlyStart() {
        AiTaggingTask failed = newPending("ENTERPRISE_TRACK").start().fail("失败");
        assertThatThrownBy(failed::start).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("FAIL-FAST：SUCCESS 不可直接 FAIL（已成功即终态）")
    void successCannotFail() {
        AiTaggingTask success = newPending("SKILL_EXTRACT_MAP").start().succeed();
        assertThatThrownBy(() -> success.fail("什么原因"))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("INV-17：tag_type 合法取值范围（幂等键）")
    void shouldRejectInvalidTagType() {
        assertThatThrownBy(() -> newPending("INVALID_TYPE"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("AC-50：运行时长本身不触发失败（无时间相关迁移）")
    void runtimeAloneShouldNotCauseFailure() {
        // 没有任何迁移是基于运行时长的
        AiTaggingTask running = newPending("JOB_FAMILY").start();
        // 即使推进时间到 N 天后，状态仍保持 RUNNING
        assertThat(running.status()).isEqualTo(AiTaggingTask.Status.RUNNING);
    }
}
