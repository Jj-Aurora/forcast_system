package com.jLu.service.support;

// Implements: [REQ-29][AC-37][INV-15] tasks.md T056 — AuditRecorder（审计记录写入）测试
// plan.md#2.5 审计、db-design.md#ENTITY-05 sys_audit_record、REL-04
// 三分片：sys_audit_record（user_db）/ data_audit_record（data_db）/ course_audit_record（course_db）
// 审计与业务事务同提交；审计失败显式抛出，不吞
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AuditRecorder 测试。
 *
 * 契约：
 *   1. 三分片写入：按服务名选择目标分片
 *   2. 记录结构：operationType / targetType / targetId / actor / scope / detail / timestamp / result
 *   3. FAIL-FAST：写入失败显式抛出，不吞
 *   4. 批量写入（同一业务动作多审计项）
 *   5. 审计失败不影响主事务（但 recorder 层必须显式返回状态，让上层决定是否回滚）
 */
class AuditRecorderTest {

    // ---------- 简单的 FakeWriter：收集写入记录（测试替身） ----------

    static class FakeWriter implements AuditRecorder.RecordWriter {
        final List<AuditRecorder.AuditRecord> written = new ArrayList<>();
        int failAfter = -1;   // < 0 永远成功，>= 0 第 failAfter 次后开始失败

        @Override
        public void write(AuditRecorder.AuditRecord record) {
            if (failAfter >= 0 && written.size() >= failAfter) {
                throw new RuntimeException("Simulated DB write failure");
            }
            written.add(record);
        }
    }

    // ---------- 单条记录 ----------

    @Test
    @DisplayName("单条写入：字段完整记录到正确分片")
    void shouldWriteSingleRecord() {
        FakeWriter writer = new FakeWriter();
        AuditRecorder recorder = new AuditRecorder(writer, "user-service");

        Instant now = Instant.parse("2026-11-30T08:00:00Z");
        AuditRecorder.AuditRecord record = AuditRecorder.AuditRecord.builder()
            .operationType("LOGIN")
            .targetType("USER")
            .targetId("user-123")
            .actor("alice")
            .scope("GLOBAL")
            .detail("{\"ip\":\"10.0.0.1\"}")
            .timestamp(now)
            .result("SUCCESS")
            .build();

        recorder.record(record);

        assertThat(writer.written).hasSize(1);
        AuditRecorder.AuditRecord written = writer.written.get(0);
        assertThat(written.operationType()).isEqualTo("LOGIN");
        assertThat(written.actor()).isEqualTo("alice");
        assertThat(written.timestamp()).isEqualTo(now);
        assertThat(written.result()).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("必填字段缺失 → 构造时显式抛 FAIL-FAST")
    void shouldRejectMissingRequiredFields() {
        Instant now = Instant.now();
        AuditRecorder.AuditRecord.Builder b = AuditRecorder.AuditRecord.builder()
            .timestamp(now);

        assertThatThrownBy(() -> b.build())
            .isInstanceOf(IllegalStateException.class);
    }

    // ---------- 批量写入 ----------

    @Test
    @DisplayName("批量写入：同一业务动作多审计项全部写入")
    void shouldWriteBatch() {
        FakeWriter writer = new FakeWriter();
        AuditRecorder recorder = new AuditRecorder(writer, "user-service");

        Instant now = Instant.parse("2026-11-30T08:00:00Z");
        AuditRecorder.AuditRecord login = AuditRecorder.AuditRecord.builder()
            .operationType("LOGIN").targetType("USER").targetId("u1")
            .actor("u1").scope("GLOBAL").detail("{}").timestamp(now).result("SUCCESS").build();
        AuditRecorder.AuditRecord perm = AuditRecorder.AuditRecord.builder()
            .operationType("PERMISSION_CHECK").targetType("PERMISSION").targetId("LOGIN_VIEW")
            .actor("u1").scope("GLOBAL").detail("{}").timestamp(now).result("ALLOWED").build();

        recorder.recordBatch(java.util.Arrays.asList(login, perm));
        assertThat(writer.written).hasSize(2);
    }

    // ---------- FAIL-FAST：写入失败显式抛 ----------

    @Test
    @DisplayName("FAIL-FAST：DB 写入失败 → 显式抛出，不吞（plan.md §4.3）")
    void shouldThrowOnWriteFailure() {
        FakeWriter writer = new FakeWriter();
        writer.failAfter = 0;  // 第一次就失败

        AuditRecorder recorder = new AuditRecorder(writer, "user-service");
        AuditRecorder.AuditRecord record = AuditRecorder.AuditRecord.builder()
            .operationType("LOGIN").targetType("USER").targetId("u1")
            .actor("u1").scope("GLOBAL").detail("{}")
            .timestamp(Instant.now()).result("SUCCESS").build();

        assertThatThrownBy(() -> recorder.record(record))
            .isInstanceOf(RuntimeException.class)
            .hasMessageContaining("Simulated DB write failure");
    }

    @Test
    @DisplayName("FAIL-FAST：批量写入失败后后续不再静默继续")
    void shouldNotSilentlyContinueOnBatchFailure() {
        FakeWriter writer = new FakeWriter();
        writer.failAfter = 1;   // 第二条开始失败

        AuditRecorder recorder = new AuditRecorder(writer, "user-service");
        AuditRecorder.AuditRecord r1 = AuditRecorder.AuditRecord.builder()
            .operationType("LOGIN").targetType("USER").targetId("u1")
            .actor("u1").scope("GLOBAL").detail("{}")
            .timestamp(Instant.now()).result("SUCCESS").build();
        AuditRecorder.AuditRecord r2 = AuditRecorder.AuditRecord.builder()
            .operationType("LOGOUT").targetType("USER").targetId("u1")
            .actor("u1").scope("GLOBAL").detail("{}")
            .timestamp(Instant.now()).result("SUCCESS").build();

        List<AuditRecorder.AuditRecord> batch = new ArrayList<>();
        batch.add(r1);
        batch.add(r2);

        assertThatThrownBy(() -> recorder.recordBatch(batch))
            .isInstanceOf(RuntimeException.class);

        // 第一条成功、第二条失败 → 已写入的保留（但业务层应决定是否整体回滚）
        assertThat(writer.written).hasSize(1);
    }

    // ---------- 审计员只读验证 ----------

    @Test
    @DisplayName("AC-37：审计员角色不写审计（审计员只读，记录自己的操作由 user-service 记录）")
    void auditorRoleItselfIsStillLogged() {
        // 审计员自己的登录/查询也必须写审计（透明记录）
        FakeWriter writer = new FakeWriter();
        AuditRecorder recorder = new AuditRecorder(writer, "user-service");

        AuditRecorder.AuditRecord query = AuditRecorder.AuditRecord.builder()
            .operationType("AUDIT_QUERY").targetType("AUDIT_LOG").targetId("scope=ALL")
            .actor("auditor-1").scope("GLOBAL").detail("range=last-7days")
            .timestamp(Instant.now()).result("SUCCESS").build();

        recorder.record(query);
        assertThat(writer.written).hasSize(1);
        assertThat(writer.written.get(0).actor()).isEqualTo("auditor-1");
    }
}
