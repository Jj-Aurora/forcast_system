package com.jLu.client;

// Implements: [REQ-03] tasks.md T061 — 用户服务自身备份提供方（用户裁决 2026-12-01 客户端先行+内存回执）
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 用户服务本地备份/恢复提供方：触发即返回回执。
 * <p>
 * 实际 mysqldump 与异地存放属运维边界（db-design.md 备份说明）；
 * RPO≤24h/RTO≤8h 由 Phase 7 恢复演练验证（tasks.md T508）。
 */
@Component
public class UserDbBackupClient implements ServiceBackupClient {

    @Override
    public String serviceName() {
        return "user-service";
    }

    @Override
    public Map<String, Object> backup(Map<String, Object> request) {
        return receipt("用户服务备份已触发（dump 由运维备份脚本执行）");
    }

    @Override
    public Map<String, Object> restore(long backupId, Map<String, Object> request) {
        return receipt("用户服务恢复已触发（restore 由运维备份脚本执行）");
    }

    private static Map<String, Object> receipt(String message) {
        Map<String, Object> receipt = new LinkedHashMap<String, Object>();
        receipt.put("status", "TRIGGERED");
        receipt.put("message", message);
        return receipt;
    }
}
