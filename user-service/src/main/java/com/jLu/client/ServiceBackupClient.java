package com.jLu.client;

// Implements: [REQ-03] tasks.md T061 — plan.md#3.4 POST /internal/backups 备份/恢复提供方端口
// plan.md#2.7：用户服务仅协调，各服务执行自身备份并返回回执；任一失败则整体标记失败
import java.util.Map;

/** 各服务备份/恢复提供方端口（用户裁决 2026-12-01：客户端先行 + 内存回执）。 */
public interface ServiceBackupClient {

    /** 服务标识（逐服务结果显式，plan.md#3.3）。 */
    String serviceName();

    /** 触发本服务备份，返回回执 {status, message}。 */
    Map<String, Object> backup(Map<String, Object> request);

    /** 按备份号恢复本服务，返回回执 {status, message}。 */
    Map<String, Object> restore(long backupId, Map<String, Object> request);
}
