package com.jLu.service;

// Implements: [REQ-26][AC-32][AC-33][AC-34][INV-12] tasks.md T142 — 课程更新建议提交/审批服务
// spec.md#REQ-26：教师提交→专业负责人审批→生效；未审批/驳回期间原正式课程不变（INV-12）；
//   驳回后退回教师，可修改后重新提交或放弃（AC-33）；生效后新增内容显示新增标记（AC-34 is_new=1），
//   既有课程内容不显示"已更新"（无此标记列，UPDATE 不置 is_new）。
// 状态机（plan.md#2.3 权威，db-design.md#ENTITY-26）：PENDING/EFFECTIVE/REJECTED/ABANDONED；
//   创建即提交→PENDING；approval 仅 PENDING（通过→EFFECTIVE/驳回→REJECTED）；
//   submission/abandonment 仅 REJECTED（重提→PENDING/放弃→ABANDONED）；非法转移 409 显式。
// plan.md#2.7 建议采纳与课程审批：审批通过单事务校验状态→应用正式课程变更→追加审计→版本条件更新，
//   版本号防丢失更新（version 失配 409）；驳回/放弃不触碰正式内容。
// 变更项按 course_update_item INSERT/UPDATE × 四类对象表达（changeType 与 recommendedType 解绑）；
//   应用逻辑与维护链路 change_payload 严格对称（T129~T132 payload 可回放为实体写入）：
//   INSERT×四类对象落实体行（course/course_module/skill_knowledge_point 置 is_new=1，curriculum 无该列），
//   知识点 INSERT 按 payload.tagIds 写 knowledge_point_tag_rel；UPDATE 按 target_id 修改既有行、不置 is_new。
// 失败显式（plan.md#3.6）：400 请求非法 / 404 记录或目标不存在（payload.target_id 悬空）/
//   409 状态非法或版本失配 / 422 变更内容不完整，均不吞错。
// 审计写入与业务事务同提交（plan.md#4.3，AuditRecorder 复用；审批通过留痕"课程更新审批通过"）。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CacheInvalidateClient;
import com.jLu.dto.CourseUpdateActionRequest;
import com.jLu.dto.CourseUpdateApprovalRequest;
import com.jLu.dto.CourseUpdateItemRequest;
import com.jLu.dto.CourseUpdateItemView;
import com.jLu.dto.CourseUpdateSaveRequest;
import com.jLu.dto.CourseUpdateSuggestionDetail;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.CourseUpdateSuggestionMapper;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.mapper.KnowledgePointMapper;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class CourseUpdateService {

    /** 建议状态（db-design.md#ENTITY-26，plan.md#2.3）。 */
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_EFFECTIVE = "EFFECTIVE";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_ABANDONED = "ABANDONED";

    /** 审批决定（spec.md#REQ-26：通过/驳回）。 */
    public static final String DECISION_APPROVE = "通过";
    public static final String DECISION_REJECT = "驳回";

    /** 审计动作（plan.md#4.3 审批通过留痕）。 */
    public static final String AUDIT_APPROVED = "课程更新审批通过";
    static final String AUDIT_TARGET_TYPE = "COURSE_UPDATE_SUGGESTION";

    /** 变更项类型（db-design.md#ENTITY-27，与 recommendedType 解绑）。 */
    static final String CHANGE_INSERT = "INSERT";
    static final String CHANGE_UPDATE = "UPDATE";
    static final String TARGET_CURRICULUM = "CURRICULUM";
    static final String TARGET_COURSE = "COURSE";
    static final String TARGET_COURSE_MODULE = "COURSE_MODULE";
    static final String TARGET_SKP = "SKILL_KNOWLEDGE_POINT";

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(CourseUpdateService.class);

    private final CourseUpdateSuggestionMapper suggestionMapper;
    private final CurriculumMapper curriculumMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final CourseUpdateSuggestionService suggestionService;
    private final AuditRecorder auditRecorder;
    private final Clock clock;
    private final CacheInvalidateClient cacheInvalidateClient;

    public CourseUpdateService(CourseUpdateSuggestionMapper suggestionMapper,
                               CurriculumMapper curriculumMapper,
                               KnowledgePointMapper knowledgePointMapper,
                               CourseUpdateSuggestionService suggestionService,
                               AuditRecorder auditRecorder, Clock clock,
                               CacheInvalidateClient cacheInvalidateClient) {
        this.suggestionMapper = suggestionMapper;
        this.curriculumMapper = curriculumMapper;
        this.knowledgePointMapper = knowledgePointMapper;
        this.suggestionService = suggestionService;
        this.auditRecorder = auditRecorder;
        this.clock = clock;
        this.cacheInvalidateClient = cacheInvalidateClient;
    }

    /** 课程更新建议列表（状态可筛选，REQ-26）。 */
    public List<CourseUpdateSuggestionDetail> listSuggestions(String status) {
        String statusFilter = normalize(status);
        assertKnownStatus(statusFilter);
        List<CourseUpdateSuggestionDetail> details = new ArrayList<CourseUpdateSuggestionDetail>();
        for (Map<String, Object> row : suggestionMapper.selectSuggestions(statusFilter)) {
            details.add(toDetail(row, suggestionMapper.findItemsBySuggestionId(longOf(row.get("id")))));
        }
        return details;
    }

    /** 课程更新建议详情（含变更项）；不存在 → 404。 */
    public CourseUpdateSuggestionDetail getSuggestion(long id) {
        Map<String, Object> row = requireSuggestion(id);
        return toDetail(row, suggestionMapper.findItemsBySuggestionId(id));
    }

    /**
     * 教师提交课程更新建议（创建即提交→PENDING，plan.md#2.3）。
     *
     * @throws BusinessValidationException 变更项为空/枚举非法/内容不完整（422）
     * @throws ResourceNotFoundException   UPDATE 目标不存在（404）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionDetail createSuggestion(CourseUpdateSaveRequest request, Long userId) {
        if (request == null) {
            throw new IllegalArgumentException("请求体必填（plan.md#3.3）");
        }
        List<CourseUpdateItemRequest> items = request.getItems();
        validateItems(items);
        return getSuggestion(suggestionService.createSuggestion(userId, items));
    }

    /**
     * 修改可编辑或驳回稿的变更项（PENDING/REJECTED，plan.md#3.3 PUT /course-updates/{id}）。
     *
     * @throws StateConflictException 状态不允许修改或版本失配（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionDetail updateSuggestion(long id, CourseUpdateSaveRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体必填（plan.md#3.3）");
        }
        requireVersion(request.getVersion());
        Map<String, Object> row = requireSuggestion(id);
        String status = statusOf(row);
        if (!STATUS_PENDING.equals(status) && !STATUS_REJECTED.equals(status)) {
            throw new StateConflictException("仅待审批或已驳回可修改（当前状态：" + status + "，plan.md#3.3）");
        }
        assertVersion(row, request.getVersion());
        List<CourseUpdateItemRequest> items = request.getItems();
        validateItems(items);
        suggestionMapper.deleteItemsBySuggestionId(id);
        for (CourseUpdateItemRequest item : items) {
            suggestionMapper.insertItem(id, item.getChangeType(), item.getTargetType(),
                    targetIdOf(item.getTargetId()), toJson(item.getChangePayload()));
        }
        if (suggestionMapper.updateEdited(id, request.getVersion()) != 1) {
            throw new StateConflictException("并发修改冲突：版本已被其他操作更新（plan.md#2.7）");
        }
        return getSuggestion(id);
    }

    /**
     * 驳回后重新提交（REJECTED→PENDING，AC-33）。
     *
     * @throws StateConflictException 非 REJECTED 或版本失配（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionDetail submitSuggestion(long id, CourseUpdateActionRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体必填（plan.md#3.3）");
        }
        requireVersion(request.getVersion());
        Map<String, Object> row = requireSuggestion(id);
        requireStatus(row, STATUS_REJECTED, "仅已驳回可重新提交（当前状态：%s，AC-33）");
        assertVersion(row, request.getVersion());
        if (suggestionMapper.updateResubmitted(id, request.getVersion()) != 1) {
            throw new StateConflictException("并发提交冲突：状态或版本已被其他操作更新（plan.md#2.7）");
        }
        return getSuggestion(id);
    }

    /**
     * 教师放弃已驳回建议（REJECTED→ABANDONED，AC-33 仅已驳回可放弃）。
     *
     * @throws StateConflictException 非 REJECTED 或版本失配（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionDetail abandonSuggestion(long id, CourseUpdateActionRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体必填（plan.md#3.3）");
        }
        requireVersion(request.getVersion());
        Map<String, Object> row = requireSuggestion(id);
        requireStatus(row, STATUS_REJECTED, "仅已驳回可放弃（当前状态：%s，AC-33）");
        assertVersion(row, request.getVersion());
        if (suggestionMapper.updateAbandoned(id, request.getVersion()) != 1) {
            throw new StateConflictException("并发放弃冲突：状态或版本已被其他操作更新（plan.md#2.7）");
        }
        return getSuggestion(id);
    }

    /**
     * 专业负责人最终审批：通过→单事务应用正式课程变更并生效；驳回→退回教师（AC-33）。
     * <p>
     * Implements: [AC-32][INV-12] 仅 PENDING 审批通过才生效，未审批/驳回期间原正式课程不变；
     * [AC-34] 生效后新增内容 is_new=1、既有内容不置"已更新"；plan.md#2.7 版本条件更新防丢失更新。
     *
     * @throws StateConflictException        非 PENDING 或版本失配（409）
     * @throws ResourceNotFoundException     payload.target_id 悬空（404）
     * @throws BusinessValidationException   变更内容不完整（422）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionDetail approveSuggestion(long id, CourseUpdateApprovalRequest request, Long userId) {
        if (request == null) {
            throw new IllegalArgumentException("请求体必填（plan.md#3.3）");
        }
        String decision = request.getDecision();
        if (!DECISION_APPROVE.equals(decision) && !DECISION_REJECT.equals(decision)) {
            throw new IllegalArgumentException("decision 必须为 通过 或 驳回（spec.md#REQ-26）");
        }
        requireVersion(request.getVersion());
        if (DECISION_REJECT.equals(decision) && isBlank(request.getComment())) {
            throw new IllegalArgumentException("驳回必须填写审批意见（AC-33 退回教师）");
        }
        Map<String, Object> row = requireSuggestion(id);
        requireStatus(row, STATUS_PENDING, "仅待审批可审批（当前状态：%s，spec.md#REQ-26）");
        assertVersion(row, request.getVersion());

        LocalDateTime reviewedAt = LocalDateTime.now(clock);
        boolean approved = DECISION_APPROVE.equals(decision);
        if (approved) {
            // 先全量校验（失败显式、零写入），再应用正式变更（与业务事务同提交，plan.md#2.7）
            List<CourseUpdateItemRequest> items = toItemRequests(suggestionMapper.findItemsBySuggestionId(id));
            if (items.isEmpty()) {
                throw new BusinessValidationException("变更项为空，审批通过无内容可生效（db-design.md#ENTITY-27）")
                        .addDetail("items", "变更项不可为空");
            }
            validateItems(items);
            applyItems(items, longOrNull(row.get("created_by")));
        }
        if (suggestionMapper.updateApproval(id, request.getVersion(),
                approved ? STATUS_EFFECTIVE : STATUS_REJECTED,
                request.getComment(), userId, reviewedAt) != 1) {
            throw new StateConflictException("并发审批冲突：状态或版本已被其他审批更新（plan.md#2.7）");
        }
        if (approved) {
            // 审计写入与业务事务同提交（plan.md#4.3）
            auditRecorder.record(userId, null, AUDIT_APPROVED, AUDIT_TARGET_TYPE, id,
                    "{\"suggestionCode\":\"" + row.get("suggestion_code") + "\",\"decision\":\"" + decision
                            + "\",\"status\":\"" + STATUS_EFFECTIVE + "\"}",
                    reviewedAt);
            // 失效时机④（spec.md#术语表-查询结果缓存）：课程内容生效 → 失效数据服务看板/查询结果缓存
            invalidateQueryResultCache("课程更新审批通过生效（id=" + id + "）");
        }
        return getSuggestion(id);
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

    // ================= 正式课程变更应用（AC-32/AC-34，与维护链路 payload 对称） =================

    /** 按变更项回放为实体写入（INSERT 落新行且置 is_new=1；UPDATE 按 target_id 修改既有行、不置 is_new）。 */
    private void applyItems(List<CourseUpdateItemRequest> items, Long createdBy) {
        for (CourseUpdateItemRequest item : items) {
            Map<String, Object> payload = item.getChangePayload();
            boolean insert = CHANGE_INSERT.equals(item.getChangeType());
            String targetType = item.getTargetType();
            if (TARGET_CURRICULUM.equals(targetType)) {
                if (insert) {
                    curriculumMapper.insertCurriculum(text(payload, "majorName"), text(payload, "academicYear"),
                            text(payload, "versionNo"), text(payload, "remark"), createdBy);
                } else {
                    curriculumMapper.updateCurriculum(targetIdOf(item.getTargetId()),
                            text(payload, "majorName"), text(payload, "academicYear"),
                            text(payload, "versionNo"), text(payload, "remark"));
                }
            } else if (TARGET_COURSE.equals(targetType)) {
                if (insert) {
                    curriculumMapper.insertCourse(longOfPayload(payload, "curriculumId"),
                            text(payload, "courseName"), text(payload, "courseCode"), text(payload, "catalog"),
                            text(payload, "semester"), text(payload, "credit"), intOfPayload(payload, "hours"),
                            longOfPayload(payload, "ownerUserId"), text(payload, "objective"),
                            text(payload, "syllabus"), true);
                } else {
                    curriculumMapper.updateCourseFormal(targetIdOf(item.getTargetId()),
                            text(payload, "courseName"), text(payload, "courseCode"), text(payload, "catalog"),
                            text(payload, "semester"), text(payload, "credit"), intOfPayload(payload, "hours"),
                            longOfPayload(payload, "ownerUserId"), text(payload, "objective"),
                            text(payload, "syllabus"));
                }
            } else if (TARGET_COURSE_MODULE.equals(targetType)) {
                if (insert) {
                    curriculumMapper.insertCourseModule(longOfPayload(payload, "courseId"),
                            text(payload, "moduleName"), intOfPayload(payload, "sortNo"), true);
                } else {
                    curriculumMapper.updateCourseModuleFormal(targetIdOf(item.getTargetId()),
                            text(payload, "moduleName"), intOfPayload(payload, "sortNo"));
                }
            } else {
                List<String> tagIds = tagIdsOf(payload);
                if (insert) {
                    knowledgePointMapper.insertKnowledgePoint(longOfPayload(payload, "moduleId"),
                            text(payload, "skillPointCode"), text(payload, "name"), text(payload, "abilityGoal"), true);
                    long knowledgePointId = knowledgePointMapper.selectLastInsertId();
                    replaceTagRels(knowledgePointId, tagIds);
                } else {
                    long knowledgePointId = targetIdOf(item.getTargetId());
                    knowledgePointMapper.updateKnowledgePointFormal(knowledgePointId,
                            text(payload, "name"), text(payload, "abilityGoal"));
                    replaceTagRels(knowledgePointId, tagIds);
                }
            }
        }
    }

    /** 知识点标签关联按 payload.tagIds 整体替换（ENTITY-23，uk_kp_tag 成对唯一）。 */
    private void replaceTagRels(long knowledgePointId, List<String> tagIds) {
        knowledgePointMapper.deleteTagRelsByKnowledgePointId(knowledgePointId);
        for (String tagId : tagIds) {
            knowledgePointMapper.insertTagRel(knowledgePointId, Long.parseLong(tagId.trim()));
        }
    }

    // ================= 变更项校验（失败显式，与维护链路 payload 对称） =================

    /** 全量校验变更项（枚举/目标存在/内容必填），全部通过后才允许写入。 */
    private void validateItems(List<CourseUpdateItemRequest> items) {
        if (items == null || items.isEmpty()) {
            throw new BusinessValidationException("变更项必填（db-design.md#ENTITY-27）")
                    .addDetail("items", "变更项不可为空");
        }
        for (int i = 0; i < items.size(); i++) {
            validateItem(items.get(i), i);
        }
    }

    private void validateItem(CourseUpdateItemRequest item, int index) {
        String field = "items[" + index + "]";
        if (item == null) {
            throw new BusinessValidationException("变更项不可为 null（db-design.md#ENTITY-27）")
                    .addDetail(field, "变更项不可为空");
        }
        String changeType = item.getChangeType();
        String targetType = item.getTargetType();
        if (!CHANGE_INSERT.equals(changeType) && !CHANGE_UPDATE.equals(changeType)) {
            throw new BusinessValidationException("changeType 取值非法：" + changeType
                    + "（INSERT/UPDATE，db-design.md#ENTITY-27）").addDetail(field + ".changeType", "仅 INSERT/UPDATE");
        }
        if (!TARGET_CURRICULUM.equals(targetType) && !TARGET_COURSE.equals(targetType)
                && !TARGET_COURSE_MODULE.equals(targetType) && !TARGET_SKP.equals(targetType)) {
            throw new BusinessValidationException("targetType 取值非法：" + targetType
                    + "（CURRICULUM/COURSE/COURSE_MODULE/SKILL_KNOWLEDGE_POINT，db-design.md#ENTITY-27）")
                    .addDetail(field + ".targetType", "四类对象之外的取值");
        }
        Map<String, Object> payload = item.getChangePayload();
        if (payload == null) {
            throw new BusinessValidationException("changePayload 不可为空（db-design.md#ENTITY-27）")
                    .addDetail(field + ".changePayload", "变更内容不可为空");
        }
        boolean insert = CHANGE_INSERT.equals(changeType);
        if (insert) {
            if (!isBlank(item.getTargetId())) {
                throw new BusinessValidationException("INSERT 变更项不得携带 targetId（db-design.md#ENTITY-27：INSERT 时为空）")
                        .addDetail(field + ".targetId", "INSERT 时必须为空");
            }
        } else {
            if (isBlank(item.getTargetId())) {
                throw new BusinessValidationException("UPDATE 变更项必填 targetId（db-design.md#ENTITY-27）")
                        .addDetail(field + ".targetId", "修改时必须定位对象");
            }
            assertTargetExists(targetType, targetIdOf(item.getTargetId()));
        }
        // 内容必填（与维护链路 payload schema 对称，同一 payload 可回放为实体写入）
        if (TARGET_CURRICULUM.equals(targetType)) {
            requireText(payload, "majorName", field);
            requireText(payload, "academicYear", field);
            requireText(payload, "versionNo", field);
        } else if (TARGET_COURSE.equals(targetType)) {
            requireText(payload, "courseName", field);
            requireText(payload, "courseCode", field);
            if (insert) {
                assertParentExists(payload, "curriculumId", "课程体系", field);
            }
        } else if (TARGET_COURSE_MODULE.equals(targetType)) {
            requireText(payload, "moduleName", field);
            if (insert) {
                assertParentExists(payload, "courseId", "课程", field);
            }
        } else {
            requireText(payload, "name", field);
            if (insert) {
                requireText(payload, "skillPointCode", field);
                assertParentExists(payload, "moduleId", "课程模块", field);
            }
            tagIdsOf(payload);
        }
    }

    /** UPDATE 目标不存在显式 404（payload.target_id 悬空）。 */
    private void assertTargetExists(String targetType, long targetId) {
        if (TARGET_CURRICULUM.equals(targetType) && curriculumMapper.findCurriculumById(targetId) == null) {
            throw new ResourceNotFoundException("变更项目标课程体系不存在：" + targetId);
        }
        if (TARGET_COURSE.equals(targetType) && curriculumMapper.findCourseById(targetId) == null) {
            throw new ResourceNotFoundException("变更项目标课程不存在：" + targetId);
        }
        if (TARGET_COURSE_MODULE.equals(targetType) && curriculumMapper.findCourseModuleById(targetId) == null) {
            throw new ResourceNotFoundException("变更项目标课程模块不存在：" + targetId);
        }
        if (TARGET_SKP.equals(targetType) && knowledgePointMapper.findKnowledgePointById(targetId) == null) {
            throw new ResourceNotFoundException("变更项目标技能知识点不存在：" + targetId);
        }
    }

    /** INSERT 所属对象必填（422）且不得悬空（404）。 */
    private void assertParentExists(Map<String, Object> payload, String key, String label, String field) {
        if (isBlank(text(payload, key))) {
            throw new BusinessValidationException("变更项所属" + label + "必填（AC-27 不完整内容不得保存为正式内容）")
                    .addDetail(field + "." + key, label + "不可为空");
        }
        Long parentId = longOfPayload(payload, key);
        boolean exists;
        if ("curriculumId".equals(key)) {
            exists = curriculumMapper.findCurriculumById(parentId) != null;
        } else if ("courseId".equals(key)) {
            exists = curriculumMapper.findCourseById(parentId) != null;
        } else {
            exists = curriculumMapper.findCourseModuleById(parentId) != null;
        }
        if (!exists) {
            throw new ResourceNotFoundException("变更项所属" + label + "不存在：" + parentId);
        }
    }

    /** 关联技能标签必填且不重复（AC-27/INV-06，knowledge_point_tag_rel 成对唯一）。 */
    private static List<String> tagIdsOf(Map<String, Object> payload) {
        Object raw = payload.get("tagIds");
        if (!(raw instanceof List) || ((List<?>) raw).isEmpty()) {
            throw new BusinessValidationException("关联技能标签必填（AC-27 不完整内容不得保存为正式内容）")
                    .addDetail("tagIds", "关联技能标签不可为空");
        }
        List<String> tagIds = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (Object element : (List<?>) raw) {
            String tagId = element == null ? "" : String.valueOf(element).trim();
            try {
                Long.parseLong(tagId);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("tagIds 必须为数字 ID：" + tagId, e);
            }
            if (!seen.add(tagId)) {
                throw new BusinessValidationException("关联技能标签重复：" + tagId)
                        .addDetail("tagIds", "标签 ID 重复：" + tagId);
            }
            tagIds.add(tagId);
        }
        return tagIds;
    }

    private static void requireText(Map<String, Object> payload, String key, String field) {
        if (isBlank(text(payload, key))) {
            throw new BusinessValidationException("变更内容必填：" + key + "（AC-27 不完整内容不得保存为正式内容）")
                    .addDetail(field + "." + key, key + "不可为空");
        }
    }

    // ================= 校验与转换 =================

    private Map<String, Object> requireSuggestion(long id) {
        Map<String, Object> row = suggestionMapper.selectById(id);
        if (row == null) {
            throw new ResourceNotFoundException("课程更新建议不存在：" + id);
        }
        return row;
    }

    private static void requireStatus(Map<String, Object> row, String expected, String messagePattern) {
        String status = statusOf(row);
        if (!expected.equals(status)) {
            throw new StateConflictException(String.format(messagePattern, status));
        }
    }

    private static void assertVersion(Map<String, Object> row, Integer version) {
        int current = ((Number) row.get("version")).intValue();
        if (version.intValue() != current) {
            throw new StateConflictException("版本失配，操作未应用（提交 version=" + version
                    + "，当前 version=" + current + "，plan.md#2.7 防丢失更新）");
        }
    }

    private static void requireVersion(Integer version) {
        if (version == null) {
            throw new IllegalArgumentException("version 必填（防丢失更新，plan.md#2.7）");
        }
    }

    private static void assertKnownStatus(String status) {
        if (status == null) {
            return;
        }
        for (String known : new String[] {STATUS_PENDING, STATUS_EFFECTIVE, STATUS_REJECTED, STATUS_ABANDONED}) {
            if (known.equals(status)) {
                return;
            }
        }
        throw new IllegalArgumentException("status 取值非法：" + status
                + "（PENDING/EFFECTIVE/REJECTED/ABANDONED，db-design.md#ENTITY-26）");
    }

    /** 变更项行 → 请求形态（复用同一校验/应用逻辑）。 */
    private static List<CourseUpdateItemRequest> toItemRequests(List<Map<String, Object>> rows) {
        List<CourseUpdateItemRequest> items = new ArrayList<CourseUpdateItemRequest>();
        for (Map<String, Object> row : rows) {
            CourseUpdateItemRequest item = new CourseUpdateItemRequest();
            item.setChangeType(str(row.get("change_type")));
            item.setTargetType(str(row.get("target_type")));
            item.setTargetId(row.get("target_id") == null ? null : String.valueOf(longOf(row.get("target_id"))));
            item.setChangePayload(parsePayload(row.get("change_payload")));
            items.add(item);
        }
        return items;
    }

    private static CourseUpdateSuggestionDetail toDetail(Map<String, Object> row, List<Map<String, Object>> itemRows) {
        CourseUpdateSuggestionDetail detail = new CourseUpdateSuggestionDetail();
        detail.setId(str(row.get("id")));
        detail.setSuggestionCode(str(row.get("suggestion_code")));
        detail.setStatus(str(row.get("status")));
        detail.setCreatedBy(str(row.get("created_by")));
        detail.setVersion(((Number) row.get("version")).intValue());
        detail.setReviewComment(str(row.get("review_comment")));
        detail.setReviewedBy(str(row.get("reviewed_by")));
        detail.setReviewedAt(formatTime(row.get("reviewed_at")));
        List<CourseUpdateItemView> items = new ArrayList<CourseUpdateItemView>();
        for (Map<String, Object> itemRow : itemRows) {
            CourseUpdateItemView view = new CourseUpdateItemView();
            view.setId(str(itemRow.get("id")));
            view.setChangeType(str(itemRow.get("change_type")));
            view.setTargetType(str(itemRow.get("target_type")));
            view.setTargetId(str(itemRow.get("target_id")));
            view.setChangePayload(parsePayload(itemRow.get("change_payload")));
            items.add(view);
        }
        detail.setItems(items);
        detail.setCreatedAt(formatTime(row.get("created_at")));
        detail.setUpdatedAt(formatTime(row.get("updated_at")));
        return detail;
    }

    private static Map<String, Object> parsePayload(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readValue(String.valueOf(value), Map.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("课程更新变更内容 JSON 解析失败", e);
        }
    }

    private static String toJson(Map<String, Object> payload) {
        try {
            return OBJECT_MAPPER.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("课程更新变更内容序列化失败", e);
        }
    }

    private static String text(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static Long longOfPayload(Map<String, Object> payload, String key) {
        String raw = text(payload, key);
        if (isBlank(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " 必须为数字 ID：" + raw, e);
        }
    }

    private static Integer intOfPayload(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " 必须为整数：" + value, e);
        }
    }

    private static Long targetIdOf(String raw) {
        if (isBlank(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("targetId 必须为数字 ID：" + raw, e);
        }
    }

    private static long longOf(Object value) {
        return ((Number) value).longValue();
    }

    private static Long longOrNull(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static String statusOf(Map<String, Object> row) {
        return str(row.get("status"));
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String normalize(String value) {
        return isBlank(value) ? null : value.trim();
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
}
