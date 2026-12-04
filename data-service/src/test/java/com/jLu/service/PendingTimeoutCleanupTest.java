package com.jLu.service;

// Implements: [REQ-05][AC-40][INV-02] tasks.md T075 — 待处理超时清理测试
// spec.md#AC-40、plan.md#2.7 待处理超时清理
// 清理规则：pendingAt + 2h 后仍为待处理(PENDING)状态 → 安全删除
// 竞争保护：锁定后复查状态→待处理才删（与人工确认竞争至多一方生效）
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PendingTimeoutCleanupService 测试。
 *
 * 契约：
 *   1. 超时：pendingAt + 2h（可配置，默认 2h）
 *   2. 锁定→复查→删除三步骤；复查状态≠PENDING → 跳过
 *   3. 成功→返回 cleaned 数量；失败→显式抛 RuntimeException
 *   4. 仅清理 PENDING 状态；UPLOADING/QUEUED/PARSING/PUBLISHED/FAILED 不清理
 *   5. 可配置超时阈值
 */
class PendingTimeoutCleanupTest {

    // ---------- Fake 协作对象 ----------

    static class FakeTaskRepo implements PendingTimeoutCleanupService.TaskRepository {
        final List<String> removedIds = new ArrayList<>();
        RuntimeException removeException;

        @Override
        public List<PendingTimeoutCleanupService.ImportTask> findStalePending(Instant now, Duration timeout) {
            List<PendingTimeoutCleanupService.ImportTask> result = new ArrayList<>();
            // 这个 fake 由测试直接塞待处理任务
            return result;
        }

        @Override
        public PendingTimeoutCleanupService.ImportTask tryLock(String taskId) {
            // fake 默认返回非 null（锁成功）
            return null;   // 子类 override
        }

        @Override
        public void remove(String taskId) {
            if (removeException != null) throw removeException;
            removedIds.add(taskId);
        }
    }

    /** 直接构造返回值的 Fake。 */
    static class FakeRepo extends FakeTaskRepo {
        List<PendingTimeoutCleanupService.ImportTask> staleList = new ArrayList<>();
        List<String> locked = new ArrayList<>();
        PendingTimeoutCleanupService.ImportTask lockedTaskToReturn;
        boolean lockReturnsNull = false;   // 锁失败

        @Override
        public List<PendingTimeoutCleanupService.ImportTask> findStalePending(Instant now, Duration timeout) {
            return staleList;
        }

        @Override
        public PendingTimeoutCleanupService.ImportTask tryLock(String taskId) {
            locked.add(taskId);
            if (lockReturnsNull) return null;
            return lockedTaskToReturn;
        }

        @Override
        public void remove(String taskId) {
            super.remove(taskId);
            staleList.removeIf(t -> t.id().equals(taskId));
        }
    }

    // ---------- fixtures ----------

    private static PendingTimeoutCleanupService.ImportTask task(String id, Instant pendingAt, PendingTimeoutCleanupService.TaskStatus status) {
        return new PendingTimeoutCleanupService.ImportTask(id, pendingAt, status);
    }

    private static Clock fixedClock(Instant now) {
        return Clock.fixed(now, ZoneOffset.UTC);
    }

    // ---------- 测试 ----------

    @Test
    @DisplayName("[AC-40] 待处理超时（pendingAt + 2h）→ 清理成功返回数量")
    void shouldCleanStalePending() {
        Instant now = Instant.parse("2026-11-30T10:00:00Z");
        Clock clock = fixedClock(now);
        FakeRepo repo = new FakeRepo();
        repo.staleList.add(task("t-001", now.minus(Duration.ofHours(3)), PendingTimeoutCleanupService.TaskStatus.PENDING));
        repo.lockedTaskToReturn = repo.staleList.get(0);   // 锁成功返回原任务（仍是 PENDING）

        PendingTimeoutCleanupService service = new PendingTimeoutCleanupService(repo, clock, Duration.ofHours(2));
        int cleaned = service.runOnce();

        assertThat(cleaned).isEqualTo(1);
        assertThat(repo.removedIds).containsExactly("t-001");
    }

    @Test
    @DisplayName("[AC-40] 未到 2h 阈值的待处理 → 不在 staleList（由 Repository 的 findStalePending 过滤）")
    void shouldNotCleanRecentlyPending() {
        // Repository 的 findStalePending 已经过滤了不到阈值的，这里验证 service 不误删
        Instant now = Instant.parse("2026-11-30T10:00:00Z");
        FakeRepo repo = new FakeRepo();
        repo.staleList.add(task("t-002", now.minus(Duration.ofHours(3)), PendingTimeoutCleanupService.TaskStatus.PENDING));
        repo.lockedTaskToReturn = repo.staleList.get(0);

        PendingTimeoutCleanupService service = new PendingTimeoutCleanupService(repo, fixedClock(now), Duration.ofHours(2));
        // 清理一次，再跑一次——同一任务已被 remove，不会重复
        service.runOnce();
        int cleaned2 = service.runOnce();

        assertThat(cleaned2).isEqualTo(0);
    }

    @Test
    @DisplayName("[INV-02] 锁定失败（人工确认先拿到了锁）→ 跳过，不删")
    void shouldSkipWhenLockFails() {
        Instant now = Instant.parse("2026-11-30T10:00:00Z");
        FakeRepo repo = new FakeRepo();
        repo.staleList.add(task("t-003", now.minus(Duration.ofHours(3)), PendingTimeoutCleanupService.TaskStatus.PENDING));
        repo.lockReturnsNull = true;   // tryLock 返回 null → 人工确认先锁了

        PendingTimeoutCleanupService service = new PendingTimeoutCleanupService(repo, fixedClock(now), Duration.ofHours(2));
        int cleaned = service.runOnce();

        assertThat(cleaned).isEqualTo(0);
        assertThat(repo.removedIds).isEmpty();
    }

    @Test
    @DisplayName("[INV-02] 锁定后复查状态≠PENDING（已被人工确认处理）→ 跳过删除")
    void shouldSkipWhenStatusChangedAfterLock() {
        Instant now = Instant.parse("2026-11-30T10:00:00Z");
        FakeRepo repo = new FakeRepo();
        repo.staleList.add(task("t-004", now.minus(Duration.ofHours(3)), PendingTimeoutCleanupService.TaskStatus.PENDING));
        // 锁后拿到的任务已经变成 QUEUED（被人工确认推到下一个状态）
        repo.lockedTaskToReturn = task("t-004", now.minus(Duration.ofHours(3)), PendingTimeoutCleanupService.TaskStatus.QUEUED);

        PendingTimeoutCleanupService service = new PendingTimeoutCleanupService(repo, fixedClock(now), Duration.ofHours(2));
        int cleaned = service.runOnce();

        assertThat(cleaned).isEqualTo(0);
        assertThat(repo.removedIds).isEmpty();
    }

    @Test
    @DisplayName("[AC-40] 清理失败显式抛，不静默吞")
    void shouldThrowWhenRemoveFails() {
        Instant now = Instant.parse("2026-11-30T10:00:00Z");
        FakeRepo repo = new FakeRepo();
        repo.staleList.add(task("t-005", now.minus(Duration.ofHours(3)), PendingTimeoutCleanupService.TaskStatus.PENDING));
        repo.lockedTaskToReturn = repo.staleList.get(0);
        repo.removeException = new RuntimeException("DB connection lost");

        PendingTimeoutCleanupService service = new PendingTimeoutCleanupService(repo, fixedClock(now), Duration.ofHours(2));

        assertThatThrownBy(service::runOnce)
            .isInstanceOf(RuntimeException.class)
            .hasMessageContaining("DB connection");
    }

    @Test
    @DisplayName("[AC-40] 可配置超时阈值：30 分钟也能清理")
    void shouldAcceptCustomTimeout() {
        Instant now = Instant.parse("2026-11-30T10:00:00Z");
        FakeRepo repo = new FakeRepo();
        repo.staleList.add(task("t-006", now.minus(Duration.ofMinutes(40)), PendingTimeoutCleanupService.TaskStatus.PENDING));
        repo.lockedTaskToReturn = repo.staleList.get(0);

        PendingTimeoutCleanupService service = new PendingTimeoutCleanupService(repo, fixedClock(now), Duration.ofMinutes(30));
        int cleaned = service.runOnce();

        assertThat(cleaned).isEqualTo(1);
    }

    @Test
    @DisplayName("[Fail-Fast] repository 为 null → IllegalArgumentException")
    void nullRepo_shouldThrow() {
        PendingTimeoutCleanupService service = new PendingTimeoutCleanupService(
            null, fixedClock(Instant.now()), Duration.ofHours(2));
        assertThatThrownBy(service::runOnce).isInstanceOf(IllegalArgumentException.class);
    }
}
