package com.jLu.service;

// Implements: [REQ-24][AC-30][INV-11] tasks.md T138 — 建议生成事务落库（major_suggestion_batch + major_adjustment_suggestion
//   + major_suggestion_item 变更明细，2026-12-12 裁决方案 A：AI 直出变更载荷，plan.md#2.3/#3.4）
// plan.md#2.6：快照、模型诊断与建议在课程服务本地保存；plan.md#4.3：审计写入与业务事务同提交
//   （批次结果、N 条建议与审计在同一本地事务内原子提交/回滚）。
// 独立 Service 承载事务边界：远程 HTTP 调用在数据库事务外（plan.md#2.7），由 SuggestionGenerationService
//   在远程链路完成后跨 Bean 调用本组件（@Transactional 代理生效）。
// db-design.md#ENTITY-29：task_status RUNNING/SUCCEEDED/FAILED；ai_diagnostic 生成失败诊断显式暴露（INV-07）。
// db-design.md#ENTITY-24：status 初始=PENDING_UPDATE（项目裁决：AI 生成后直接进入待更新）。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.AdjustmentSuggestionItem;
import com.jLu.dto.SuggestionGenerationView;
import com.jLu.mapper.MajorAdjustmentSuggestionMapper;
import com.jLu.mapper.MajorSuggestionBatchMapper;
import com.jLu.service.support.AuditRecorder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class MajorSuggestionSaveService {

    /** 任务状态（db-design.md#ENTITY-29 task_status）。 */
    public static final String TASK_RUNNING = "RUNNING";
    public static final String TASK_SUCCEEDED = "SUCCEEDED";
    public static final String TASK_FAILED = "FAILED";

    /** 建议状态：待更新（db-design.md#ENTITY-24 PENDING_UPDATE；项目裁决：生成即待更新，无待采纳中间态）。 */
    public static final String STATUS_PENDING_UPDATE = "PENDING_UPDATE";

    /** 审计动作（plan.md#2.6 建议生成/采纳/审批形成完整审计链）。 */
    public static final String AUDIT_GENERATE = "专业调整建议生成";
    static final String AUDIT_TARGET_TYPE = "MAJOR_SUGGESTION_BATCH";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final MajorSuggestionBatchMapper batchMapper;
    private final MajorAdjustmentSuggestionMapper suggestionMapper;
    private final AuditRecorder auditRecorder;
    private final Clock clock;

    public MajorSuggestionSaveService(MajorSuggestionBatchMapper batchMapper,
                                      MajorAdjustmentSuggestionMapper suggestionMapper,
                                      AuditRecorder auditRecorder,
                                      Clock clock) {
        this.batchMapper = Objects.requireNonNull(batchMapper, "batchMapper");
        this.suggestionMapper = Objects.requireNonNull(suggestionMapper, "suggestionMapper");
        this.auditRecorder = Objects.requireNonNull(auditRecorder, "auditRecorder");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** 创建生成批次（RUNNING，batch_code=MSB-{id}）。 */
    @Transactional(rollbackFor = Exception.class)
    public long createRunningBatch(Long curriculumId, String analysisPeriod, String scope,
                                   String remark, Long createdBy) {
        // batch_code 唯一（ENTITY-29）：先写入唯一临时编码，再确定性改为 MSB-{id}（同 CUS-{id} 先例）
        String tempCode = "MSB-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        batchMapper.insertBatch(tempCode, curriculumId, analysisPeriod, scope, remark, null,
                createdBy, TASK_RUNNING);
        long batchId = batchMapper.selectLastInsertId();
        batchMapper.updateBatchCode(batchId, "MSB-" + batchId);
        return batchId;
    }

    /**
     * 生成成功落库：N 条建议（一卡一范围、依据快照、来源批次、初始状态=待更新）+ 各建议 changeItems
     * 变更明细（major_suggestion_item）+ 批次 SUCCEEDED + 审计，同一事务。
     * <p>
     * Implements: [AC-30] 每条建议标注所属范围三类之一与高/中/低优先级（落库翻译 plan.md#3.4）；
     * [2026-12-12 方案 A] changeItems 落 major_suggestion_item（targetId 空=新增落 NULL，采纳回放用）。
     */
    @Transactional(rollbackFor = Exception.class)
    public SuggestionGenerationView saveGenerated(long batchId, long sampleCount,
                                                  List<AdjustmentSuggestionItem> items,
                                                  String snapshotJson, Long sourceImportId, Long userId) {
        for (AdjustmentSuggestionItem item : items) {
            suggestionMapper.insertSuggestion(batchId, item.getRecommendedTypeCode(), item.getLevel(),
                    item.getTitle(), item.getDesc(), basisSummary(item), basisSource(item),
                    sourceImportId, STATUS_PENDING_UPDATE, snapshotJson, null);
            long suggestionId = suggestionMapper.selectLastInsertId();
            suggestionMapper.updateSuggestionCode(suggestionId, "ADJ-" + suggestionId);
            persistChangeItems(suggestionId, item.getChangeItems());
        }
        batchMapper.updateBatchResult(batchId, TASK_SUCCEEDED, sampleCount, null);
        // 审计写入与业务事务同提交（plan.md#4.3）
        auditRecorder.record(userId, null, AUDIT_GENERATE, AUDIT_TARGET_TYPE, batchId,
                "{\"batchCode\":\"MSB-" + batchId + "\",\"suggestionCount\":" + items.size() + "}",
                LocalDateTime.now(clock));

        SuggestionGenerationView view = new SuggestionGenerationView();
        view.setBatchId(String.valueOf(batchId));
        view.setBatchCode("MSB-" + batchId);
        view.setTaskStatus(TASK_SUCCEEDED);
        view.setSuggestionCount(items.size());
        return view;
    }

    /** 生成失败落库：批次 FAILED + 诊断显式暴露（不落库伪完整建议，plan.md#1.5、INV-07）。 */
    @Transactional(rollbackFor = Exception.class)
    public void markBatchFailed(long batchId, String diagnostic) {
        batchMapper.updateBatchResult(batchId, TASK_FAILED, null, diagnostic);
    }

    /** 依据摘要指标（列表展示用，取依据首项）。 */
    private static String basisSummary(AdjustmentSuggestionItem item) {
        List<String> accordingTo = item.getAccordingTo();
        return (accordingTo == null || accordingTo.isEmpty()) ? null : accordingTo.get(0);
    }

    /** 依据全文（accordingTo → basis_source，plan.md#3.4 落库翻译）。 */
    private static String basisSource(AdjustmentSuggestionItem item) {
        List<String> accordingTo = item.getAccordingTo();
        return (accordingTo == null || accordingTo.isEmpty()) ? null : String.join("；", accordingTo);
    }

    /** changeItems 变更明细落 major_suggestion_item（空=不落，采纳仅记录决策，plan.md#2.3）。 */
    private void persistChangeItems(long suggestionId, List<AdjustmentSuggestionItem.ChangeItem> changeItems) {
        if (changeItems == null) {
            return;
        }
        for (AdjustmentSuggestionItem.ChangeItem change : changeItems) {
            suggestionMapper.insertItem(suggestionId, change.getTargetType(),
                    targetIdOrNull(change.getTargetId()), toJson(change.getChangePayload()));
        }
    }

    /** 变更目标（空=新增落 NULL，plan.md#2.3）；非数字显式失败（Fail-Fast，plan.md#3.6）。 */
    private static Long targetIdOrNull(String targetId) {
        if (targetId == null || targetId.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(targetId.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("建议项 targetId 非数字（plan.md#2.3 类型化逻辑引用）：" + targetId, e);
        }
    }

    /** 变更载荷 JSON 序列化（change_payload JSON 列，plan.md#2.3 行字段映射）。 */
    private static String toJson(Map<String, Object> changePayload) {
        try {
            return OBJECT_MAPPER.writeValueAsString(changePayload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("建议项 change_payload 序列化失败（plan.md#2.3）", e);
        }
    }
}
