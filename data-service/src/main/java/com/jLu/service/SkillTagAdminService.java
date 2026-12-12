package com.jLu.service;

// Implements: [REQ-19][AC-25][AC-46][AC-03][INV-18] tasks.md T120 — 标准技能标签维护服务
// spec.md#REQ-19（数据分析员可新增或合并标准技能标签；标签分类为 AI 工程、软件研发、基础架构与云服务、
//   数据工程、测试与质量、安全合规与其他——2026-12-11 用户裁决增设「软件研发」）；
// spec.md#AC-25（标准标签为具体技能标签并归入六类已定义标签分类——分类限六类，出界显式拒绝）；
// spec.md#INV-18/AC-46（标签维护与合并写本地审计；合并最终提交：岗位映射归并保留标签、
//   源标签停用，原始技能标签文本不动）；
// plan.md#3.3（新增/修改；版本不匹配 → 409 防覆盖；重名 409）。
// 事务边界：新增/修改/合并最终提交各自为本地事务，审计与业务成果同提交（service/support/AuditRecorder）。
// 乐观版本（自裁，db-design.md#ENTITY-14 无 version 列且不改表结构）：版本令牌=行内容指纹
//   （tag_name|category_name|status|updated_at 的 SHA-256 摘要）；他人修改后令牌失配 → 409 防覆盖。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.SkillTagSaveRequest;
import com.jLu.dto.SkillTagView;
import com.jLu.dto.TagAuditTraceView;
import com.jLu.dto.TagMappingTraceView;
import com.jLu.entity.SkillTagCategory;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.DataAuditRecordMapper;
import com.jLu.mapper.SkillTagAdminMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.QueryResultCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class SkillTagAdminService {

    /** 时间戳序列化（contracts 口径：ISO 8601，yyyy-MM-dd'T'HH:mm:ss）。 */
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /** 审计动作词表（data_audit_record.action，与 InternalAuditControllerTest 既有词表同口径）。 */
    static final String AUDIT_CREATE = "标准标签新增";
    static final String AUDIT_UPDATE = "标准标签修改";
    static final String AUDIT_MERGE = "标签合并";

    /** 审计对象类型（ENTITY-18 既有词表：SKILL_TAG）。 */
    static final String TARGET_TYPE_SKILL_TAG = "SKILL_TAG";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(SkillTagAdminService.class);

    private final SkillTagAdminMapper skillTagAdminMapper;
    private final DataAuditRecordMapper dataAuditRecordMapper;
    private final AuditRecorder auditRecorder;
    private final Clock clock;
    private final QueryResultCache queryResultCache;

    public SkillTagAdminService(SkillTagAdminMapper skillTagAdminMapper,
                                DataAuditRecordMapper dataAuditRecordMapper,
                                Clock clock,
                                QueryResultCache queryResultCache) {
        this.skillTagAdminMapper = skillTagAdminMapper;
        this.dataAuditRecordMapper = dataAuditRecordMapper;
        this.auditRecorder = new AuditRecorder(dataAuditRecordMapper);
        this.clock = clock;
        this.queryResultCache = queryResultCache;
    }

    /** 标准技能标签列表/查询（keyword=标签名模糊、categoryName=分类精确，均可空）。 */
    public List<SkillTagView> listTags(String keyword, String categoryName) {
        if (categoryName != null && !categoryName.trim().isEmpty()) {
            requireFixedCategory(categoryName.trim());
        }
        List<SkillTagView> views = new ArrayList<SkillTagView>();
        for (Map<String, Object> row : skillTagAdminMapper.findTags(trimOrNull(keyword), trimOrNull(categoryName))) {
            views.add(viewOf(row));
        }
        return views;
    }

    /**
     * 新增标准技能标签（plan.md#3.3 POST /skills/tags）。
     *
     * @throws IllegalArgumentException     分类出界（400）
     * @throws BusinessValidationException  标签名为空（422）
     * @throws StateConflictException       标签名冲突（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public SkillTagView createTag(SkillTagSaveRequest request, Long userId) {
        if (request == null) {
            throw new IllegalArgumentException("标签资料不可为 null");
        }
        String tagName = request.getTagName() == null ? "" : request.getTagName().trim();
        if (tagName.isEmpty()) {
            throw new BusinessValidationException("标签名必填").addDetail("tagName", "标签名不可为空");
        }
        String categoryName = requireFixedCategory(
                request.getCategoryName() == null ? "" : request.getCategoryName().trim());
        if (skillTagAdminMapper.findIdByName(tagName) != null) {
            throw new StateConflictException("标准技能标签已存在：" + tagName);
        }
        Long categoryId = requireCategoryId(categoryName);
        skillTagAdminMapper.insertTag(tagName, categoryId, userId);
        Long tagId = skillTagAdminMapper.findIdByName(tagName);
        // REQ-19「由数据分析员新增后再映射」（2026-12-08 裁决）：说法一致（忽略大小写与首尾空格）
        // 的待映射原始标签自动建立 MANUAL 映射（AI 无法判定的「语义相同」仍留待映射，不编造关联）；
        // 已映射行不改写（uk_tag_mapping_raw 多对一裁决），原始标签原文保留（INV-03）
        for (Long rawTagId : skillTagAdminMapper.findPendingRawTagIdsByName(tagName)) {
            skillTagAdminMapper.insertTagMapping(rawTagId, tagId);
        }
        auditRecorder.record(userId, null, AUDIT_CREATE, TARGET_TYPE_SKILL_TAG, null,
                auditDetail(tagName, categoryName), LocalDateTime.now(clock));
        // 失效时机②（spec.md#术语表-查询结果缓存）：标准技能标签新增 → 立即失效看板/查询结果缓存
        invalidateQueryResultCache("标准技能标签新增（tagName=" + tagName + "）");
        return viewOf(requireRow(tagId));
    }

    /** 映射追溯（plan.md#3.3 GET /skills/tags/mappings）：原始标签→标准标签映射行，含待映射（AC-25 显式，不以默认标签掩盖）。 */
    public List<TagMappingTraceView> listTagMappings() {
        List<TagMappingTraceView> views = new ArrayList<TagMappingTraceView>();
        for (Map<String, Object> row : skillTagAdminMapper.findTagMappingTrace()) {
            TagMappingTraceView view = new TagMappingTraceView();
            view.setRawTagId(String.valueOf(((Number) row.get("raw_tag_id")).longValue()));
            view.setRawTagText((String) row.get("raw_tag_text"));
            String standardTagName = (String) row.get("standard_tag_name");
            if (standardTagName == null) {
                view.setStatus(SkillTagResultService.STATUS_UNMAPPED);
            } else {
                view.setStatus(SkillTagResultService.STATUS_MAPPED);
                view.setStandardTagName(standardTagName);
                view.setMappedBy((String) row.get("mapped_by"));
            }
            views.add(view);
        }
        return views;
    }

    /** 审计留痕（plan.md#3.3 GET /skills/tags/audit）：标签治理操作审计行（target_type=SKILL_TAG，INV-18）。 */
    public List<TagAuditTraceView> listTagAuditRecords() {
        Map<Long, String> tagNames = new LinkedHashMap<Long, String>();
        for (Map<String, Object> row : skillTagAdminMapper.findTags(null, null)) {
            tagNames.put(((Number) row.get("id")).longValue(), (String) row.get("tag_name"));
        }
        List<TagAuditTraceView> views = new ArrayList<TagAuditTraceView>();
        for (Map<String, Object> row : dataAuditRecordMapper.selectFiltered(
                null, null, TARGET_TYPE_SKILL_TAG, null, null)) {
            views.add(auditViewOf(row, tagNames));
        }
        return views;
    }

    private static TagAuditTraceView auditViewOf(Map<String, Object> row, Map<Long, String> tagNames) {
        String detail = (String) row.get("detail");
        TagAuditTraceView view = new TagAuditTraceView();
        view.setAuditId(String.valueOf(((Number) row.get("id")).longValue()));
        view.setCreatedAt(formatTime(row.get("created_at")));
        // operator：用户名快照缺失时回退用户 ID（不静默置空）；标签治理写入恒有操作用户（角色门保证）
        Object username = row.get("username");
        view.setOperator(username != null ? String.valueOf(username) : String.valueOf(row.get("user_id")));
        view.setAction((String) row.get("action"));
        view.setDetail(detail);
        JsonNode detailJson = parseDetail(detail);
        if (detailJson.has("mergeId")) {
            view.setMergeId(detailJson.path("mergeId").asText());
            view.setTarget(mergeTargetOf(detailJson, tagNames));
        } else {
            view.setTarget(detailJson.path("tagName").asText()
                    + "（" + detailJson.path("categoryName").asText() + "）");
        }
        return view;
    }

    /** 合并审计对象展示：「源标签 → 保留标签」（名称按当前标签行解析；合并仅停用不删行，INV-18）。 */
    private static String mergeTargetOf(JsonNode detail, Map<Long, String> tagNames) {
        StringBuilder target = new StringBuilder();
        for (JsonNode sourceId : detail.path("sourceTagIds")) {
            if (target.length() > 0) {
                target.append("、");
            }
            target.append(tagNameOf(tagNames, sourceId));
        }
        return target.append(" → ").append(tagNameOf(tagNames, detail.path("targetTagId"))).toString();
    }

    private static String tagNameOf(Map<Long, String> tagNames, JsonNode idNode) {
        String tagName = tagNames.get(idNode.asLong());
        // 名称缺失显式回退标签 ID，不静默置空
        return tagName != null ? tagName : "#" + idNode.asText();
    }

    private static JsonNode parseDetail(String detail) {
        try {
            return OBJECT_MAPPER.readTree(detail);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("审计明细 JSON 不可解析：" + detail, e);
        }
    }

    /** 失效看板/查询结果缓存（键前缀 dash:）；失败显式记录，不放大为业务故障（plan.md#1.5）。 */
    private void invalidateQueryResultCache(String reason) {
        try {
            queryResultCache.invalidateAll();
        } catch (RuntimeException e) {
            log.error("看板/查询结果缓存失效失败（{}），下次查询回源：原因：{}", reason, e.getMessage(), e);
        }
    }

    /**
     * 修改可用（ACTIVE）标准技能标签基础信息（plan.md#3.3 PUT /skills/tags/{id}，标签资料、版本）。
     *
     * @throws IllegalArgumentException    参数缺失/分类出界（400）
     * @throws ResourceNotFoundException   标签不存在（404）
     * @throws StateConflictException      已停用、版本不匹配（防覆盖）或重名（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public SkillTagView updateTag(Long id, SkillTagSaveRequest request, Long userId) {
        if (id == null || request == null) {
            throw new IllegalArgumentException("id 与标签资料不可为 null");
        }
        String tagName = request.getTagName() == null ? "" : request.getTagName().trim();
        if (tagName.isEmpty()) {
            throw new IllegalArgumentException("标签名必填");
        }
        String categoryName = requireFixedCategory(
                request.getCategoryName() == null ? "" : request.getCategoryName().trim());
        if (request.getVersion() == null || request.getVersion().trim().isEmpty()) {
            throw new IllegalArgumentException("版本必填（plan.md#3.3 标签资料、版本）");
        }
        Map<String, Object> row = skillTagAdminMapper.findById(id);
        if (row == null) {
            throw new ResourceNotFoundException("标准技能标签不存在：" + id);
        }
        if (!"ACTIVE".equals(row.get("status"))) {
            throw new StateConflictException("仅启用中的标准技能标签可修改（当前状态：" + row.get("status") + "）");
        }
        if (!versionToken(row).equals(request.getVersion())) {
            throw new StateConflictException("版本不匹配，禁止覆盖他人修改：" + id);
        }
        Long existing = skillTagAdminMapper.findIdByName(tagName);
        if (existing != null && existing.longValue() != id.longValue()) {
            throw new StateConflictException("标准技能标签已存在：" + tagName);
        }
        Long categoryId = requireCategoryId(categoryName);
        LocalDateTime expectedUpdatedAt = (LocalDateTime) row.get("updated_at");
        if (skillTagAdminMapper.updateTag(id, tagName, categoryId, expectedUpdatedAt) == 0) {
            throw new StateConflictException("并发修改冲突，请重新加载后重试：" + id);
        }
        auditRecorder.record(userId, null, AUDIT_UPDATE, TARGET_TYPE_SKILL_TAG, id,
                auditDetail(tagName, categoryName), LocalDateTime.now(clock));
        return viewOf(skillTagAdminMapper.findById(id));
    }

    /**
     * 标签合并最终提交（plan.md#2.7 数据服务最终提交，本地事务，INV-18）：
     * 岗位映射归并到保留标签 → 源标签停用 → 合并审计与业务成果同提交。
     * 由 TagMergeService 编排调用（跨 Bean，事务代理生效）；全部步骤成功后合并单才报告完成。
     */
    @Transactional(rollbackFor = Exception.class)
    public void applyMergeFinalCommit(List<Long> sourceTagIds, Long targetTagId, String mergeId, Long userId) {
        if (sourceTagIds == null || sourceTagIds.isEmpty() || targetTagId == null || mergeId == null) {
            throw new IllegalArgumentException("合并最终提交参数不可为空");
        }
        skillTagAdminMapper.migrateMappings(sourceTagIds, targetTagId);
        skillTagAdminMapper.disableTags(sourceTagIds);
        Map<String, Object> detail = new LinkedHashMap<String, Object>();
        detail.put("mergeId", mergeId);
        List<String> sourceIds = new ArrayList<String>();
        for (Long sourceTagId : sourceTagIds) {
            sourceIds.add(String.valueOf(sourceTagId));
        }
        detail.put("sourceTagIds", sourceIds);
        detail.put("targetTagId", String.valueOf(targetTagId));
        auditRecorder.record(userId, null, AUDIT_MERGE, TARGET_TYPE_SKILL_TAG, targetTagId,
                toJson(detail), LocalDateTime.now(clock));
    }

    // ---------- 校验与派生 ----------

    /** 六类固定分类限界（AC-25，2026-12-11 用户裁决增设「软件研发」）：出界显式拒绝。 */
    private static String requireFixedCategory(String categoryName) {
        if (categoryName == null || categoryName.isEmpty()) {
            throw new IllegalArgumentException("标签分类必填（六类：AI 工程、软件研发、基础架构与云服务、数据工程、测试与质量、安全合规与其他）");
        }
        for (SkillTagCategory category : SkillTagCategory.values()) {
            if (category.getDisplayName().equals(categoryName)) {
                return categoryName;
            }
        }
        throw new IllegalArgumentException("标签分类必须为六类之一：" + categoryName);
    }

    /** 六类固定分类字典（db-design.md#ENTITY-15 uk_category_name）：缺失即初始化，不静默失败。 */
    private Long requireCategoryId(String categoryName) {
        Long categoryId = skillTagAdminMapper.findCategoryId(categoryName);
        if (categoryId == null) {
            int sortNo = 0;
            for (SkillTagCategory category : SkillTagCategory.values()) {
                if (category.getDisplayName().equals(categoryName)) {
                    sortNo = category.getSortNo();
                }
            }
            skillTagAdminMapper.insertCategory(categoryName, sortNo);
            categoryId = skillTagAdminMapper.findCategoryId(categoryName);
        }
        if (categoryId == null) {
            throw new IllegalStateException("标签分类初始化失败：" + categoryName);
        }
        return categoryId;
    }

    private Map<String, Object> requireRow(Long id) {
        Map<String, Object> row = id == null ? null : skillTagAdminMapper.findById(id);
        if (row == null) {
            throw new IllegalStateException("标准技能标签写入后不可读，数据一致性风险：" + id);
        }
        return row;
    }

    /**
     * 乐观版本令牌（自裁）：行内容指纹。standard_skill_tag 无 version 列且不改表结构，
     * 以 tag_name|category_name|status|updated_at 的 SHA-256 摘要作为版本令牌——
     * 他人修改后内容指纹失配 → 409 防覆盖（plan.md#3.3）。
     */
    private static String versionToken(Map<String, Object> row) {
        String material = row.get("tag_name") + "|" + row.get("category_name") + "|"
                + row.get("status") + "|" + formatTime(row.get("updated_at"));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            StringBuilder token = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                token.append(String.format("%02x", hash[i]));
            }
            return token.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static SkillTagView viewOf(Map<String, Object> row) {
        SkillTagView view = new SkillTagView();
        view.setId(String.valueOf(((Number) row.get("id")).longValue()));
        view.setTagName((String) row.get("tag_name"));
        view.setCategoryName((String) row.get("category_name"));
        view.setStatus((String) row.get("status"));
        view.setVersion(versionToken(row));
        view.setCreatedAt(formatTime(row.get("created_at")));
        view.setUpdatedAt(formatTime(row.get("updated_at")));
        return view;
    }

    private static String formatTime(Object value) {
        return value instanceof LocalDateTime ? DATE_TIME.format((LocalDateTime) value) : null;
    }

    private static String trimOrNull(String value) {
        return value == null ? null : value.trim();
    }

    private static String auditDetail(String tagName, String categoryName) {
        Map<String, Object> detail = new LinkedHashMap<String, Object>();
        detail.put("tagName", tagName);
        detail.put("categoryName", categoryName);
        return toJson(detail);
    }

    private static String toJson(Map<String, Object> detail) {
        try {
            return OBJECT_MAPPER.writeValueAsString(detail);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("审计明细序列化失败", e);
        }
    }
}