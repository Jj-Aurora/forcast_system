package com.jLu.service;

// Implements: [REQ-25][AC-31][AC-32][INV-12] tasks.md T139/T140 — 专业调整建议查询与评审采纳服务
// 用户裁决 2026-12-04（选项 A，plan.md#2.3 L223 已标注）：专业负责人采纳=专业调整决策正式生效——
//   单事务内状态条件更新（PENDING_UPDATE→EFFECTIVE，version 失配 409）+审计留痕，
//   不写课程四类实体（curriculum/course/course_module/skill_knowledge_point 零写入）；
//   不采纳→NOT_ADOPTED 同样不触碰正式内容（AC-32/INV-12）；AC-34 的 is_new 标记仅由课程更新建议流承载。
// plan.md#2.7 建议采纳与课程审批：单事务校验状态→版本条件更新→追加审计，版本号防丢失更新。
// spec.md#REQ-25：每项建议可追溯依据（INV-11 快照）、影响评估、本轮评审进度；
//   异常分支：依据不足（ai_diagnostic 非空或 snapshot_json 缺失）不得以完整依据状态展示。
// 失败显式（plan.md#3.6）：400 请求非法 / 404 记录不存在 / 409 状态非法或版本失配，语义分明不吞错。
// 审计写入与业务事务同提交（plan.md#4.3，AuditRecorder 复用）。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CacheInvalidateClient;
import com.jLu.dto.MajorSuggestionListView;
import com.jLu.dto.MajorSuggestionView;
import com.jLu.dto.SuggestionReviewRequest;
import com.jLu.entity.MajorAdjustmentSuggestion;
import com.jLu.entity.RecommendedType;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.MajorAdjustmentSuggestionMapper;
import com.jLu.service.support.AuditRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class SuggestionReviewService {

    /** 建议状态（db-design.md#ENTITY-24，与实体状态机一致）。 */
    public static final String STATUS_PENDING_UPDATE = "PENDING_UPDATE";
    public static final String STATUS_EFFECTIVE = "EFFECTIVE";
    public static final String STATUS_NOT_ADOPTED = "NOT_ADOPTED";

    /** 评审决定（spec.md#REQ-25：采纳/不采纳）。 */
    public static final String DECISION_ADOPT = "采纳";
    public static final String DECISION_NOT_ADOPT = "不采纳";

    /** 审计动作（plan.md#4.3 采纳/不采纳操作留痕）。 */
    public static final String AUDIT_ADOPT = "专业调整建议采纳";
    public static final String AUDIT_NOT_ADOPT = "专业调整建议不采纳";
    static final String AUDIT_TARGET_TYPE = "MAJOR_ADJUSTMENT_SUGGESTION";

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(SuggestionReviewService.class);

    private final MajorAdjustmentSuggestionMapper suggestionMapper;
    private final AuditRecorder auditRecorder;
    private final Clock clock;
    private final CacheInvalidateClient cacheInvalidateClient;

    public SuggestionReviewService(MajorAdjustmentSuggestionMapper suggestionMapper,
                                   AuditRecorder auditRecorder, Clock clock,
                                   CacheInvalidateClient cacheInvalidateClient) {
        this.suggestionMapper = Objects.requireNonNull(suggestionMapper, "suggestionMapper");
        this.auditRecorder = Objects.requireNonNull(auditRecorder, "auditRecorder");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.cacheInvalidateClient = Objects.requireNonNull(cacheInvalidateClient, "cacheInvalidateClient");
    }

    /**
     * 建议列表：批次/状态/类型筛选 + 本轮（本批次）评审进度。
     * <p>
     * Implements: [REQ-25][AC-31] 可查看每项依据、调整影响和本轮评审进度；
     * 评审进度=本批次建议状态分布（待更新/已生效/不采纳计数），状态/类型筛选只作用于条目列表。
     */
    public MajorSuggestionListView listSuggestions(Long batchId, String status, String recommendedType) {
        String statusFilter = normalize(status);
        String typeFilter = normalize(recommendedType);
        assertKnownStatus(statusFilter);
        assertKnownRecommendedType(typeFilter);

        List<MajorSuggestionView> items = new ArrayList<MajorSuggestionView>();
        for (Map<String, Object> row : suggestionMapper.selectSuggestions(batchId, statusFilter, typeFilter)) {
            items.add(toView(row));
        }
        MajorSuggestionListView listView = new MajorSuggestionListView();
        listView.setItems(items);
        listView.setReviewProgress(reviewProgress(batchId));
        return listView;
    }

    /** 建议详情：依据快照（INV-11）、影响评估、依据充分性；不存在 → 404。 */
    public MajorSuggestionView getSuggestion(long id) {
        Map<String, Object> row = suggestionMapper.selectById(id);
        if (row == null) {
            throw new ResourceNotFoundException("专业调整建议不存在：" + id);
        }
        return toView(row);
    }

    /**
     * 评审采纳/不采纳：单事务状态条件更新 + 审计留痕（用户裁决 2026-12-04 选项 A，不写课程四类实体）。
     * <p>
     * Implements: [AC-31] 采纳或不采纳决定；[AC-32][INV-12] 未采纳前正式课程不变，采纳后专业调整决策
     * 直接生效；plan.md#2.7 版本条件更新防丢失更新（version 失配 409）。
     * 仅 PENDING_UPDATE 可评审；已生效/不采纳重复评审 → 409 显式；记录不存在 → 404。
     */
    @Transactional(rollbackFor = Exception.class)
    public MajorSuggestionView review(long id, SuggestionReviewRequest request, Long userId) {
        if (request == null) {
            throw new IllegalArgumentException("请求体必填（plan.md#3.3）");
        }
        String decision = request.getDecision();
        if (!DECISION_ADOPT.equals(decision) && !DECISION_NOT_ADOPT.equals(decision)) {
            throw new IllegalArgumentException("decision 必须为 采纳 或 不采纳（spec.md#REQ-25）");
        }
        if (request.getVersion() == null) {
            throw new IllegalArgumentException("version 必填（防丢失更新，plan.md#2.7）");
        }
        Map<String, Object> row = suggestionMapper.selectById(id);
        if (row == null) {
            throw new ResourceNotFoundException("专业调整建议不存在：" + id);
        }
        String currentStatus = String.valueOf(row.get("status"));
        if (!STATUS_PENDING_UPDATE.equals(currentStatus)) {
            throw new StateConflictException("专业调整建议已评审（当前状态：" + currentStatus
                    + "），不得重复评审（spec.md#REQ-25）");
        }
        int currentVersion = ((Number) row.get("version")).intValue();
        if (request.getVersion().intValue() != currentVersion) {
            throw new StateConflictException("版本失配，评审未应用（提交 version=" + request.getVersion()
                    + "，当前 version=" + currentVersion + "，plan.md#2.7 防丢失更新）");
        }

        // 采纳 → EFFECTIVE（专业调整决策生效）；不采纳 → NOT_ADOPTED（均不触碰课程四类实体）
        String nextStatus = DECISION_ADOPT.equals(decision) ? STATUS_EFFECTIVE : STATUS_NOT_ADOPTED;
        LocalDateTime reviewedAt = LocalDateTime.now(clock);
        int updated = suggestionMapper.updateReview(id, currentVersion, nextStatus,
                request.getComment(), userId, reviewedAt);
        if (updated != 1) {
            throw new StateConflictException("并发评审冲突：状态或版本已被其他评审更新（plan.md#2.7）");
        }
        // 审计写入与业务事务同提交（plan.md#4.3）
        auditRecorder.record(userId, null,
                DECISION_ADOPT.equals(decision) ? AUDIT_ADOPT : AUDIT_NOT_ADOPT,
                AUDIT_TARGET_TYPE, id,
                "{\"suggestionCode\":\"" + row.get("suggestion_code") + "\",\"decision\":\"" + decision
                        + "\",\"status\":\"" + nextStatus + "\"}",
                reviewedAt);
        if (DECISION_ADOPT.equals(decision)) {
            // 失效时机④（spec.md#术语表-查询结果缓存）：课程内容/建议生效 → 失效数据服务看板/查询结果缓存
            invalidateQueryResultCache("专业调整建议采纳生效（id=" + id + "）");
        }
        return toView(suggestionMapper.selectById(id));
    }

    /** 调用数据服务失效看板/查询结果缓存（plan.md#3.4）；失败只记日志不阻断课程生效，下次查询回源。 */
    private void invalidateQueryResultCache(String reason) {
        try {
            cacheInvalidateClient.invalidate();
        } catch (RuntimeException e) {
            log.warn("查询结果缓存失效调用失败（data-service POST /internal/cache/invalidate，{}），下次查询回源：原因：{}",
                    reason, e.getMessage(), e);
        }
    }

    // ================= 视图映射 =================

    /** 行 → 视图；依据充分性显式标注（REQ-25 异常分支：依据不足不得以完整依据状态展示）。 */
    private static MajorSuggestionView toView(Map<String, Object> row) {
        MajorSuggestionView view = new MajorSuggestionView();
        view.setId(str(row.get("id")));
        view.setSuggestionCode(str(row.get("suggestion_code")));
        view.setBatchId(str(row.get("batch_id")));
        view.setBatchCode(str(row.get("batch_code")));
        view.setRecommendedType(str(row.get("recommended_type")));
        view.setPriority(str(row.get("priority")));
        view.setTitle(str(row.get("title")));
        view.setDescription(str(row.get("description")));
        view.setBasisSummary(str(row.get("basis_summary")));
        view.setBasisSource(str(row.get("basis_source")));
        view.setResponsibleUnit(str(row.get("responsible_unit")));
        view.setTargetGrade(str(row.get("target_grade")));
        view.setAffectedDesc(str(row.get("affected_desc")));
        view.setAiConfidence(str(row.get("ai_confidence")));
        view.setSourceImportId(str(row.get("source_import_id")));
        view.setStatus(str(row.get("status")));
        view.setSnapshot(parseSnapshot(row.get("snapshot_json")));
        String aiDiagnostic = str(row.get("ai_diagnostic"));
        view.setAiDiagnostic(aiDiagnostic);

        boolean snapshotMissing = row.get("snapshot_json") == null;
        boolean diagnosticPresent = aiDiagnostic != null && !aiDiagnostic.trim().isEmpty();
        view.setBasisSufficient(!snapshotMissing && !diagnosticPresent);
        if (snapshotMissing || diagnosticPresent) {
            StringBuilder reason = new StringBuilder();
            if (snapshotMissing) {
                reason.append("依据快照缺失");
            }
            if (diagnosticPresent) {
                if (reason.length() > 0) {
                    reason.append("；");
                }
                reason.append("AI 生成诊断：").append(aiDiagnostic);
            }
            view.setBasisInsufficientReason(reason.toString());
        }

        view.setVersion(((Number) row.get("version")).intValue());
        view.setReviewComment(str(row.get("review_comment")));
        view.setReviewedBy(str(row.get("reviewed_by")));
        view.setReviewedAt(formatTime(row.get("reviewed_at")));
        view.setCreatedAt(formatTime(row.get("created_at")));
        view.setUpdatedAt(formatTime(row.get("updated_at")));
        return view;
    }

    /** 本轮（本批次）评审进度：三态计数（待更新/已生效/不采纳）。 */
    private MajorSuggestionListView.ReviewProgress reviewProgress(Long batchId) {
        MajorSuggestionListView.ReviewProgress progress = new MajorSuggestionListView.ReviewProgress();
        for (Map<String, Object> row : suggestionMapper.countByStatus(batchId)) {
            String status = String.valueOf(row.get("status"));
            int count = ((Number) row.get("cnt")).intValue();
            if (STATUS_PENDING_UPDATE.equals(status)) {
                progress.setPendingUpdate(count);
            } else if (STATUS_EFFECTIVE.equals(status)) {
                progress.setEffective(count);
            } else if (STATUS_NOT_ADOPTED.equals(status)) {
                progress.setNotAdopted(count);
            }
        }
        return progress;
    }

    // ================= 校验与转换 =================

    private static void assertKnownStatus(String status) {
        if (status == null) {
            return;
        }
        for (MajorAdjustmentSuggestion.Status known : MajorAdjustmentSuggestion.Status.values()) {
            if (known.name().equals(status)) {
                return;
            }
        }
        throw new IllegalArgumentException("status 取值非法：" + status
                + "（PENDING_UPDATE/EFFECTIVE/NOT_ADOPTED，db-design.md#ENTITY-24）");
    }

    private static void assertKnownRecommendedType(String recommendedType) {
        if (recommendedType == null) {
            return;
        }
        for (RecommendedType known : RecommendedType.values()) {
            if (known.getCode().equals(recommendedType)) {
                return;
            }
        }
        throw new IllegalArgumentException("recommendedType 取值非法：" + recommendedType
                + "（MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT，db-design.md#ENTITY-24）");
    }

    private static String normalize(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return value.trim();
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String formatTime(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Timestamp) {
            return ((Timestamp) value).toLocalDateTime().format(TIME_FORMAT);
        }
        if (value instanceof LocalDateTime) {
            return ((LocalDateTime) value).format(TIME_FORMAT);
        }
        return String.valueOf(value);
    }

    private static Map<String, Object> parseSnapshot(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readValue(String.valueOf(value), Map.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("依据快照 JSON 解析失败（INV-11）", e);
        }
    }
}
