package com.jLu.service;

// Implements: [REQ-03] tasks.md T060/T061 — 调度记录/配置/手工触发
// plan.md#3.3：GET /admin/jobs、PUT /admin/jobs/{type}/schedule（cron/启用状态、版本）、POST run（202）
// plan.md#3.6：422=业务字段/内容校验失败、409=版本冲突/重复提交
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.SysScheduledTaskMapper;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** 调度任务（ENTITY-06）记录、配置与手工触发。 */
@Service
public class ScheduledTaskService {

    /** 唯一允许手工触发的调度：备份协调（用户服务仅协调，plan.md#2.7）。 */
    public static final String TASK_BACKUP_COORDINATION = "BACKUP_COORDINATION";

    private final SysScheduledTaskMapper mapper;
    private final BackupCoordinationService backupCoordination;
    private final AtomicBoolean runInFlight = new AtomicBoolean(false);

    public ScheduledTaskService(SysScheduledTaskMapper mapper, BackupCoordinationService backupCoordination) {
        this.mapper = mapper;
        this.backupCoordination = backupCoordination;
    }

    /** 调度记录（ENTITY-06 列 → 公共视图）。 */
    public List<Map<String, Object>> listTasks(String type, String status) {
        List<Map<String, Object>> records = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : mapper.findTasks(type, status)) {
            Map<String, Object> record = new LinkedHashMap<String, Object>();
            record.put("type", row.get("task_code"));
            record.put("status", row.get("status"));
            record.put("updatedAt", row.get("updated_at"));
            records.add(record);
        }
        return records;
    }

    /**
     * 调度配置（cron 表达式 + 启用状态），版本防并发覆盖。
     * Implements: [REQ-03] 未登记 404 / 表达式非法 422 / 版本不匹配或 CAS 失败 409（plan.md#3.3/3.6）
     */
    public Map<String, Object> updateSchedule(String taskCode, String scheduleExpr, boolean enabled, long expectedVersion) {
        Map<String, Object> row = mapper.findByCode(taskCode);
        if (row == null) {
            throw new ResourceNotFoundException("调度任务未登记：" + taskCode);
        }
        if (!isValidCron(scheduleExpr)) {
            throw new BusinessValidationException("scheduleExpr 不是合法的 cron 表达式：" + scheduleExpr)
                .addDetail("scheduleExpr", "不是合法的 cron 表达式");
        }
        long currentVersion = ((Number) row.get("version")).longValue();
        if (currentVersion != expectedVersion) {
            throw new StateConflictException(
                "调度配置版本冲突：当前 version=" + currentVersion + "，提交 version=" + expectedVersion);
        }
        String status = enabled ? "ENABLED" : "DISABLED";
        long newVersion = currentVersion + 1;
        if (mapper.updateSchedule(taskCode, scheduleExpr, status, newVersion, expectedVersion) == 0) {
            throw new StateConflictException("调度配置并发更新冲突：" + taskCode);
        }
        Map<String, Object> record = new LinkedHashMap<String, Object>();
        record.put("type", taskCode);
        record.put("scheduleExpr", scheduleExpr);
        record.put("status", status);
        record.put("version", Long.valueOf(newVersion));
        record.put("updatedAt", LocalDateTime.now());
        return record;
    }

    /**
     * 手工触发调度（仅备份协调）。
     * Implements: [REQ-03] 执行中重复触发 409；派发失败显式传播（不吞异常）
     */
    public Map<String, Object> runTask(String taskCode, String reason) {
        Map<String, Object> row = mapper.findByCode(taskCode);
        if (row == null) {
            throw new ResourceNotFoundException("调度任务未登记：" + taskCode);
        }
        if (!TASK_BACKUP_COORDINATION.equals(taskCode)) {
            throw new ForbiddenOperationException("该调度不允许手工触发：" + taskCode);
        }
        if (!runInFlight.compareAndSet(false, true)) {
            throw new StateConflictException("调度任务执行中，拒绝重复触发：" + taskCode);
        }
        try {
            backupCoordination.coordinateBackup(reason);
        } finally {
            runInFlight.set(false);
        }
        Map<String, Object> record = new LinkedHashMap<String, Object>();
        record.put("type", taskCode);
        record.put("status", "TRIGGERED");
        record.put("reason", reason);
        return record;
    }

    /** Quartz 风格允许 '?' 占位，映射为 '*' 后按 Spring cron 六段校验。 */
    private static boolean isValidCron(String scheduleExpr) {
        if (scheduleExpr == null) {
            return false;
        }
        return CronExpression.isValidExpression(scheduleExpr.trim().replace('?', '*'));
    }
}
