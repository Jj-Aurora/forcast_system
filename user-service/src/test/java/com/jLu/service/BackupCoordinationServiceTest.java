package com.jLu.service;

// Implements: [REQ-03] tasks.md T061 — 备份/恢复协调语义测试（用户服务仅协调、各服务执行自身备份）
// plan.md#2.7：汇总结果；任一失败则整体标记失败；plan.md#3.3：协调结果逐服务显式
// 用户裁决 2026-12-01：客户端先行 + 内存回执（不新增备份表）
import com.jLu.client.ServiceBackupClient;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BackupCoordinationServiceTest {

    private ServiceBackupClient userClient;
    private ServiceBackupClient dataClient;
    private ServiceBackupClient courseClient;
    private BackupCoordinationService service;

    @BeforeEach
    void setUp() {
        userClient = client("user-service");
        dataClient = client("data-service");
        courseClient = client("course-service");
        service = new BackupCoordinationService(Arrays.asList(userClient, dataClient, courseClient));
    }

    private static ServiceBackupClient client(String name) {
        ServiceBackupClient client = mock(ServiceBackupClient.class);
        when(client.serviceName()).thenReturn(name);
        return client;
    }

    private static Map<String, Object> receipt(String status) {
        Map<String, Object> receipt = new HashMap<String, Object>();
        receipt.put("status", status);
        receipt.put("message", "ok");
        return receipt;
    }

    private void stubBackupOk() {
        when(userClient.backup(any())).thenReturn(receipt("TRIGGERED"));
        when(dataClient.backup(any())).thenReturn(receipt("TRIGGERED"));
        when(courseClient.backup(any())).thenReturn(receipt("TRIGGERED"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> results(Object record) {
        return (List<Map<String, Object>>) ((Map<String, Object>) record).get("results");
    }

    @Test
    @DisplayName("REQ-03/plan.md#2.7：备份协调返回逐服务显式结果与整体状态")
    void backupReturnsPerServiceExplicitResults() {
        stubBackupOk();
        Map<String, Object> record = service.coordinateBackup("日常备份");
        assertThat(record.get("type")).isEqualTo("BACKUP");
        assertThat(record.get("overallStatus")).isEqualTo("TRIGGERED");
        assertThat(record.get("backupId")).isNotNull();
        List<Map<String, Object>> results = results(record);
        assertThat(results).hasSize(3);
        assertThat(results.get(0).get("service")).isEqualTo("user-service");
        assertThat(results.get(1).get("service")).isEqualTo("data-service");
        assertThat(results.get(2).get("service")).isEqualTo("course-service");
    }

    @Test
    @DisplayName("plan.md#2.7 任一服务备份失败整体失败：显式抛错并保留失败服务诊断")
    void anyServiceBackupFailureFailsWholeCoordination() {
        stubBackupOk();
        when(dataClient.backup(any())).thenThrow(new IllegalStateException("备份执行失败"));
        assertThatThrownBy(() -> service.coordinateBackup("日常备份"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("data-service");
    }

    @Test
    @DisplayName("plan.md#2.7：服务回执 FAILED 同样整体失败，不得标记成功")
    void failedReceiptStatusFailsWholeCoordination() {
        stubBackupOk();
        when(courseClient.backup(any())).thenReturn(receipt("FAILED"));
        assertThatThrownBy(() -> service.coordinateBackup("日常备份"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("course-service");
    }

    @Test
    @DisplayName("REQ-03：备份汇总逐服务显式——未执行显示 NOT_RUN，执行后显示回执状态")
    void summaryShowsNotRunThenReceipts() {
        List<Map<String, Object>> before = results(service.backupSummary());
        assertThat(before).hasSize(3);
        assertThat(before.get(0).get("status")).isEqualTo("NOT_RUN");
        assertThat(before.get(2).get("status")).isEqualTo("NOT_RUN");

        stubBackupOk();
        service.coordinateBackup("日常备份");
        List<Map<String, Object>> after = results(service.backupSummary());
        assertThat(after.get(0).get("status")).isEqualTo("TRIGGERED");
        assertThat(after.get(2).get("status")).isEqualTo("TRIGGERED");
    }

    @Test
    @DisplayName("REQ-03：按备份号恢复，未知备份号显式 404")
    void restoreUnknownBackupIdRejected() {
        assertThatThrownBy(() -> service.coordinateRestore(999L, "确认恢复"))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("REQ-03/plan.md#2.7：恢复结果逐服务显式，任一失败整体失败")
    void restoreReturnsPerServiceResultsOrFailWhole() {
        stubBackupOk();
        Map<String, Object> backup = service.coordinateBackup("日常备份");
        long backupId = ((Number) backup.get("backupId")).longValue();

        when(userClient.restore(anyLong(), any())).thenReturn(receipt("TRIGGERED"));
        when(dataClient.restore(anyLong(), any())).thenReturn(receipt("TRIGGERED"));
        when(courseClient.restore(anyLong(), any())).thenReturn(receipt("TRIGGERED"));
        Map<String, Object> restore = service.coordinateRestore(backupId, "确认恢复");
        assertThat(restore.get("type")).isEqualTo("RESTORE");
        assertThat(results(restore)).hasSize(3);

        when(dataClient.restore(anyLong(), any())).thenThrow(new IllegalStateException("恢复失败"));
        assertThatThrownBy(() -> service.coordinateRestore(backupId, "确认恢复"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("data-service");
    }

    @Test
    @DisplayName("plan.md#3.6 重复提交：备份/恢复进行中重复请求显式 409")
    void concurrentBackupOrRestoreRejected() {
        stubBackupOk();
        final AtomicBoolean nestedRejected = new AtomicBoolean(false);
        Answer<Map<String, Object>> reenter = invocation -> {
            try {
                service.coordinateBackup("重复请求");
            } catch (StateConflictException e) {
                nestedRejected.set(true);
            }
            return receipt("TRIGGERED");
        };
        doAnswer(reenter).when(userClient).backup(any());
        service.coordinateBackup("首次请求");
        assertThat(nestedRejected.get()).as("进行中的备份协调必须拒绝重复提交").isTrue();
    }
}
