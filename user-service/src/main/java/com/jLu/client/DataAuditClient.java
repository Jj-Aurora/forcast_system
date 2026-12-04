package com.jLu.client;

// Implements: [REQ-29] tasks.md T059 — plan.md#3.4 数据服务 GET /internal/audit/logs
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

/** 数据服务审计分片提供方（plan.md#3.4）。 */
@FeignClient(name = "data-service", contextId = "dataAuditClient")
public interface DataAuditClient extends AuditShardClient {

    @Override
    @GetMapping("/internal/audit/logs")
    List<Map<String, Object>> queryLogs(@RequestParam("operator") String operator,
                                       @RequestParam("action") String action,
                                       @RequestParam("targetType") String targetType,
                                       @RequestParam("from") String from,
                                       @RequestParam("to") String to);
}
