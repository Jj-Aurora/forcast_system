package com.jLu.controller;

// Implements: [REQ-29][AC-37] tasks.md T144 — 课程服务审计分片内部端点
// 端点：GET /internal/audit/logs —— plan.md#3.4"数据/课程服务审计分片"：返回授权范围内本地审计
//   （course_db.course_audit_record，ENTITY-28）。
// 消费方契约（plan.md#2.6 审计查询/导出）：请求 operator/action/targetType/from/to，
//   响应裸数组 snake_case 行（与 data-service 分片共享样例 contracts/internal-audit-logs.sample.json 同形）；
//   失败不得返回空成功（plan.md#2.6）——分片不可用 → 查询故障显式抛出（500），不伪装 200 空审计。
// internal 路径不对外暴露（plan.md#4.4 内部安全：端口网络受限，无需角色门）；授权范围过滤由消费方按用户数据范围执行。
// ArchUnit: 通过 InternalAuditService 间接访问 Mapper（controller_mustNotAccessMapperOrClient_directly）
import com.jLu.service.InternalAuditService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/internal/audit")
public class InternalAuditController {

    private final InternalAuditService auditService;

    public InternalAuditController(InternalAuditService auditService) {
        this.auditService = auditService;
    }

    /**
     * 查询本地审计分片（授权范围内本地审计）。
     * <p>
     * Implements: [AC-37] operator/action/targetType/from/to 各维度可选过滤；响应为裸数组分片行。
     * 失败显式暴露（查询故障抛出 → 500），不得返回空成功（Fail-Fast）。
     */
    @GetMapping("/logs")
    public ResponseEntity<List<Map<String, Object>>> queryLogs(
            @RequestParam(value = "operator", required = false) String operator,
            @RequestParam(value = "action", required = false) String action,
            @RequestParam(value = "targetType", required = false) String targetType,
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(value = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ResponseEntity.ok(auditService.queryLogs(operator, action, targetType, from, to));
    }
}
