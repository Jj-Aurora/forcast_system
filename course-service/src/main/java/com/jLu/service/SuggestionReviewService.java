package com.jLu.service;

// Implements: [REQ-25][AC-31][AC-32][INV-12] tasks.md T139/T140 — 专业调整建议查询与评审采纳服务
// 用户裁决 2026-12-11（推翻 2026-12-04「不写课程四类实体」，plan.md#2.3）：专业负责人采纳=专业调整决策
//   正式生效，且单事务内按建议项变更载荷直接写入课程四类实体（采纳即生效）：
//   major_suggestion_item.target_id 空=INSERT 落新行（course/course_module/skill_knowledge_point 置 is_new=1，
//   AC-34），非空=UPDATE 合并行字段（不置 is_new）；skill_knowledge_point 带 tagIds 时整体替换
//   knowledge_point_tag_rel 并经标签存在性校验（REL-18，不写悬空关联）；无建议项的建议采纳仅生效决策状态+审计；
//   失败显式（400/404/422/503）整单回滚不生效（plan.md#1.5）。
//   不采纳→NOT_ADOPTED 不触碰正式内容（AC-32/INV-12）。
// plan.md#2.7 建议采纳：单事务校验状态→应用正式变更→追加审计，版本号防丢失更新。
// spec.md#REQ-25：每项建议可追溯依据（INV-11 快照）、影响评估、本轮评审进度；
//   异常分支：依据不足（ai_diagnostic 非空或 snapshot_json 缺失）不得以完整依据状态展示。
// 失败显式（plan.md#3.6）：400 请求非法 / 404 记录不存在 / 409 状态非法或版本失配，语义分明不吞错。
// 审计写入与业务事务同提交（plan.md#4.3，AuditRecorder 复用）。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CacheInvalidateClient;
import com.jLu.client.StandardTagExistenceClient;
import com.jLu.dto.MajorSuggestionListView;
import com.jLu.dto.MajorSuggestionView;
import com.jLu.dto.SkillTagExistenceRequest;
import com.jLu.dto.SkillTagExistenceResponse;
import com.jLu.dto.SuggestionReviewRequest;
import com.jLu.entity.MajorAdjustmentSuggestion;
import com.jLu.entity.RecommendedType;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.mapper.KnowledgePointMapper;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
    private final CurriculumMapper curriculumMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final StandardTagExistenceClient standardTagExistenceClient;
    private final AuditRecorder auditRecorder;
    private final Clock clock;
    private final CacheInvalidateClient cacheInvalidateClient;

    public SuggestionReviewService(MajorAdjustmentSuggestionMapper suggestionMapper,
                                   CurriculumMapper curriculumMapper,
                                   KnowledgePointMapper knowledgePointMapper,
                                   StandardTagExistenceClient standardTagExistenceClient,
                                   AuditRecorder auditRecorder, Clock clock,
                                   CacheInvalidateClient cacheInvalidateClient) {
        this.suggestionMapper = Objects.requireNonNull(suggestionMapper, "suggestionMapper");
        this.curriculumMapper = Objects.requireNonNull(curriculumMapper, "curriculumMapper");
        this.knowledgePointMapper = Objects.requireNonNull(knowledgePointMapper, "knowledgePointMapper");
        this.standardTagExistenceClient = Objects.requireNonNull(standardTagExistenceClient, "standardTagExistenceClient");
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
            MajorSuggestionView view = toView(row);
            view.setChangeItems(changeItemsOf(((Number) row.get("id")).longValue()));
            items.add(view);
        }
        MajorSuggestionListView listView = new MajorSuggestionListView();
        listView.setItems(items);
        listView.setReviewProgress(reviewProgress(batchId));
        return listView;
    }

    /** 建议详情：依据快照（INV-11）、影响评估、依据充分性、变更明细（plan.md#3.5 契约）；不存在 → 404。 */
    public MajorSuggestionView getSuggestion(long id) {
        Map<String, Object> row = suggestionMapper.selectById(id);
        if (row == null) {
            throw new ResourceNotFoundException("专业调整建议不存在：" + id);
        }
        MajorSuggestionView view = toView(row);
        view.setChangeItems(changeItemsOf(id));
        return view;
    }

    /**
     * 评审采纳/不采纳：单事务校验→应用正式变更→审计留痕（2026-12-11 裁决：采纳即生效）。
     * <p>
     * Implements: [AC-31] 采纳或不采纳决定；[AC-32][INV-12] 未采纳前正式课程不变，采纳后建议项变更
     * 直接写入课程四类实体生效（无建议项仅生效决策状态）；plan.md#2.7 版本条件更新防丢失更新（version 失配 409）。
     * 仅 PENDING_UPDATE 可评审；已生效/不采纳重复评审 → 409 显式；记录不存在 → 404；
     * 建议项非法/目标悬空/载荷不完整/载荷含契约外字段/关联标签不存在 → 400/404/422 显式，整单回滚不生效。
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

        // 采纳即生效（2026-12-11 裁决，plan.md#2.3）：先整体校验建议项（失败显式，未写任何数据），再生效
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        if (DECISION_ADOPT.equals(decision)) {
            items = suggestionMapper.selectItemsBySuggestionId(id);
            validateItems(items);
        }
        // 采纳 → EFFECTIVE 且应用建议项变更写入正式实体；不采纳 → NOT_ADOPTED（不触碰正式内容）
        String nextStatus = DECISION_ADOPT.equals(decision) ? STATUS_EFFECTIVE : STATUS_NOT_ADOPTED;
        LocalDateTime reviewedAt = LocalDateTime.now(clock);
        int updated = suggestionMapper.updateReview(id, currentVersion, nextStatus,
                request.getComment(), userId, reviewedAt);
        if (updated != 1) {
            throw new StateConflictException("并发评审冲突：状态或版本已被其他评审更新（plan.md#2.7）");
        }
        if (DECISION_ADOPT.equals(decision)) {
            applyItems(items, userId);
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
        MajorSuggestionView view = toView(suggestionMapper.selectById(id));
        view.setChangeItems(changeItemsOf(id));
        return view;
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

    // ================= 采纳落库（2026-12-11 裁决：建议项变更直接写入课程四类实体，plan.md#2.3） =================

    private static final String TARGET_CURRICULUM = "CURRICULUM";
    private static final String TARGET_COURSE = "COURSE";
    private static final String TARGET_MODULE = "COURSE_MODULE";
    private static final String TARGET_KNOWLEDGE_POINT = "SKILL_KNOWLEDGE_POINT";

    /** changePayload 键白名单（plan.md#3.4 行字段，取 applyItems 实际消费键的并集）：契约外字段显式 422 整单回滚，禁止静默忽略成空操作。 */
    private static final Map<String, List<String>> ALLOWED_PAYLOAD_KEYS = buildAllowedPayloadKeys();

    private static Map<String, List<String>> buildAllowedPayloadKeys() {
        Map<String, List<String>> allowed = new LinkedHashMap<>();
        allowed.put(TARGET_CURRICULUM, Arrays.asList("majorName", "academicYear", "versionNo", "remark"));
        allowed.put(TARGET_COURSE, Arrays.asList("curriculumId", "courseName", "courseCode", "catalog", "semester",
                "credit", "hours", "ownerUserId", "objective", "syllabus"));
        allowed.put(TARGET_MODULE, Arrays.asList("courseId", "moduleName", "sortNo"));
        allowed.put(TARGET_KNOWLEDGE_POINT,
                Arrays.asList("moduleId", "skillPointCode", "name", "abilityGoal", "tagIds"));
        return Collections.unmodifiableMap(allowed);
    }

    /** 校验 changePayload 键在白名单内（2026-12-12 用户裁决）：违规键点名报错，如 AI 直出 outline/positioning 对不上 objective/syllabus。 */
    private static void requirePayloadKeysAllowed(String targetType, Map<String, Object> payload) {
        List<String> allowed = ALLOWED_PAYLOAD_KEYS.get(targetType);
        List<String> illegal = new ArrayList<>();
        for (String key : payload.keySet()) {
            if (!allowed.contains(key)) {
                illegal.add(key);
            }
        }
        if (!illegal.isEmpty()) {
            throw new BusinessValidationException("建议项 changePayload 含契约外字段：" + String.join("、", illegal)
                    + "（plan.md#3.4 " + targetType + " 允许字段：" + String.join("/", allowed)
                    + "），整单回滚不生效，不静默忽略")
                    .addDetail("changePayload", "契约外字段：" + String.join("、", illegal));
        }
    }

    /** 整体校验建议项（全部通过才开始写，失败显式整单回滚）：对象类型、目标悬空、INSERT 载荷完整性、标签存在性。 */
    private void validateItems(List<Map<String, Object>> items) {
        for (Map<String, Object> item : items) {
            String targetType = str(item.get("target_type"));
            Long targetId = longOf(item.get("target_id"));
            Map<String, Object> payload = parsePayload(item.get("change_payload"));
            if (TARGET_CURRICULUM.equals(targetType)) {
                if (targetId == null) {
                    requireFields(payload, "majorName", "academicYear", "versionNo");
                } else {
                    requireTarget(curriculumMapper.findCurriculumById(targetId), "课程体系", targetId);
                }
            } else if (TARGET_COURSE.equals(targetType)) {
                if (targetId == null) {
                    requireFields(payload, "curriculumId", "courseName", "courseCode");
                } else {
                    requireTarget(curriculumMapper.findCourseById(targetId), "课程", targetId);
                }
            } else if (TARGET_MODULE.equals(targetType)) {
                if (targetId == null) {
                    requireFields(payload, "courseId", "moduleName");
                } else {
                    requireTarget(curriculumMapper.findCourseModuleById(targetId), "课程模块", targetId);
                }
            } else if (TARGET_KNOWLEDGE_POINT.equals(targetType)) {
                if (targetId == null) {
                    requireFields(payload, "moduleId", "skillPointCode", "name", "abilityGoal");
                    requireTagIdsExist(payload);
                } else {
                    requireTarget(knowledgePointMapper.findKnowledgePointById(targetId), "技能知识点", targetId);
                    if (payload.containsKey("tagIds")) {
                        requireTagIdsExist(payload);
                    }
                }
            } else {
                throw new IllegalArgumentException("建议项变更对象类型非法：" + targetType
                        + "（plan.md#2.3：CURRICULUM/COURSE/COURSE_MODULE/SKILL_KNOWLEDGE_POINT）");
            }
            requirePayloadKeysAllowed(targetType, payload);
        }
    }

    /** 按建议项回放为实体写入（INSERT 落新行置 is_new=1；UPDATE 合并行字段、不置 is_new；已整体校验通过）。 */
    private void applyItems(List<Map<String, Object>> items, Long userId) {
        for (Map<String, Object> item : items) {
            String targetType = str(item.get("target_type"));
            Long targetId = longOf(item.get("target_id"));
            Map<String, Object> payload = parsePayload(item.get("change_payload"));
            if (TARGET_CURRICULUM.equals(targetType)) {
                if (targetId == null) {
                    curriculumMapper.insertCurriculum(text(payload, "majorName"), text(payload, "academicYear"),
                            text(payload, "versionNo"), text(payload, "remark"), userId);
                } else {
                    Map<String, Object> row = curriculumMapper.findCurriculumById(targetId);
                    curriculumMapper.updateCurriculum(targetId,
                            mergedText(payload, row, "majorName", "major_name"),
                            mergedText(payload, row, "academicYear", "academic_year"),
                            mergedText(payload, row, "versionNo", "version_no"),
                            mergedText(payload, row, "remark", "remark"));
                }
            } else if (TARGET_COURSE.equals(targetType)) {
                if (targetId == null) {
                    curriculumMapper.insertCourse(longOf(payload.get("curriculumId")), text(payload, "courseName"),
                            text(payload, "courseCode"), text(payload, "catalog"), text(payload, "semester"),
                            text(payload, "credit"), intOfPayload(payload, "hours"), longOf(payload.get("ownerUserId")),
                            text(payload, "objective"), text(payload, "syllabus"), true);
                } else {
                    Map<String, Object> row = curriculumMapper.findCourseById(targetId);
                    curriculumMapper.updateCourseFormal(targetId,
                            mergedText(payload, row, "courseName", "course_name"),
                            mergedText(payload, row, "courseCode", "course_code"),
                            mergedText(payload, row, "catalog", "catalog"),
                            mergedText(payload, row, "semester", "semester"),
                            mergedText(payload, row, "credit", "credit"),
                            mergedInt(payload, row, "hours", "hours"),
                            mergedLong(payload, row, "ownerUserId", "owner_user_id"),
                            mergedText(payload, row, "objective", "objective"),
                            mergedText(payload, row, "syllabus", "syllabus"));
                }
            } else if (TARGET_MODULE.equals(targetType)) {
                if (targetId == null) {
                    // sort_no 为排序提示非业务必填：缺省 1（INSERT 语义，非掩盖错误）
                    Integer sortNo = intOfPayload(payload, "sortNo");
                    curriculumMapper.insertCourseModule(longOf(payload.get("courseId")), text(payload, "moduleName"),
                            sortNo == null ? Integer.valueOf(1) : sortNo, true);
                } else {
                    Map<String, Object> row = curriculumMapper.findCourseModuleById(targetId);
                    curriculumMapper.updateCourseModuleFormal(targetId,
                            mergedText(payload, row, "moduleName", "module_name"),
                            mergedInt(payload, row, "sortNo", "sort_no"));
                }
            } else if (TARGET_KNOWLEDGE_POINT.equals(targetType)) {
                if (targetId == null) {
                    knowledgePointMapper.insertKnowledgePoint(longOf(payload.get("moduleId")),
                            text(payload, "skillPointCode"), text(payload, "name"), text(payload, "abilityGoal"), true);
                    replaceTagRels(knowledgePointMapper.selectLastInsertId(), tagIdsOf(payload));
                } else {
                    Map<String, Object> row = knowledgePointMapper.findKnowledgePointById(targetId);
                    knowledgePointMapper.updateKnowledgePointFormal(targetId,
                            mergedText(payload, row, "name", "name"),
                            mergedText(payload, row, "abilityGoal", "ability_goal"));
                    if (payload.containsKey("tagIds")) {
                        replaceTagRels(targetId, tagIdsOf(payload));
                    }
                }
            }
        }
    }

    /** 知识点标签关联整体替换（ENTITY-23）；仅写入已通过存在性校验的标签 ID。 */
    private void replaceTagRels(long knowledgePointId, List<String> tagIds) {
        knowledgePointMapper.deleteTagRelsByKnowledgePointId(knowledgePointId);
        for (String tagId : tagIds) {
            knowledgePointMapper.insertTagRel(knowledgePointId, Long.parseLong(tagId.trim()));
        }
    }

    private static Map<String, Object> parsePayload(Object raw) {
        if (raw == null) {
            return new LinkedHashMap<String, Object>();
        }
        if (raw instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) raw;
            return map;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = OBJECT_MAPPER.readValue(String.valueOf(raw), Map.class);
            return map;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("建议项 change_payload 非法 JSON：" + e.getMessage());
        }
    }

    private static void requireFields(Map<String, Object> payload, String... keys) {
        for (String key : keys) {
            Object value = payload.get(key);
            if (value == null || (value instanceof String && ((String) value).trim().isEmpty())) {
                throw new BusinessValidationException("建议项载荷不完整：INSERT 缺少必填字段 " + key
                        + "（plan.md#2.3 变更载荷=行字段映射）")
                        .addDetail("changePayload", "缺少必填字段：" + key);
            }
        }
    }

    private static void requireTarget(Map<String, Object> row, String label, long targetId) {
        if (row == null) {
            throw new ResourceNotFoundException(label + "不存在，建议项目标悬空：" + targetId + "（采纳未生效）");
        }
    }

    /** 关联标签存在性校验（REL-18）：不存在/已停用 → 422 点名无效 ID，不写悬空关联；服务不可用 → 503 不静默采纳。 */
    private void requireTagIdsExist(Map<String, Object> payload) {
        List<String> tagIds = tagIdsOf(payload);
        if (tagIds.isEmpty()) {
            throw new BusinessValidationException("建议项载荷不完整：技能知识点 tagIds 不可为空（AC-27/REL-18）")
                    .addDetail("changePayload", "tagIds 不可为空");
        }
        SkillTagExistenceRequest existenceRequest = new SkillTagExistenceRequest();
        existenceRequest.setTagIds(tagIds);
        SkillTagExistenceResponse response;
        try {
            response = standardTagExistenceClient.checkExistence(existenceRequest);
        } catch (RuntimeException e) {
            throw new RemoteServiceUnavailableException("data-service",
                    "标准技能标签服务不可用，关联校验失败，采纳未生效（plan.md#1.5）：" + e.getMessage());
        }
        if (response == null || response.getExistingTagIds() == null) {
            throw new RemoteServiceUnavailableException("data-service",
                    "标准技能标签服务响应无效，关联校验失败，采纳未生效（plan.md#1.5）");
        }
        Set<String> existing = new HashSet<String>();
        for (String existingTagId : response.getExistingTagIds()) {
            existing.add(existingTagId.trim());
        }
        for (String tagId : tagIds) {
            if (!existing.contains(tagId.trim())) {
                throw new BusinessValidationException("关联技能标签不存在或已停用：" + tagId.trim()
                        + "（REL-18 不写悬空关联，采纳未生效）")
                        .addDetail("tagIds", "无效标签 ID：" + tagId.trim());
            }
        }
    }

    private static List<String> tagIdsOf(Map<String, Object> payload) {
        List<String> tagIds = new ArrayList<String>();
        Object raw = payload.get("tagIds");
        if (raw instanceof List) {
            for (Object element : (List<?>) raw) {
                if (element != null && String.valueOf(element).trim().length() > 0) {
                    tagIds.add(String.valueOf(element).trim());
                }
            }
        }
        return tagIds;
    }

    private static String text(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static Integer intOfPayload(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? null : (value instanceof Number
                ? ((Number) value).intValue() : Integer.valueOf(String.valueOf(value).trim()));
    }

    private static Long longOf(Object value) {
        return value == null ? null : (value instanceof Number
                ? ((Number) value).longValue() : Long.valueOf(String.valueOf(value).trim()));
    }

    private static String mergedText(Map<String, Object> payload, Map<String, Object> row,
                                     String payloadKey, String rowKey) {
        return payload.containsKey(payloadKey) ? text(payload, payloadKey) : str(row.get(rowKey));
    }

    private static Integer mergedInt(Map<String, Object> payload, Map<String, Object> row,
                                     String payloadKey, String rowKey) {
        return payload.containsKey(payloadKey) ? intOfPayload(payload, payloadKey)
                : (row.get(rowKey) == null ? null : ((Number) row.get(rowKey)).intValue());
    }

    private static Long mergedLong(Map<String, Object> payload, Map<String, Object> row,
                                   String payloadKey, String rowKey) {
        return payload.containsKey(payloadKey) ? longOf(payload.get(payloadKey))
                : (row.get(rowKey) == null ? null : ((Number) row.get(rowKey)).longValue());
    }

    // ================= 视图映射 =================

    /** 建议项变更明细（plan.md#3.5 契约 changeItems：targetId String/null 序列化，采纳回放载荷可查看）。 */
    private List<MajorSuggestionView.ChangeItem> changeItemsOf(long suggestionId) {
        List<MajorSuggestionView.ChangeItem> changeItems = new ArrayList<MajorSuggestionView.ChangeItem>();
        for (Map<String, Object> item : suggestionMapper.selectItemsBySuggestionId(suggestionId)) {
            MajorSuggestionView.ChangeItem changeItem = new MajorSuggestionView.ChangeItem();
            changeItem.setTargetType(str(item.get("target_type")));
            changeItem.setTargetId(str(item.get("target_id")));
            changeItem.setChangePayload(parsePayload(item.get("change_payload")));
            changeItems.add(changeItem);
        }
        return changeItems;
    }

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
