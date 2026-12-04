package com.jLu.service;

// Implements: [REQ-19][AC-46][INV-18] tasks.md T122 — 标签合并编排服务
// plan.md#2.6 标签合并调用链：数据服务创建合并单 → 课程服务幂等迁移课程关联
//   → 数据服务本地迁移岗位映射并停用源标签；最终步骤成功才报告完成；
//   失败可重试，源标签最终提交前保持启用（INV-18/AC-46）。
// plan.md#2.7：课程关联迁移和数据服务最终提交分别为本地事务；合并单持久化进度，接口按 mergeId 幂等
//   （uk_tag_merge_code）；retry 乐观锁版本不匹配 → 409。
// plan.md#5.3 发布表"合并失败/重试"两行：
//   ① 课程关联迁移失败 → 合并可重试失败、源标签不停用；
//   ② 数据服务最终提交失败 → 重试同一 mergeId，课程步骤不重复，最终只提交一次。
// 失败显式（plan.md#1.5/INV-07）：课程服务调用失败复用 exception 包 DownstreamServiceException/
//   RemoteServiceUnavailableException 语义，显式写入合并单诊断，不吞错、不伪报成功。
import com.jLu.client.CourseTagMergeClient;
import com.jLu.dto.TagMergeOrderView;
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeStepResult;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.SkillTagAdminMapper;
import com.jLu.mapper.TagMergeOrderMapper;
import com.jLu.service.support.QueryResultCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class TagMergeService {

    /** 时间戳序列化（contracts 口径：ISO 8601，yyyy-MM-dd'T'HH:mm:ss）。 */
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private static final Logger log = LoggerFactory.getLogger(TagMergeService.class);

    /** 合并单状态词表（db-design.md#ENTITY-31：FAILED 可重试）。 */
    static final String STATUS_PENDING = "PENDING";
    static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    static final String STATUS_SUCCEEDED = "SUCCEEDED";
    static final String STATUS_FAILED = "FAILED";

    /** 步骤词表（ENTITY-31 course_step/local_step）。 */
    static final String STEP_PENDING = "PENDING";
    static final String STEP_SUCCEEDED = "SUCCEEDED";

    private final TagMergeOrderMapper tagMergeOrderMapper;
    private final SkillTagAdminMapper skillTagAdminMapper;
    private final SkillTagAdminService skillTagAdminService;
    private final CourseTagMergeClient courseTagMergeClient;
    private final QueryResultCache queryResultCache;

    public TagMergeService(TagMergeOrderMapper tagMergeOrderMapper,
                           SkillTagAdminMapper skillTagAdminMapper,
                           SkillTagAdminService skillTagAdminService,
                           CourseTagMergeClient courseTagMergeClient,
                           QueryResultCache queryResultCache) {
        this.tagMergeOrderMapper = tagMergeOrderMapper;
        this.skillTagAdminMapper = skillTagAdminMapper;
        this.skillTagAdminService = skillTagAdminService;
        this.courseTagMergeClient = courseTagMergeClient;
        this.queryResultCache = queryResultCache;
    }

    /**
     * 创建跨服务标签合并单并执行编排（plan.md#3.3 POST /skills/tags/merges：sourceIds、targetId）。
     * 接口按 mergeId 幂等：merge_code 由合并内容确定性派生（uk_tag_merge_code），
     * 重复创建返回同一合并单结果（plan.md#2.7）。
     *
     * @throws IllegalArgumentException   ID 非数字（400）
     * @throws BusinessValidationException 业务字段校验失败（422）
     * @throws StateConflictException     源标签包含目标标签（409）
     * @throws ResourceNotFoundException  标签不存在（404）
     */
    public TagMergeOrderView createMerge(TagMergeRequest request, Long userId) {
        if (request == null) {
            throw new IllegalArgumentException("合并请求不可为 null");
        }
        if (request.getSourceTagIds() == null || request.getSourceTagIds().isEmpty()) {
            throw new BusinessValidationException("sourceTagIds 必填")
                    .addDetail("sourceTagIds", "源标签清单不可为空");
        }
        if (request.getTargetTagId() == null || request.getTargetTagId().trim().isEmpty()) {
            throw new BusinessValidationException("targetTagId 必填")
                    .addDetail("targetTagId", "保留标签 ID 不可为空");
        }
        List<Long> sourceTagIds = parseIds(request.getSourceTagIds());
        Long targetTagId = parseId(request.getTargetTagId());
        if (sourceTagIds.contains(targetTagId)) {
            throw new StateConflictException("源标签包含目标标签：合并冲突");
        }
        requireTagExists(targetTagId);
        for (Long sourceTagId : sourceTagIds) {
            requireTagExists(sourceTagId);
        }
        String mergeCode = mergeCodeOf(sourceTagIds, targetTagId);
        Map<String, Object> existing = tagMergeOrderMapper.findByMergeCode(mergeCode);
        if (existing != null) {
            return viewOf(existing);
        }
        tagMergeOrderMapper.insert(mergeCode, joinIds(sourceTagIds), targetTagId, userId);
        orchestrate(mergeCode, sourceTagIds, targetTagId, userId);
        return viewOf(tagMergeOrderMapper.findByMergeCode(mergeCode));
    }

    /** 合并进度/失败原因查询（plan.md#3.3 GET /skills/tags/merges/{mergeId}）。 */
    public TagMergeOrderView getMerge(String mergeId) {
        return viewOf(requireOrder(mergeId));
    }

    /**
     * 幂等重试未完成合并步骤（plan.md#3.3 POST /skills/tags/merges/{mergeId}/retry，版本）。
     * 已成功合并单重试直接返回结果不重跑；未完成步骤按进度续跑（课程步骤不重复，最终只提交一次）。
     *
     * @throws IllegalArgumentException 参数缺失（400）
     * @throws ResourceNotFoundException 合并单不存在（404）
     * @throws StateConflictException    版本不匹配（409）
     */
    public TagMergeOrderView retryMerge(String mergeId, Integer version, Long userId) {
        if (mergeId == null || mergeId.trim().isEmpty()) {
            throw new IllegalArgumentException("mergeId 必填");
        }
        if (version == null) {
            throw new IllegalArgumentException("版本必填（plan.md#3.3 retry 请求：版本）");
        }
        Map<String, Object> order = requireOrder(mergeId);
        if (STATUS_SUCCEEDED.equals(order.get("status"))) {
            return viewOf(order);
        }
        if (tagMergeOrderMapper.claimForRetry(mergeId, version.intValue()) == 0) {
            throw new StateConflictException("合并单版本不匹配或状态已变化：" + mergeId);
        }
        orchestrate(mergeId, parseIds(splitIds((String) order.get("source_tag_ids"))),
                ((Number) order.get("target_tag_id")).longValue(), userId);
        return viewOf(tagMergeOrderMapper.findByMergeCode(mergeId));
    }

    // ---------- 编排（plan.md#2.6 标签合并） ----------

    /**
     * 合并编排：课程服务幂等迁移课程关联（步骤①）→ 数据服务最终提交（步骤②，本地事务）。
     * 任一步失败 → 合并单 FAILED 可重试、诊断显式、源标签保持启用（INV-18）。
     */
    private void orchestrate(String mergeCode, List<Long> sourceTagIds, Long targetTagId, Long userId) {
        Map<String, Object> order = tagMergeOrderMapper.findByMergeCode(mergeCode);
        if (STATUS_SUCCEEDED.equals(order.get("status"))) {
            return;
        }
        if (STATUS_PENDING.equals(order.get("status"))) {
            tagMergeOrderMapper.markInProgress(mergeCode);
        }
        // 步骤①：课程服务按 mergeId 幂等迁移课程关联（HTTP 调用在本地事务外）
        if (!STEP_SUCCEEDED.equals(order.get("course_step"))) {
            try {
                TagMergeRequest request = new TagMergeRequest();
                List<String> ids = new ArrayList<String>();
                for (Long sourceTagId : sourceTagIds) {
                    ids.add(String.valueOf(sourceTagId));
                }
                request.setSourceTagIds(ids);
                request.setTargetTagId(String.valueOf(targetTagId));
                TagMergeStepResult step = courseTagMergeClient.migrateTagRelations(mergeCode, request);
                if (step == null || !mergeCode.equals(step.getMergeId())) {
                    throw new IllegalStateException("课程服务返回非法步骤结果（mergeId 不匹配）");
                }
                tagMergeOrderMapper.markCourseStepSucceeded(mergeCode);
            } catch (RuntimeException e) {
                // 失败显式：合并单转可重试失败并保留诊断，源标签保持启用（plan.md#5.3 第①行）
                tagMergeOrderMapper.markFailed(mergeCode,
                        "课程关联迁移失败（course-service）：" + e.getMessage());
                return;
            }
        }
        // 步骤②：数据服务最终提交（本地事务：迁移岗位映射 + 停用源标签 + 合并审计，INV-18）
        try {
            skillTagAdminService.applyMergeFinalCommit(sourceTagIds, targetTagId, mergeCode, userId);
            tagMergeOrderMapper.markSucceeded(mergeCode);
            // 失效时机②（spec.md#术语表-查询结果缓存）：标签合并最终提交 → 立即失效看板/查询结果缓存
            invalidateQueryResultCache("标准技能标签合并最终提交（mergeCode=" + mergeCode + "）");
        } catch (RuntimeException e) {
            // plan.md#5.3 第②行：最终提交失败 → 合并单可重试，重试时课程步骤不重复
            tagMergeOrderMapper.markFailed(mergeCode, "数据服务最终提交失败：" + e.getMessage());
        }
    }

    /** 失效看板/查询结果缓存（键前缀 dash:）；失败显式记录，不放大为合并故障（plan.md#1.5）。 */
    private void invalidateQueryResultCache(String reason) {
        try {
            queryResultCache.invalidateAll();
        } catch (RuntimeException e) {
            log.error("看板/查询结果缓存失效失败（{}），下次查询回源：原因：{}", reason, e.getMessage(), e);
        }
    }

    // ---------- 校验与派生 ----------

    private void requireTagExists(Long tagId) {
        if (skillTagAdminMapper.findById(tagId) == null) {
            throw new ResourceNotFoundException("标准技能标签不存在：" + tagId);
        }
    }

    private Map<String, Object> requireOrder(String mergeId) {
        if (mergeId == null || mergeId.trim().isEmpty()) {
            throw new IllegalArgumentException("mergeId 必填");
        }
        Map<String, Object> order = tagMergeOrderMapper.findByMergeCode(mergeId.trim());
        if (order == null) {
            throw new ResourceNotFoundException("合并单不存在：" + mergeId);
        }
        return order;
    }

    private static Long parseId(String raw) {
        try {
            return Long.valueOf(raw.trim());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("标签 ID 必须为数字：" + raw);
        }
    }

    private static List<Long> parseIds(List<String> rawIds) {
        Set<Long> ids = new LinkedHashSet<Long>();
        for (String raw : rawIds) {
            ids.add(parseId(raw));
        }
        return new ArrayList<Long>(ids);
    }

    private static List<String> splitIds(String csv) {
        List<String> raw = new ArrayList<String>();
        Collections.addAll(raw, csv.split(","));
        return raw;
    }

    private static String joinIds(List<Long> ids) {
        StringBuilder csv = new StringBuilder();
        for (Long id : ids) {
            if (csv.length() > 0) {
                csv.append(',');
            }
            csv.append(id);
        }
        return csv.toString();
    }

    /**
     * 合并单编码（幂等键，uk_tag_merge_code）：由合并内容确定性派生——
     * 相同（源标签集合、目标标签）重复创建命中同一合并单（plan.md#2.7 接口按 mergeId 幂等）。
     */
    private static String mergeCodeOf(List<Long> sourceTagIds, Long targetTagId) {
        List<Long> sorted = new ArrayList<Long>(sourceTagIds);
        Collections.sort(sorted);
        String material = "tag-merge:" + joinIds(sorted) + ">" + targetTagId;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            StringBuilder code = new StringBuilder("M");
            for (int i = 0; i < 19; i++) {
                code.append(String.format("%02x", hash[i]));
            }
            return code.substring(0, 20);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static TagMergeOrderView viewOf(Map<String, Object> row) {
        TagMergeOrderView view = new TagMergeOrderView();
        view.setMergeId((String) row.get("merge_code"));
        view.setSourceTagIds(splitIds((String) row.get("source_tag_ids")));
        view.setTargetTagId(String.valueOf(((Number) row.get("target_tag_id")).longValue()));
        view.setStatus((String) row.get("status"));
        view.setCourseStep((String) row.get("course_step"));
        view.setLocalStep((String) row.get("local_step"));
        view.setDiagnostic((String) row.get("diagnostic"));
        view.setVersion(((Number) row.get("version")).intValue());
        view.setCreatedAt(formatTime(row.get("created_at")));
        view.setUpdatedAt(formatTime(row.get("updated_at")));
        return view;
    }

    private static String formatTime(Object value) {
        return value instanceof LocalDateTime ? DATE_TIME.format((LocalDateTime) value) : null;
    }
}
