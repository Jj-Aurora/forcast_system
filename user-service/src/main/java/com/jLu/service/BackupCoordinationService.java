package com.jLu.service;

// Implements: [REQ-03] tasks.md T061 — 备份/恢复协调（用户服务仅协调、各服务执行自身备份）
// plan.md#2.7：汇总结果，任一失败则整体标记失败；plan.md#3.3：协调结果逐服务显式
// 用户裁决 2026-12-01：客户端先行 + 内存回执（不新增备份表）
import com.jLu.client.ServiceBackupClient;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** 备份/恢复协调：逐服务触发并汇总，任一失败整体失败。 */
@Service
public class BackupCoordinationService {

    private static final String TYPE_BACKUP = "BACKUP";
    private static final String TYPE_RESTORE = "RESTORE";
    private static final String STATUS_TRIGGERED = "TRIGGERED";
    private static final String STATUS_NOT_RUN = "NOT_RUN";

    private final List<ServiceBackupClient> clients;
    private final AtomicLong backupSeq = new AtomicLong(0);
    private final AtomicBoolean inFlight = new AtomicBoolean(false);
    private final Set<Long> backupIds = ConcurrentHashMap.newKeySet();
    private final Map<String, Map<String, Object>> lastBackupReceipt = new ConcurrentHashMap<String, Map<String, Object>>();

    public BackupCoordinationService(List<ServiceBackupClient> clients) {
        this.clients = clients;
    }

    /** 协调备份：逐服务触发并返回逐服务回执；任一失败整体失败（plan.md#2.7）。 */
    public Map<String, Object> coordinateBackup(String reason) {
        if (!inFlight.compareAndSet(false, true)) {
            throw new StateConflictException("备份/恢复协调进行中，拒绝重复提交");
        }
        try {
            long backupId = backupSeq.incrementAndGet();
            Map<String, Object> request = new LinkedHashMap<String, Object>();
            request.put("backupId", Long.valueOf(backupId));
            request.put("reason", reason);
            List<Map<String, Object>> results = new ArrayList<Map<String, Object>>();
            for (ServiceBackupClient client : clients) {
                Map<String, Object> receipt;
                try {
                    receipt = client.backup(request);
                } catch (RuntimeException e) {
                    throw wholeFailed("备份", client.serviceName(), e.getMessage(), e);
                }
                verifyReceipt("备份", client.serviceName(), receipt);
                results.add(resultOf(client.serviceName(), receipt));
                lastBackupReceipt.put(client.serviceName(), receipt);
            }
            backupIds.add(Long.valueOf(backupId));
            return coordination(TYPE_BACKUP, backupId, results);
        } finally {
            inFlight.set(false);
        }
    }

    /** 按备份号恢复：逐服务恢复并返回逐服务回执；未知备份号显式 404（REQ-03）。 */
    public Map<String, Object> coordinateRestore(long backupId, String reason) {
        if (!backupIds.contains(Long.valueOf(backupId))) {
            throw new ResourceNotFoundException("备份记录不存在：" + backupId);
        }
        if (!inFlight.compareAndSet(false, true)) {
            throw new StateConflictException("备份/恢复协调进行中，拒绝重复提交");
        }
        try {
            Map<String, Object> request = new LinkedHashMap<String, Object>();
            request.put("backupId", Long.valueOf(backupId));
            request.put("reason", reason);
            List<Map<String, Object>> results = new ArrayList<Map<String, Object>>();
            for (ServiceBackupClient client : clients) {
                Map<String, Object> receipt;
                try {
                    receipt = client.restore(backupId, request);
                } catch (RuntimeException e) {
                    throw wholeFailed("恢复", client.serviceName(), e.getMessage(), e);
                }
                verifyReceipt("恢复", client.serviceName(), receipt);
                results.add(resultOf(client.serviceName(), receipt));
            }
            return coordination(TYPE_RESTORE, backupId, results);
        } finally {
            inFlight.set(false);
        }
    }

    /** 备份汇总：逐服务显式，未执行显示 NOT_RUN（REQ-03）。 */
    public Map<String, Object> backupSummary() {
        List<Map<String, Object>> results = new ArrayList<Map<String, Object>>();
        for (ServiceBackupClient client : clients) {
            results.add(resultOf(client.serviceName(), lastBackupReceipt.get(client.serviceName())));
        }
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        summary.put("results", results);
        return summary;
    }

    private static void verifyReceipt(String type, String service, Map<String, Object> receipt) {
        if (receipt == null) {
            throw wholeFailed(type, service, "无回执", null);
        }
        if ("FAILED".equals(receipt.get("status"))) {
            throw wholeFailed(type, service, String.valueOf(receipt.get("message")), null);
        }
    }

    private static IllegalStateException wholeFailed(String type, String service, String detail, Throwable cause) {
        String message = type + "协调整体失败：" + service + "（" + detail + "）";
        return cause == null ? new IllegalStateException(message) : new IllegalStateException(message, cause);
    }

    private static Map<String, Object> coordination(String type, long backupId, List<Map<String, Object>> results) {
        Map<String, Object> record = new LinkedHashMap<String, Object>();
        record.put("type", type);
        record.put("backupId", Long.valueOf(backupId));
        record.put("overallStatus", STATUS_TRIGGERED);
        record.put("results", results);
        return record;
    }

    private static Map<String, Object> resultOf(String service, Map<String, Object> receipt) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("service", service);
        result.put("status", receipt == null ? STATUS_NOT_RUN : receipt.get("status"));
        result.put("message", receipt == null ? null : receipt.get("message"));
        return result;
    }
}
