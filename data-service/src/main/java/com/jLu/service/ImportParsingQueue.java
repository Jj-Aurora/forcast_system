package com.jLu.service;

// Implements: [REQ-04][AC-48][AC-49][AC-06][AC-44] tasks.md T066 — 串行解析队列
// spec.md#REQ-04/SCN-02：单任务串行解析、其余排队（AC-49）；大文件切割分批入库（AC-48）；
// 解析失败不产生看似成功的空任务（AC-06）；预映射失败不删除任务、显式诊断并允许人工全量映射（AC-44）
// plan.md#2.7：按创建顺序从持久化队列单消费者领取执行权；解析、暂存和预映射完成后原子转为待处理并记录 pendingAt
// plan.md#ADR-05：Redis 分布式锁（lock:import-parsing:）故障显式失败，不降级并发
// 暂存建列口径（2026-12-01 用户裁决，tasks.md T065 备注）：预映射（缓存→AI）后按建议映射建列暂存（is_formal=0）；
// 预映射失败零暂存+诊断、任务仍转待处理；发布日期填写但格式不正确→暂存即标记 is_discarded=1+discarded_at
import com.jLu.config.FileStorage;
import com.jLu.config.ImportProperties;
import com.jLu.entity.UploadSession;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.UploadMapper;
import com.jLu.service.support.ImportRecordProjector;
import com.jLu.service.support.StreamingFileParser;
import com.jLu.support.ImportParseLock;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class ImportParsingQueue {

    /** 解析锁 TTL：与 ImportParseLock 默认 15 分钟一致（解析超时保护，plan.md#ADR-05） */
    private static final java.time.Duration LOCK_TTL = java.time.Duration.ofMinutes(15);

    private final ImportTaskMapper importTaskMapper;
    private final UploadMapper uploadMapper;
    private final FileStorage fileStorage;
    private final FieldMappingService fieldMappingService;
    private final RawRecruitmentRecordMapper recordMapper;
    private final ImportParseLock parseLock;
    private final ImportProperties properties;
    private final Clock clock;

    public ImportParsingQueue(ImportTaskMapper importTaskMapper, UploadMapper uploadMapper,
                              FileStorage fileStorage, FieldMappingService fieldMappingService,
                              RawRecruitmentRecordMapper recordMapper, ImportParseLock parseLock,
                              ImportProperties properties, Clock clock) {
        this.importTaskMapper = importTaskMapper;
        this.uploadMapper = uploadMapper;
        this.fileStorage = fileStorage;
        this.fieldMappingService = fieldMappingService;
        this.recordMapper = recordMapper;
        this.parseLock = parseLock;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 领取并解析下一个待执行任务（AC-49：同一时刻仅 1 个任务解析，其余排队中）。
     *
     * @return true = 完成一个任务的解析/暂存并转待处理；false = 队列空或执行权锁不可得（显式排队，不静默并发）
     * @throws RuntimeException 解析或 Redis 故障显式失败（AC-06/ADR-05），任务转 FAILED 并保留诊断
     */
    public boolean processNext() {
        Map<String, Object> taskRow = importTaskMapper.findNextQueued();
        if (taskRow == null) {
            return false;
        }
        long taskId = ((Number) taskRow.get("id")).longValue();
        String taskCode = (String) taskRow.get("task_code");

        ImportParseLock.LockHandle handle = parseLock.tryAcquire(taskCode, LOCK_TTL);
        if (handle == null) {
            return false;   // AC-49：执行权被他人持有，显式排队
        }
        try {
            parseAndStage(taskId, taskRow);
        } catch (Exception e) {
            // AC-06：解析失败不产生看似成功的空任务，显式转 FAILED 并保留诊断（INV-07）
            importTaskMapper.markFailedById(taskId, "解析失败：" + e.getMessage());
            throw e instanceof RuntimeException ? (RuntimeException) e
                    : new IllegalStateException("文件解析失败 taskCode=" + taskCode, e);
        } finally {
            parseLock.release(handle);   // 锁与任务状态一致释放
        }
        return true;
    }

    private void parseAndStage(long taskId, Map<String, Object> taskRow) throws IOException {
        long sessionId = ((Number) taskRow.get("upload_session_id")).longValue();
        UploadSession session = uploadMapper.findSessionById(sessionId);
        if (session == null) {
            throw new IllegalStateException("上传会话不存在：" + sessionId);
        }
        String fileName = (String) taskRow.get("file_name");
        Staging staging = new Staging(taskId);
        try (InputStream in = fileStorage.openMerged(session.getSessionCode())) {
            new StreamingFileParser(properties.getLargeFileThreshold().toBytes())
                    .parse(fileName, in, staging);
        }
        // plan.md#2.7：解析、暂存和预映射完成后原子转为待处理并记录 pendingAt（AC-48）
        importTaskMapper.transitionQueuedToPending(taskId, LocalDateTime.now(clock));
    }

    /** 暂存行处理器：表头触发预映射，数据行按建议映射建列分批入库（is_formal=0） */
    private final class Staging implements StreamingFileParser.RowHandler {

        private final long taskId;
        private ImportRecordProjector.ColumnPlan plan;   // null = 预映射失败，零暂存（AC-44 裁决）
        private int rowNo;

        Staging(long taskId) {
            this.taskId = taskId;
        }

        @Override
        public void onHeader(List<String> header) {
            FieldMappingService.PreMapResult preMap = fieldMappingService.preMap(taskId, header);
            if (preMap.getDiagnostic() != null) {
                plan = null;   // AC-44：零暂存+诊断（诊断已由 FieldMappingService 保存），任务仍转待处理
                return;
            }
            plan = ImportRecordProjector.ColumnPlan.from(header, preMap.getItems());
        }

        @Override
        public void onBatch(List<List<String>> rows) {
            if (plan == null) {
                return;   // 预映射失败零暂存
            }
            LocalDateTime now = LocalDateTime.now(clock);
            List<Map<String, Object>> batch = new ArrayList<>();
            for (List<String> cells : rows) {
                batch.add(plan.buildRow(taskId, ++rowNo, cells, now));
            }
            recordMapper.insertBatch(batch);
        }
    }
}
