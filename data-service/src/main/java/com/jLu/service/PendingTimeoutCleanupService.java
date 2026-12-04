package com.jLu.service;

// Implements: [REQ-05][AC-40][INV-02] tasks.md T076 — 待处理超时清理服务
// spec.md#AC-40、plan.md#2.7 待处理超时清理
// 纯业务组件：依赖注入 TaskRepository（抽象持久化）+ Clock（可固定）+ Duration（可配置）
// 清理规则：findStalePending → tryLock → 复查状态 → remove（任何环节失败跳过当前，continue 下一个）

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 待处理(PENDING)状态任务超时清理。
 * <p>
 * 清理三步骤（与人工确认竞争至多一方生效，INV-02）：
 * <ol>
 *   <li>findStalePending(now, timeout) — Repository 层面按时间+状态过滤，仅返回已超时且仍为 PENDING 的</li>
 *   <li>tryLock(id) — 乐观锁/行锁；返回 null 表示人工确认先拿到了锁，跳过</li>
 *   <li>复查状态 — 锁后再读一遍状态≠PENDING → 跳过（人工确认已推进状态）</li>
 *   <li>remove(id) — 删除（临时文件、未发布暂存记录也由 Repository 内部处理）</li>
 * </ol>
 */
public final class PendingTimeoutCleanupService {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofHours(2);

    private final TaskRepository repo;
    private final Clock clock;
    private final Duration timeout;

    public PendingTimeoutCleanupService(TaskRepository repo, Clock clock) {
        this(repo, clock, DEFAULT_TIMEOUT);
    }

    public PendingTimeoutCleanupService(TaskRepository repo, Clock clock, Duration timeout) {
        this.repo = repo;
        this.clock = clock;
        this.timeout = timeout;
    }

    /**
     * 执行一次清理。
     *
     * @return 成功清理的任务数量
     * @throws IllegalArgumentException repo 为 null
     * @throws RuntimeException         Repository 层错误显式抛出（不静默吞）
     */
    public int runOnce() {
        if (repo == null) throw new IllegalArgumentException("TaskRepository must not be null");

        int cleaned = 0;
        Instant now = clock.instant();

        List<ImportTask> stale = repo.findStalePending(now, timeout);
        if (stale == null || stale.isEmpty()) return 0;

        // 防御性 copy：repo.remove 可能影响原始列表（生产环境 DB 不会，但安全起见）
        for (ImportTask task : new ArrayList<>(stale)) {
            // tryLock 竞争：人工确认可能已先拿到锁
            ImportTask locked = repo.tryLock(task.id());
            if (locked == null) continue;   // 竞争失败，跳过

            // 复查状态：锁后确认仍为 PENDING（人工确认可能已推进状态）
            if (!locked.status().shouldBeCleaned()) continue;

            // 删除（Repository 内部负责级联删临时文件/暂存记录）
            repo.remove(task.id());
            cleaned++;
        }

        return cleaned;
    }

    // ---------- 协作接口 ----------

    /** 导入任务状态（对应 data-service ImportTaskStatus 枚举的子集语义）。 */
    public enum TaskStatus {
        PENDING,     // 待处理：AI 预映射完成，等人工确认 → 超时时清理
        UPLOADING, QUEUED, PARSING,   // 上传/排队/解析中 → 不清理
        PUBLISHED, FAILED;   // 已发布/失败终态 → 不清理

        public boolean shouldBeCleaned() { return this == PENDING; }
    }

    /** 导入任务（超时清理所需最小视图）。 */
    public static final class ImportTask {
        private final String id;
        private final Instant pendingAt;
        private final TaskStatus status;

        public ImportTask(String id, Instant pendingAt, TaskStatus status) {
            this.id = id;
            this.pendingAt = pendingAt;
            this.status = status;
        }

        public String id()                  { return id; }
        public Instant pendingAt()          { return pendingAt; }
        public TaskStatus status()          { return status; }
    }

    /**
     * 持久化抽象。生产实现（T072）注入 MyBatis Mapper 代理；测试注入 Fake。
     */
    public interface TaskRepository {
        /** 返回已超时（pendingAt + timeout ≤ now）且仍为 PENDING 的任务 ID 列表。 */
        List<ImportTask> findStalePending(Instant now, Duration timeout);

        /**
         * 尝试锁定任务（行锁/乐观锁，与人工确认竞争）。
         * @return 成功 → 锁后的任务（含最新状态）；失败 → null
         */
        ImportTask tryLock(String taskId);

        /** 删除任务及关联的临时文件/暂存记录（Repository 内部事务）。 */
        void remove(String taskId);
    }
}
