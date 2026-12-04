package com.jLu.config;

import com.jLu.mapper.SysAuditWriteAdapter;
import com.jLu.service.support.AuditRecorder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * AuditConfig — 审计组件生产注入
 * Implements: [ENTITY-05] [REQ-29] — tasks.md T057
 * 核心契约：AuditRecorder 注入 SysAuditWriteAdapter（implements RecordWriter）
 * 字段转换由 Adapter 层完成（DB 列与 AuditRecord 字段不完全一一对应）
 */
@Configuration
public class AuditConfig {

    /** AuditRecorder — 注入 WriteAdapter（RecordWriter 实现） */
    @Bean
    public AuditRecorder auditRecorder(SysAuditWriteAdapter writeAdapter) {
        return new AuditRecorder(writeAdapter, "user-service");
    }
}

