package com.jLu.client;

// Implements: [REQ-29] tasks.md T059 — plan.md#3.4 GET /internal/audit/logs 审计分片端口
// plan.md#2.6：数据/课程服务返回授权范围内的本地审计分片；失败不得返回空成功
import java.util.List;
import java.util.Map;

/**
 * 数据/课程服务本地审计分片读取端口。
 * <p>
 * 查询条件原样透传（from/to 保留原始字符串，避免时间往返失真）；
 * 分片行键与 user_db.sys_audit_record 列同形（snake_case）。
 */
public interface AuditShardClient {

    List<Map<String, Object>> queryLogs(String operator, String action, String targetType, String from, String to);
}
