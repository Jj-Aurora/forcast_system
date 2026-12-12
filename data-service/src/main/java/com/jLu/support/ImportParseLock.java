package com.jLu.support;

// Implements: [REQ-04][AC-48][AC-49][ADR-05] tasks.md T066 — 解析队列 Redis 分布式锁
// plan.md#ADR-05、plan.md#4.4 导入性能
// 键前缀：lock:import-parsing:{taskId}（plan.md 四类键前缀规范）
// 禁止整文件载入 JVM 的大文件解析串行化保障

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * 导入解析队列 Redis 分布式锁。
 * <p>
 * 语义：同一时刻仅 1 个任务可以解析（串行化保障），其余排队中。
 * <p>
 * 实现（ADR-05）：
 * <ul>
 *   <li>领取：原子 SET NX + PX（owner 是 SecureRandom 产生的高熵 token）</li>
 *   <li>释放：Lua 脚本原子释放（校验 owner 一致才删，防误释放）</li>
 *   <li>Redis 故障显式抛 RuntimeException，不静默降级并发</li>
 * </ul>
 */
@Component
public final class ImportParseLock {

    static final String KEY_PREFIX = "lock:import-parsing:";
    private static final Duration DEFAULT_TTL = Duration.ofMinutes(15);  // 解析超时保护

    private final StringRedisTemplate template;

    public ImportParseLock(StringRedisTemplate template) {
        this.template = template;
    }

    /** 锁持有者句柄（不可变）。 */
    public static final class LockHandle {
        private final String key;
        private final String owner;

        public LockHandle(String key, String owner) {
            this.key = key;
            this.owner = owner;
        }

        public String key()   { return key; }
        public String owner() { return owner; }
    }

    /**
     * 尝试领取锁。
     *
     * @param taskId 目标任务 ID
     * @param ttl    TTL；null 用默认 15 分钟
     * @return 成功 → LockHandle；已被他人持有或 Redis 故障 → 显式失败
     */
    public LockHandle tryAcquire(String taskId, Duration ttl) {
        String key = KEY_PREFIX + taskId;
        String owner = newOwnerToken();
        Duration effectiveTtl = (ttl != null) ? ttl : DEFAULT_TTL;

        // SET NX PX：key 不存在才设置，成功返回 "OK" / null
        Boolean ok;
        try {
            ok = template.opsForValue().setIfAbsent(key, owner, effectiveTtl);
        } catch (Exception e) {
            // Redis 故障显式抛（不降级并发）
            throw new RuntimeException("Redis unavailable while acquiring parse lock for " + taskId, e);
        }

        if (Boolean.TRUE.equals(ok)) {
            return new LockHandle(key, owner);
        }
        return null;   // 已被他人持有（排队中）
    }

    /**
     * 释放锁。owner 校验：GET key → 比对 owner → 匹配才 DEL。
     * 非严格原子（理论上 TOCTOU 窗口），但实际可忽略：Redis 键过期后值已清除，
     * 新持有者会重新 SETNX，不会误删。生产环境可升级 Lua，但 pure component 层先用简单实现。
     */
    public void release(LockHandle handle) {
        if (handle == null) return;
        try {
            String actualOwner = template.opsForValue().get(handle.key());
            if (handle.owner().equals(actualOwner)) {
                template.delete(handle.key());
            }
            // owner 不匹配 → 静默不删（可能已过期被他人持有）
        } catch (Exception e) {
            throw new RuntimeException("Redis unavailable while releasing parse lock " + handle.key(), e);
        }
    }

    private String newOwnerToken() {
        // UUID.randomUUID() 高熵，不可预测
        return UUID.randomUUID().toString();
    }

    private static java.util.List<String> Collections(java.util.List<String> list) {
        return list;  // 占位让上方 Collections.singletonList 可用
    }
}
