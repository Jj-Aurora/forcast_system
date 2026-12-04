package com.jLu.config;

// Implements: [REQ-29] tasks.md T059 — 审计汇总装配（两个同类型审计分片端口显式指名注入）
import com.jLu.client.CourseAuditClient;
import com.jLu.client.DataAuditClient;
import com.jLu.mapper.SysAuditRecordMapper;
import com.jLu.service.AuditService;
import com.jLu.service.support.AuditExporter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 审计汇总服务装配（data/course 两个 AuditShardClient 实现需按名区分，避免注入二义性）。 */
@Configuration
public class AuditServiceConfiguration {

    @Bean
    public AuditService auditService(SysAuditRecordMapper localMapper,
                                     DataAuditClient dataAuditClient,
                                     CourseAuditClient courseAuditClient,
                                     AuditExporter auditExporter) {
        return new AuditService(localMapper, dataAuditClient, courseAuditClient, auditExporter);
    }
}
