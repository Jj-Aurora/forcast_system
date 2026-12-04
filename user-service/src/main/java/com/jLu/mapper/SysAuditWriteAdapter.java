package com.jLu.mapper;

import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.AuditRecorder.AuditRecord;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * SysAuditWriteAdapter — AuditRecord → sys_audit_record 字段映射适配器
 * Implements: [ENTITY-05] [REQ-29] — tasks.md T057
 * 设计要点：AuditRecord 8 字段 ↔ DB 8 列，做以下转换：
 * - scope / result → DB 无列 → 丢弃（审计分片不记录数据范围和结果枚举，仅 detail JSON 内嵌）
 * - operationType → action（原样存入 VARCHAR）+ audit_type（映射到 ENUM LOGIN/LOGOUT/SYSTEM_OP）
 * - targetId / actor（String）→ DB BIGINT 列（解析失败存 null）
 * - timestamp(Instant) → created_at(LocalDateTime)
 */
@Component
public class SysAuditWriteAdapter implements AuditRecorder.RecordWriter {

    private final SysAuditRecordMapper mapper;

    public SysAuditWriteAdapter(SysAuditRecordMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void write(AuditRecord record) {
        // actor → user_id（尝试解析 Long）+ username（原样存快照）
        Long userId = tryParseLong(record.actor());
        String username = record.actor();

        // operationType → audit_type ENUM 映射 + action 原样存
        String auditType = mapAuditType(record.operationType());
        String action = record.operationType();

        // targetId (String) → target_id (BIGINT)
        Long targetId = tryParseLong(record.targetId());

        // timestamp → LocalDateTime
        LocalDateTime createdAt = LocalDateTime.ofInstant(
                record.timestamp(), ZoneId.systemDefault());

        mapper.insert(
                userId, username, auditType, action,
                record.targetType(), targetId,
                record.detail(), createdAt
        );
    }

    /** operationType → audit_type ENUM(LOGIN/LOGOUT/SYSTEM_OP) */
    private String mapAuditType(String operationType) {
        if (operationType == null) return "SYSTEM_OP";
        String upper = operationType.toUpperCase();
        if (upper.startsWith("LOGIN")) return "LOGIN";
        if (upper.startsWith("LOGOUT")) return "LOGOUT";
        return "SYSTEM_OP";
    }

    private Long tryParseLong(String s) {
        if (s == null || s.isEmpty()) return null;
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return null; }
    }
}
