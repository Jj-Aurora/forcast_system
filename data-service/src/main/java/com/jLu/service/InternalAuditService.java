package com.jLu.service;

// Implements: [REQ-29][AC-37] tasks.md T079/T080 — 数据审计分片内部查询服务
// plan.md#2.6：返回授权范围内本地审计分片；失败不得返回空成功（Fail-Fast，不吞查询故障）
// 消费方契约（T059，AuditShardClient）：查询条件 operator/action/targetType/from/to 原样过滤本地 data_audit_record
// ArchUnit 规则：Controller 不得直接访问 Mapper（controller_mustNotAccessMapperOrClient_directly）
import com.jLu.mapper.DataAuditRecordMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
public class InternalAuditService {

    private final DataAuditRecordMapper auditMapper;

    public InternalAuditService(DataAuditRecordMapper auditMapper) {
        this.auditMapper = auditMapper;
    }

    /**
     * 查询本地审计分片（授权范围内的 data_db.data_audit_record）。
     * <p>
     * Implements: [AC-37] operator/action/targetType/from/to 各维度 null 表示不限；
     * 查询故障由 Mapper 抛出（FAIL-FAST），不吞、不返回空成功冒充完整审计。
     */
    public List<Map<String, Object>> queryLogs(String operator, String action, String targetType,
                                              LocalDateTime from, LocalDateTime to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("from 不得晚于 to：" + from + " > " + to);
        }
        return auditMapper.selectFiltered(operator, action, targetType, from, to);
    }
}
