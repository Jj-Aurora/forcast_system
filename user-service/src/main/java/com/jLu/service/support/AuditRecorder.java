package com.jLu.service.support;

// Implements: [REQ-29][AC-37][INV-15] tasks.md T057 — AuditRecorder（审计记录写入）
// plan.md#2.5/4.3 审计、db-design.md#ENTITY-05 sys_audit_record
// 三分片写入：user-service → user_db.sys_audit_record；data-service → data_db.data_audit_record；course-service → course_db.course_audit_record
// 审计失败显式抛，不吞；与业务事务同提交

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 审计记录写入器（纯业务组件，通过 {@link RecordWriter} 接口注入持久层）。
 * <p>
 * 契约（plan.md §4.3）：
 * <ul>
 *   <li>审计与业务事务同提交（RecordWriter 由业务 Service 注入已参与事务的 Mapper）</li>
 *   <li>审计写入失败显式抛出（FAIL-FAST），不吞、不静默降级</li>
 *   <li>审计员本身的操作同样透明记录</li>
 * </ul>
 *
 * <p>
 * 生产代码：注入 AuditRecorder（构造函数注入具体 Mapper 代理）→ 业务 Service 调用 recorder.record(...)。
 * 单元测试：注入 FakeWriter / Mockito mock 验证调用。
 */
public final class AuditRecorder {

    /** 持久层接口：由 MyBatis Mapper 实现（或测试替身）。 */
    public interface RecordWriter {
        void write(AuditRecord record);
    }

    /** 审计记录（不可变）。 */
    public static final class AuditRecord {
        private final String operationType;    // LOGIN / LOGOUT / PERMISSION_CHECK / CREATE / UPDATE / DELETE / AUDIT_QUERY / ...
        private final String targetType;        // USER / ROLE / PERMISSION / CONFIG / AUDIT_LOG / ...
        private final String targetId;          // 业务主键
        private final String actor;             // 操作账号（userId 或 "system"）
        private final String scope;             // 数据范围（GLOBAL / DEPARTMENT / PERSONAL / CUSTOM）
        private final String detail;            // 详细 JSON（可为 null）
        private final Instant timestamp;        // 事件时间
        private final String result;            // SUCCESS / FAILURE / ALLOWED / DENIED / ...

        AuditRecord(String operationType, String targetType, String targetId,
                    String actor, String scope, String detail,
                    Instant timestamp, String result) {
            this.operationType = Objects.requireNonNull(operationType, "operationType");
            this.targetType = Objects.requireNonNull(targetType, "targetType");
            this.targetId = Objects.requireNonNull(targetId, "targetId");
            this.actor = Objects.requireNonNull(actor, "actor");
            this.scope = Objects.requireNonNull(scope, "scope");
            this.detail = detail;  // 允许 null
            this.timestamp = Objects.requireNonNull(timestamp, "timestamp");
            this.result = Objects.requireNonNull(result, "result");
        }

        public String operationType() { return operationType; }
        public String targetType()     { return targetType; }
        public String targetId()       { return targetId; }
        public String actor()          { return actor; }
        public String scope()          { return scope; }
        public String detail()         { return detail; }
        public Instant timestamp()     { return timestamp; }
        public String result()         { return result; }

        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private String operationType, targetType, targetId, actor, scope, result;
            private String detail;
            private Instant timestamp;

            public Builder operationType(String v) { this.operationType = v; return this; }
            public Builder targetType(String v)   { this.targetType = v;   return this; }
            public Builder targetId(String v)     { this.targetId = v;     return this; }
            public Builder actor(String v)        { this.actor = v;        return this; }
            public Builder scope(String v)        { this.scope = v;        return this; }
            public Builder detail(String v)       { this.detail = v;       return this; }
            public Builder timestamp(Instant v)   { this.timestamp = v;    return this; }
            public Builder result(String v)       { this.result = v;       return this; }

            /** 所有必填字段缺失时抛 IllegalStateException（FAIL-FAST）。 */
            public AuditRecord build() {
                try {
                    return new AuditRecord(operationType, targetType, targetId,
                        actor, scope, detail, timestamp, result);
                } catch (NullPointerException e) {
                    throw new IllegalStateException(
                        "AuditRecord missing required field: " + e.getMessage(), e);
                }
            }
        }
    }

    private final RecordWriter writer;
    private final String serviceName;   // user-service / data-service / course-service

    /**
     * @param writer      持久层实现（生产：MyBatis Mapper 代理；测试：FakeWriter）
     * @param serviceName 服务名（决定目标分片）
     */
    public AuditRecorder(RecordWriter writer, String serviceName) {
        this.writer = Objects.requireNonNull(writer, "writer");
        this.serviceName = Objects.requireNonNull(serviceName, "serviceName");
    }

    /** 单条审计写入；失败显式抛 RuntimeException（FAIL-FAST）。 */
    public void record(AuditRecord record) {
        if (record == null) {
            throw new IllegalArgumentException("audit record must not be null");
        }
        writer.write(record);   // writer 本身负责把数据写到正确分片
    }

    /**
     * 批量审计写入；失败显式抛。
     * 注意：已写入的条目不会自动回滚（由上层业务 Service 通过事务管理整体回滚）。
     */
    public void recordBatch(List<AuditRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        for (AuditRecord r : records) {
            record(r);
        }
    }

    public String serviceName() { return serviceName; }
}
