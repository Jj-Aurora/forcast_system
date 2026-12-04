package com.jLu.client;

// Implements: [REQ-03] tasks.md T061/T511 — plan.md#3.4 数据服务 POST /internal/backups（用户裁决 2026-12-01）
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Map;

/** 数据服务备份/恢复提供方（plan.md#3.4）。 */
@FeignClient(name = "data-service", contextId = "dataBackupClient")
public interface DataBackupClient extends ServiceBackupClient {

    @Override
    default String serviceName() {
        return "data-service";
    }

    @Override
    @PostMapping("/internal/backups")
    Map<String, Object> backup(@RequestBody Map<String, Object> request);

    @Override
    @PostMapping("/internal/backups/{backupId}/restore")
    Map<String, Object> restore(@PathVariable("backupId") long backupId,
                                @RequestBody Map<String, Object> request);
}
