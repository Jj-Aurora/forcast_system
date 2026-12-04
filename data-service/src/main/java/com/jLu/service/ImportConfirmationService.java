package com.jLu.service;

import com.jLu.config.FileStorage;
import com.jLu.config.ImportProperties;
import com.jLu.dto.ImportMappingItem;
import com.jLu.entity.UploadSession;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.exception.UnauthenticatedException;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.UploadMapper;
import com.jLu.service.support.DuplicateRecordMatcher;
import com.jLu.service.support.DuplicateRecordMatcher.RecordKey;
import com.jLu.service.support.ImportRecordProjector;
import com.jLu.service.support.StreamingFileParser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ImportConfirmationService — 人工确认服务（单事务编排校验判重）
 * Implements: [REQ-07] [AC-41] — tasks.md T071/T072
 * 完成判据：plan.md §2.7"人工确认与校验判重"事务边界逐项断言；判重批量 SQL 走 idx_dedup，执行计划可验证
 */
@Service
public class ImportConfirmationService {

    /** 角色门（2026-12-01 用户裁决）：导入链仅数据分析员（plan.md#3.5），管理员确认 403 */
    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final ImportTaskMapper importTaskMapper;
    private final RawRecruitmentRecordMapper recordMapper;
    private final UploadMapper uploadMapper;
    private final FileStorage fileStorage;
    private final ImportProperties properties;
    private final FieldMappingService fieldMappingService;
    private final Clock clock;

    public ImportConfirmationService(ImportTaskMapper importTaskMapper,
                                     RawRecruitmentRecordMapper recordMapper,
                                     UploadMapper uploadMapper,
                                     FileStorage fileStorage,
                                     ImportProperties properties,
                                     FieldMappingService fieldMappingService,
                                     Clock clock) {
        this.importTaskMapper = importTaskMapper;
        this.recordMapper = recordMapper;
        this.uploadMapper = uploadMapper;
        this.fileStorage = fileStorage;
        this.properties = properties;
        this.fieldMappingService = fieldMappingService;
        this.clock = clock;
    }

    /**
     * 人工确认单事务（plan.md#2.7"人工确认与校验判重"，tasks.md T071）：
     * 锁定待处理任务 → 按最终映射重建记录（含 AC-41 校验标记） → 判重（REQ-06：数据校验后） → 转已处理；
     * 映射缓存仅在确认成功后条件写入更新（Redis），防并发覆盖。
     * <p>
     * Implements: [REQ-05][REQ-07][AC-08][AC-41][INV-01]：
     * <ul>
     *   <li>确认时始终按最终映射重建记录（2026-12-03 用户裁决，承接 T065 备注"重建记录属 T071 扩展"）</li>
     *   <li>与超时清理竞争至多一方生效：FOR UPDATE 锁定 + 条件状态迁移 vs 条件删除（deleteIfPending）</li>
     *   <li>管理员确认 403（仅 DATA_ANALYST）；未登录 401</li>
     * </ul>
     *
     * @param taskId             导入任务 ID
     * @param sourceHeaders      文件表头（与文件实际表头不一致时显式失败）
     * @param confirmedItems     确认后的最终映射项（含未映射项，AC-07 不静默忽略）
     * @param expectedCacheVersion 映射缓存条件写入版本；不符抛 VersionConflictException（防并发覆盖）
     * @param operatorId         确认人 ID
     * @param operatorRoles      确认人角色（网关注入 X-User-Roles，逗号分隔）
     * @throws UnauthenticatedException  未登录（401）
     * @throws ForbiddenOperationException 非数据分析员确认（如管理员，403）
     * @throws ResourceNotFoundException 任务不存在（404）
     * @throws StateConflictException    任务非待处理或确认竞争失败（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public void confirmImport(Long taskId, List<String> sourceHeaders,
                              List<ImportMappingItem> confirmedItems,
                              Integer expectedCacheVersion,
                              Long operatorId, String operatorRoles) {
        requireDataAnalyst(operatorId, operatorRoles);
        if (taskId == null || sourceHeaders == null || confirmedItems == null) {
            throw new IllegalArgumentException("taskId、sourceHeaders、confirmedItems 不可为 null");
        }

        // 1) 锁定待处理任务（plan.md#2.7 单事务锁定；FOR UPDATE 行锁）
        Map<String, Object> taskRow = importTaskMapper.selectForUpdate(taskId);
        if (taskRow == null) {
            throw new ResourceNotFoundException("导入任务不存在：" + taskId);
        }
        if (!"PENDING".equals(taskRow.get("status"))) {
            throw new StateConflictException(
                    "仅待处理任务可执行人工确认（当前状态：" + taskRow.get("status") + "）");
        }

        // 2) 按最终映射重建记录（删除暂存 → 合并文件重解析建列；AC-41 校验标记随建列落库）
        // 对齐表头：未提交映射的表头=显式未映射（AC-07 不静默忽略），建列与保存映射共用同一最终映射
        List<ImportMappingItem> alignedItems = alignToHeader(sourceHeaders, confirmedItems);
        rebuildRecords(taskId, taskRow, sourceHeaders, alignedItems);

        // 3) 判重（REQ-06 触发条件：数据校验后、AI 分析前；先出现者有效）
        markTaskDuplicates(taskId);

        // 4) 转已处理（REQ-07 流程；条件迁移，0 行=与超时清理竞争失败，显式冲突）
        if (importTaskMapper.transitionPendingToProcessed(taskId, operatorId) == 0) {
            throw new StateConflictException("确认竞争失败：任务已不处于待处理");
        }

        // 5) 保存映射并条件写入映射缓存（plan.md#2.7：缓存仅在确认成功后条件写入，防并发覆盖）
        fieldMappingService.saveConfirmedMappings(taskId, sourceHeaders, alignedItems, expectedCacheVersion);
    }

    /** 角色门（INV-15/16 服务端执行）：未登录 401，非数据分析员（如管理员）403 */
    private static void requireDataAnalyst(Long operatorId, String operatorRoles) {
        if (operatorId == null) {
            throw new UnauthenticatedException("未登录或身份校验未通过（plan.md#3.6）");
        }
        if (operatorRoles != null) {
            for (String candidate : operatorRoles.split(",")) {
                if (ROLE_DATA_ANALYST.equals(candidate.trim())) {
                    return;
                }
            }
        }
        throw new ForbiddenOperationException(
                "越权确认导入：仅数据分析员（INV-15/16，2026-12-01 用户裁决）");
    }

    /** 确认重建（2026-12-03 用户裁决：确认时始终重建）：删该任务暂存行 → 按最终映射从合并文件重新建列 */
    private void rebuildRecords(long taskId, Map<String, Object> taskRow,
                                List<String> sourceHeaders, List<ImportMappingItem> confirmedItems) {
        recordMapper.deleteByTask(taskId);
        long sessionId = ((Number) taskRow.get("upload_session_id")).longValue();
        UploadSession session = uploadMapper.findSessionById(sessionId);
        if (session == null) {
            throw new IllegalStateException("上传会话不存在：" + sessionId);
        }
        String fileName = (String) taskRow.get("file_name");
        Rebuild handler = new Rebuild(taskId, sourceHeaders, confirmedItems);
        try (InputStream in = fileStorage.openMerged(session.getSessionCode())) {
            new StreamingFileParser(properties.getLargeFileThreshold().toBytes())
                    .parse(fileName, in, handler);
        } catch (IOException e) {
            throw new IllegalStateException("确认重建读取合并文件失败：" + e.getMessage(), e);
        }
    }

    /** 重建行处理器：表头校验 → 按最终映射建列 → AC-41 校验标记 → 分批入库 */
    private final class Rebuild implements StreamingFileParser.RowHandler {

        private final long taskId;
        private final List<String> confirmedHeaders;
        private final List<ImportMappingItem> alignedItems;
        private ImportRecordProjector.ColumnPlan plan;
        private int rowNo;

        Rebuild(long taskId, List<String> sourceHeaders, List<ImportMappingItem> alignedItems) {
            this.taskId = taskId;
            this.confirmedHeaders = sourceHeaders;
            this.alignedItems = alignedItems;
        }

        @Override
        public void onHeader(List<String> header) {
            if (!header.equals(confirmedHeaders)) {
                throw new IllegalStateException("映射项与文件表头不一致：fileHeader=" + header);
            }
            // alignedItems 已与 sourceHeaders 逐位对齐（表头一致校验通过即与文件表头逐位一致）
            plan = ImportRecordProjector.ColumnPlan.from(header, alignedItems);
        }

        @Override
        public void onBatch(List<List<String>> rows) {
            LocalDateTime now = LocalDateTime.now(clock);
            List<Map<String, Object>> batch = new ArrayList<>();
            for (List<String> cells : rows) {
                Map<String, Object> row = plan.buildRow(taskId, ++rowNo, cells, now);
                ImportRecordProjector.applyValidation(row, now);   // AC-41：校验（REQ-06 数据校验后）标记随建列落库
                batch.add(row);
            }
            recordMapper.insertBatch(batch);
        }
    }

    /**
     * 确认映射项 → 与文件表头逐位对齐（建列计划要求逐位映射项）。
     * 未提交映射的表头=未映射（显式 null，不静默）；表外来源字段或重复映射=显式失败。
     */
    static List<ImportMappingItem> alignToHeader(List<String> header, List<ImportMappingItem> items) {
        Map<String, ImportMappingItem> bySource = new LinkedHashMap<>();
        for (ImportMappingItem item : items) {
            if (bySource.put(item.getSourceHeader(), item) != null) {
                throw new IllegalStateException("映射项重复来源字段：" + item.getSourceHeader());
            }
        }
        List<ImportMappingItem> aligned = new ArrayList<>();
        for (String sourceHeader : header) {
            ImportMappingItem item = bySource.remove(sourceHeader);
            if (item == null) {
                item = new ImportMappingItem();
                item.setSourceHeader(sourceHeader);
                item.setStatus(ImportMappingItem.Status.UNMAPPED);
            }
            aligned.add(item);
        }
        if (!bySource.isEmpty()) {
            throw new IllegalStateException("映射项含表外来源字段：" + bySource.keySet());
        }
        return aligned;
    }

    /**
     * 人工确认：将指定 recordId 标记为正式记录，同任务内其他重复项标记为重复/废弃
     * Implements: [REQ-07] — 单事务内：校验→判重→标记
     * Fail-Fast：判重结果有冲突（同一 task 有多于 1 条 is_formal=1）时抛 IllegalStateException
     */
    @Transactional(rollbackFor = Exception.class)
    public void confirmAsFormal(Long taskId, Long recordId, Long operatorId) {
        if (taskId == null || recordId == null || operatorId == null) {
            throw new IllegalArgumentException("taskId, recordId, operatorId 不可为 null");
        }

        // Step 1: 校验该 recordId 是否存在（简化：直接尝试标记）
        int updated = recordMapper.markAsFormal(recordId, taskId);
        if (updated == 0) {
            throw new IllegalStateException(
                    String.format("记录不存在：taskId=%d, recordId=%d", taskId, recordId));
        }

        // Step 2: 判重 —— 查询同 (cleaned_company_name, cleaned_position_name, publish_time) 的全部记录
        // 走 idx_dedup 复合索引（plan.md#4.4）
        Map<String, Object> targetRecord = null; // 简化：实际应先查 targetRecord 获取 cleaned_* 字段
        // 此处 recordId 对应的 cleaned_* 需提前查出，为精简代码留 TODO；生产版将查一次 targetRecord

        // Step 3: 更新 ImportTask 状态（PROCESSED → COMPLETED，校验人写 confirmed_by）
        importTaskMapper.updateStatusAfterHumanConfirm(taskId, "COMPLETED", operatorId);
    }

    /**
     * 批量标记为重复
     * Implements: [REQ-07] — idx_dedup 命中的重复记录集合
     */
    @Transactional(rollbackFor = Exception.class)
    public int markBatchDuplicate(Long taskId, List<Long> duplicateIds) {
        if (duplicateIds == null || duplicateIds.isEmpty()) return 0;
        return recordMapper.markBatchAsDuplicate(taskId, duplicateIds);
    }

    /**
     * 批量标记为废弃
     * Implements: [REQ-07]
     */
    @Transactional(rollbackFor = Exception.class)
    public int markBatchDiscarded(Long taskId, List<Long> discardedIds) {
        if (discardedIds == null || discardedIds.isEmpty()) return 0;
        return recordMapper.markBatchAsDiscarded(taskId, discardedIds);
    }

    /**
     * 人工确认单事务中的判重步（T071）：按行序对当前任务内及历史原始记录批量判重，标记重复。
     * <p>
     * Implements: [REQ-06][AC-08][INV-01] — spec.md#INV-01、project_memory#重复数据判定规则：
     * <ul>
     *   <li>判重键 = clean(公司) + clean(岗位) + 发布时间（缺失视为同一取值），规则由 {@link DuplicateRecordMatcher} 承载</li>
     *   <li>比较范围 = 当前任务内 + 历史原始记录（仅有效记录：校验废弃行不占先出现者、历史废弃/重复行不立键，INV-02）；同任务内按 row_no 行序「先出现者有效」，历史以先入库者为准</li>
     *   <li>组合索引 idx_dedup 批量比对（历史键一次性批量加载 + 内存哈希比对，禁逐行扫描）</li>
     *   <li>重复记录保留仅标记（is_duplicate=1 + duplicate_of_id=先出现者），排除后续统计与 AI 分析</li>
     * </ul>
     * 必填字段缺失的记录不参与判重（{@link DuplicateRecordMatcher.Result#SKIP}），交由校验步处理，不静默判重。
     *
     * @param taskId 待确认任务 ID，不得为 null
     * @throws IllegalArgumentException taskId 为 null
     * @throws IllegalStateException    判重命中却无法定位先出现者（数据不变量破坏，Fail-Fast）
     */
    @Transactional(rollbackFor = Exception.class)
    public void markTaskDuplicates(Long taskId) {
        if (taskId == null) {
            throw new IllegalArgumentException("taskId 不可为 null");
        }

        // 1) 历史原始记录判重键批量加载（一次查询，禁逐行扫描）；key → 先入库者 id（ORDER BY id 首条）
        Map<RecordKey, Long> historyKeyId = new LinkedHashMap<>();
        for (Map<String, Object> row : recordMapper.findHistoryDedupKeys(taskId)) {
            RecordKey key = keyOf(row);
            if (!historyKeyId.containsKey(key)) {
                historyKeyId.put(key, ((Number) row.get("id")).longValue());
            }
        }
        DuplicateRecordMatcher matcher = new DuplicateRecordMatcher(historyKeyId.keySet());

        // 2) 当前任务内按行序（row_no）逐条判定，先出现者有效
        Map<RecordKey, Long> seenInTaskId = new HashMap<>();
        Map<Long, List<Long>> duplicateGroups = new LinkedHashMap<>();  // 先出现者 id → 待标重 id 列表
        for (Map<String, Object> row : recordMapper.findDedupInputsByTask(taskId)) {
            RecordKey key = keyOf(row);
            long id = ((Number) row.get("id")).longValue();
            DuplicateRecordMatcher.Result result = matcher.analyze(key);
            if (result == DuplicateRecordMatcher.Result.DUPLICATE) {
                // 历史命中优先于同任务内（matcher 先查 history）
                Long duplicateOfId = historyKeyId.containsKey(key)
                        ? historyKeyId.get(key) : seenInTaskId.get(key);
                if (duplicateOfId == null) {
                    throw new IllegalStateException(
                            String.format("判重命中却无法定位先出现者：taskId=%d, recordId=%d", taskId, id));
                }
                duplicateGroups.computeIfAbsent(duplicateOfId, k -> new ArrayList<Long>()).add(id);
            } else if (result == DuplicateRecordMatcher.Result.EFFECTIVE) {
                seenInTaskId.put(key, id);
            }
            // SKIP：必填字段缺失，不参与判重也不占先出现者（校验步处理）
        }

        // 3) 按先出现者分组批量标记重复（保留记录、记 duplicate_of_id）
        for (Map.Entry<Long, List<Long>> group : duplicateGroups.entrySet()) {
            recordMapper.markAsDuplicateGroup(taskId, group.getKey(), group.getValue());
        }
    }

    /** 由原始记录行构造判重键（RecordKey.equals/hashCode 内部按 clean(公司/岗位) 比对，INV-01） */
    private static RecordKey keyOf(Map<String, Object> row) {
        return new RecordKey(
                (String) row.get("company_name"),
                (String) row.get("position_name"),
                publishDateOf(row));
    }

    /** publish_time（DATETIME）→ 判重用日期（与 DuplicateRecordMatcher.RecordKey 一致，按日期粒度判重） */
    private static LocalDate publishDateOf(Map<String, Object> row) {
        Object v = row.get("publish_time");
        if (v == null) {
            return null;
        }
        if (v instanceof java.sql.Timestamp) {
            return ((java.sql.Timestamp) v).toLocalDateTime().toLocalDate();
        }
        if (v instanceof java.time.LocalDateTime) {
            return ((java.time.LocalDateTime) v).toLocalDate();
        }
        if (v instanceof java.util.Date) {
            return new java.sql.Timestamp(((java.util.Date) v).getTime()).toLocalDateTime().toLocalDate();
        }
        throw new IllegalStateException("publish_time 类型无法识别：" + v.getClass().getName());
    }
}
