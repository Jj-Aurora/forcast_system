package com.jLu.service;

// Implements: [REQ-22][AC-27][AC-28][INV-06][REL-18] tasks.md T132 — 技能知识点维护服务
// spec.md#REQ-22（技能知识点字段为技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签；
//   名称只使用一个字段，不拆分；技能标签独立维护）、AC-27（必填不完整不得静默保存为正式内容→422）、
//   AC-28/INV-06（知识点与标签是不同对象，经 knowledge_point_tag_rel N:M 关联，视图独立表达）。
// 维护→建议→审批链路（plan.md#3.3 附注、db-design.md#ENTITY-22）：新建/修改仅生成
//   SKILL_KNOWLEDGE_POINT/INSERT|UPDATE 课程更新建议（PENDING，change_payload 含 tagIds），
//   不写 skill_knowledge_point/knowledge_point_tag_rel 正式表（INV-12）。
// 关联标签不存在显式提示（用户裁决 2026-12-04 选项 B，plan.md#3.4 REL-18）：tagIds 经数据服务
//   POST /internal/skills/tags/existence 校验存在且启用——不存在/已停用 → 422 点名无效 ID；
//   标签服务不可用 → 显式 503（RemoteServiceUnavailableException），不静默保存（plan.md#1.5）。
// 版本令牌=行内容指纹（自裁，ENTITY-22 无 version 列，support/VersionFingerprint）。
import com.jLu.client.StandardTagExistenceClient;
import com.jLu.dto.CourseUpdateSuggestionView;
import com.jLu.dto.KnowledgePointSaveRequest;
import com.jLu.dto.KnowledgePointView;
import com.jLu.dto.SkillTagExistenceRequest;
import com.jLu.dto.SkillTagExistenceResponse;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.mapper.KnowledgePointMapper;
import com.jLu.support.VersionFingerprint;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 技能知识点维护服务（全校课程，教师维护→建议→审批）。 */
@Service
public class KnowledgePointService {

    /** 时间戳序列化（contracts 口径：ISO 8601，yyyy-MM-dd'T'HH:mm:ss）。 */
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final KnowledgePointMapper knowledgePointMapper;
    private final CurriculumMapper curriculumMapper;
    private final CourseUpdateSuggestionService courseUpdateSuggestionService;
    private final StandardTagExistenceClient standardTagExistenceClient;

    public KnowledgePointService(KnowledgePointMapper knowledgePointMapper,
                                 CurriculumMapper curriculumMapper,
                                 CourseUpdateSuggestionService courseUpdateSuggestionService,
                                 StandardTagExistenceClient standardTagExistenceClient) {
        this.knowledgePointMapper = knowledgePointMapper;
        this.curriculumMapper = curriculumMapper;
        this.courseUpdateSuggestionService = courseUpdateSuggestionService;
        this.standardTagExistenceClient = standardTagExistenceClient;
    }

    /** 课程下的技能知识点列表（GET /courses/{id}/knowledge-points）。 */
    public List<KnowledgePointView> listKnowledgePoints(Long courseId) {
        if (curriculumMapper.findCourseById(courseId) == null) {
            throw new ResourceNotFoundException("课程不存在：" + courseId);
        }
        List<Map<String, Object>> rows = knowledgePointMapper.listKnowledgePointsByCourseId(courseId);
        Map<Long, List<String>> tagIdsByKnowledgePoint = loadTagIds(rows);
        List<KnowledgePointView> views = new ArrayList<KnowledgePointView>();
        for (Map<String, Object> row : rows) {
            long knowledgePointId = ((Number) row.get("id")).longValue();
            views.add(knowledgePointView(row, tagIdsByKnowledgePoint.get(knowledgePointId)));
        }
        return views;
    }

    /**
     * 新建技能知识点（plan.md#3.3 POST /courses/{id}/knowledge-points）=SKILL_KNOWLEDGE_POINT/INSERT 建议。
     *
     * @throws ResourceNotFoundException           课程不存在（404）
     * @throws IllegalArgumentException           ID 参数非数字（400）
     * @throws BusinessValidationException         必填缺失/标签不存在或已停用（422）
     * @throws StateConflictException              技能点编码重复或重复提交（409）
     * @throws RemoteServiceUnavailableException   标签服务不可用（503）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionView createKnowledgePoint(Long courseId, KnowledgePointSaveRequest request,
                                                           Long userId) {
        if (curriculumMapper.findCourseById(courseId) == null) {
            throw new ResourceNotFoundException("课程不存在：" + courseId);
        }
        if (request == null) {
            throw new BusinessValidationException("技能知识点资料不可为 null");
        }
        String skillPointCode = requireText(request.getSkillPointCode(), "skillPointCode", "技能点编码");
        Long moduleId = requireModuleId(request.getModuleId());
        Map<String, Object> module = curriculumMapper.findCourseModuleById(moduleId);
        if (module == null || ((Number) module.get("course_id")).longValue() != courseId.longValue()) {
            throw new BusinessValidationException("所属模块不存在或不属于该课程：" + moduleId)
                    .addDetail("moduleId", "所属模块不存在或不属于该课程");
        }
        String name = requireText(request.getName(), "name", "知识技能点名称");
        String abilityGoal = trimOrNull(request.getAbilityGoal());
        List<String> tagIds = requireTagIds(request.getTagIds());
        validateTagIdsExist(tagIds);
        Map<String, Object> key = new LinkedHashMap<String, Object>();
        key.put("skillPointCode", skillPointCode);
        if (knowledgePointMapper.findKnowledgePointIdByCode(skillPointCode) != null
                || courseUpdateSuggestionService.hasPendingInsertConflict("SKILL_KNOWLEDGE_POINT", key)) {
            throw new StateConflictException("技能点编码已存在：" + skillPointCode);
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("skillPointCode", skillPointCode);
        payload.put("moduleId", String.valueOf(moduleId));
        payload.put("name", name);
        payload.put("abilityGoal", abilityGoal);
        payload.put("tagIds", tagIds);
        return courseUpdateSuggestionService.recordChange(userId, "INSERT", "SKILL_KNOWLEDGE_POINT", null, payload);
    }

    /**
     * 修改技能知识点（plan.md#3.3 PUT /knowledge-points/{id}：知识点资料、版本）=SKILL_KNOWLEDGE_POINT/UPDATE 建议。
     *
     * @throws ResourceNotFoundException           技能知识点不存在（404）
     * @throws IllegalArgumentException           版本缺失（400）
     * @throws BusinessValidationException         必填缺失/标签不存在或已停用（422）
     * @throws StateConflictException              版本不匹配（409）
     * @throws RemoteServiceUnavailableException   标签服务不可用（503）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionView updateKnowledgePoint(Long id, KnowledgePointSaveRequest request, Long userId) {
        Map<String, Object> row = knowledgePointMapper.findKnowledgePointById(id);
        if (row == null) {
            throw new ResourceNotFoundException("技能知识点不存在：" + id);
        }
        if (request == null || request.getVersion() == null || request.getVersion().trim().isEmpty()) {
            throw new IllegalArgumentException("版本必填（plan.md#3.3 知识点资料、版本）");
        }
        if (!knowledgePointVersion(row).equals(request.getVersion().trim())) {
            throw new StateConflictException("版本不匹配，禁止覆盖他人修改：" + id);
        }
        String name = requireText(request.getName(), "name", "知识技能点名称");
        String abilityGoal = trimOrNull(request.getAbilityGoal());
        List<String> tagIds = requireTagIds(request.getTagIds());
        validateTagIdsExist(tagIds);
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("name", name);
        payload.put("abilityGoal", abilityGoal);
        payload.put("tagIds", tagIds);
        return courseUpdateSuggestionService.recordChange(userId, "UPDATE", "SKILL_KNOWLEDGE_POINT", id, payload);
    }

    // ---------- 校验与派生 ----------

    /** 关联标签存在性校验（REL-18，用户裁决 2026-12-04 选项 B）：不存在/已停用 → 422 点名无效 ID。 */
    private void validateTagIdsExist(List<String> tagIds) {
        SkillTagExistenceRequest existenceRequest = new SkillTagExistenceRequest();
        existenceRequest.setTagIds(tagIds);
        SkillTagExistenceResponse response;
        try {
            response = standardTagExistenceClient.checkExistence(existenceRequest);
        } catch (RuntimeException e) {
            throw new RemoteServiceUnavailableException("data-service",
                    "标准技能标签服务不可用，关联校验失败，未保存变更（plan.md#1.5）：" + e.getMessage());
        }
        if (response == null || response.getExistingTagIds() == null) {
            throw new RemoteServiceUnavailableException("data-service",
                    "标准技能标签服务响应无效，关联校验失败，未保存变更（plan.md#1.5）");
        }
        Set<Long> existing = new HashSet<Long>();
        for (String existingTagId : response.getExistingTagIds()) {
            existing.add(Long.valueOf(existingTagId.trim()));
        }
        List<String> invalid = new ArrayList<String>();
        for (String tagId : tagIds) {
            if (!existing.contains(Long.valueOf(tagId.trim())) && !invalid.contains(tagId)) {
                invalid.add(tagId);
            }
        }
        if (!invalid.isEmpty()) {
            throw new BusinessValidationException("关联技能标签不存在或已停用：" + join(invalid))
                    .addDetail("tagIds", "无效标签 ID：" + join(invalid));
        }
    }

    private List<String> requireTagIds(List<String> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            throw new BusinessValidationException("关联技能标签必填（AC-27 知识点包含关联技能标签，不完整内容不得保存）")
                    .addDetail("tagIds", "关联技能标签不可为空");
        }
        List<String> normalized = new ArrayList<String>();
        for (String tagId : tagIds) {
            if (tagId == null || tagId.trim().isEmpty()) {
                throw new BusinessValidationException("关联技能标签必填（AC-27 不完整内容不得保存为正式内容）")
                        .addDetail("tagIds", "标签 ID 不可为空");
            }
            String trimmed = tagId.trim();
            try {
                Long.parseLong(trimmed);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("tagIds 必须为数字 ID：" + trimmed, e);
            }
            normalized.add(trimmed);
        }
        return normalized;
    }

    private static Long requireModuleId(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            throw new BusinessValidationException("所属模块必填（AC-27 不完整内容不得保存为正式内容）")
                    .addDetail("moduleId", "所属模块不可为空");
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("moduleId 必须为数字 ID：" + trimmed, e);
        }
    }

    private static String requireText(String value, String field, String label) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty()) {
            throw new BusinessValidationException(label + "必填（AC-27 不完整内容不得保存为正式内容）")
                    .addDetail(field, label + "不可为空");
        }
        return trimmed;
    }

    private static String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Map<Long, List<String>> loadTagIds(List<Map<String, Object>> rows) {
        Map<Long, List<String>> tagIdsByKnowledgePoint = new HashMap<Long, List<String>>();
        List<Long> knowledgePointIds = new ArrayList<Long>();
        for (Map<String, Object> row : rows) {
            long id = ((Number) row.get("id")).longValue();
            knowledgePointIds.add(id);
            tagIdsByKnowledgePoint.put(id, new ArrayList<String>());
        }
        if (knowledgePointIds.isEmpty()) {
            return tagIdsByKnowledgePoint;
        }
        for (Map<String, Object> rel : knowledgePointMapper.findTagIdsByKnowledgePointIds(knowledgePointIds)) {
            long knowledgePointId = ((Number) rel.get("knowledge_point_id")).longValue();
            tagIdsByKnowledgePoint.get(knowledgePointId).add(String.valueOf(((Number) rel.get("standard_tag_id")).longValue()));
        }
        return tagIdsByKnowledgePoint;
    }

    private static KnowledgePointView knowledgePointView(Map<String, Object> row, List<String> tagIds) {
        KnowledgePointView view = new KnowledgePointView();
        view.setId(String.valueOf(((Number) row.get("id")).longValue()));
        view.setModuleId(String.valueOf(((Number) row.get("module_id")).longValue()));
        view.setSkillPointCode((String) row.get("skill_point_code"));
        view.setName((String) row.get("name"));
        view.setAbilityGoal((String) row.get("ability_goal"));
        view.setTagIds(tagIds == null ? new ArrayList<String>() : tagIds);
        Object isNew = row.get("is_new");
        view.setIsNew(isNew instanceof Boolean
                ? ((Boolean) isNew).booleanValue()
                : isNew != null && ((Number) isNew).intValue() == 1);
        view.setVersion(knowledgePointVersion(row));
        view.setCreatedAt(formatTime(row.get("created_at")));
        view.setUpdatedAt(formatTime(row.get("updated_at")));
        return view;
    }

    /** 技能知识点版本令牌（自裁）：行内容指纹，ENTITY-22 无 version 列且不改表结构。 */
    private static String knowledgePointVersion(Map<String, Object> row) {
        return VersionFingerprint.of(
                String.valueOf(row.get("module_id")),
                String.valueOf(row.get("skill_point_code")),
                String.valueOf(row.get("name")),
                String.valueOf(row.get("ability_goal")),
                String.valueOf(row.get("is_new")),
                formatTime(row.get("updated_at")));
    }

    private static String formatTime(Object value) {
        return value instanceof LocalDateTime ? DATE_TIME.format((LocalDateTime) value) : null;
    }

    private static String join(List<String> values) {
        StringBuilder joined = new StringBuilder();
        for (String value : values) {
            if (joined.length() > 0) {
                joined.append("、");
            }
            joined.append(value);
        }
        return joined.toString();
    }
}
