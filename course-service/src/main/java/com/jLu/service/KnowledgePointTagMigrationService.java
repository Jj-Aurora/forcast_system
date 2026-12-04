package com.jLu.service;

// Implements: [AC-46][INV-18] tasks.md T128 — plan.md#2.7 标签合并：课程关联迁移为本地事务，
// 接口按 mergeId 幂等（重复提交不产生二次副作用，返回同结构步骤结果）；失败显式抛出可重试（INV-18）。
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeStepResult;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.KnowledgePointTagRelMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/** 知识点标签关联迁移服务（标签合并课程步骤，plan.md#3.4 内部 API）。 */
@Service
public class KnowledgePointTagMigrationService {

    private final KnowledgePointTagRelMapper knowledgePointTagRelMapper;

    public KnowledgePointTagMigrationService(KnowledgePointTagRelMapper knowledgePointTagRelMapper) {
        this.knowledgePointTagRelMapper = knowledgePointTagRelMapper;
    }

    /**
     * 幂等迁移：把源标签的课程关联迁至保留标签（目标已存在不重复插入，源关联删除）。
     * migratedCount=本次迁出的源标签课程关联行数（重复提交为 0）。
     */
    @Transactional(rollbackFor = Exception.class)
    public TagMergeStepResult migrate(String mergeId, TagMergeRequest request) {
        // 404：mergeId 缺失或格式非法（mergeId 归数据服务所有，课程侧只校验可用性，自裁口径）
        if (mergeId == null || mergeId.trim().isEmpty()) {
            throw new ResourceNotFoundException("mergeId 缺失或格式非法：" + mergeId);
        }
        // 400：合并单标签参数非法
        if (request == null || request.getSourceTagIds() == null || request.getSourceTagIds().isEmpty()) {
            throw new IllegalArgumentException("sourceTagIds 不能为空（plan.md#3.4 内部 API）");
        }
        Long targetTagId = parseTagId(request.getTargetTagId(), "targetTagId");
        List<Long> sourceTagIds = new ArrayList<Long>();
        for (String sourceTagId : request.getSourceTagIds()) {
            sourceTagIds.add(parseTagId(sourceTagId, "sourceTagIds"));
        }
        // 409：源标签包含目标标签（合并冲突）
        if (sourceTagIds.contains(targetTagId)) {
            throw new StateConflictException("源标签包含目标标签，合并冲突：" + targetTagId);
        }
        long migratedCount = 0;
        for (Long sourceTagId : sourceTagIds) {
            // 先按源关联补落目标关联（以源关联为输入），再删源关联；同一本地事务内原子迁移（plan.md#2.7）
            knowledgePointTagRelMapper.insertTargetTagRelsIfAbsent(sourceTagId, targetTagId);
            migratedCount += knowledgePointTagRelMapper.deleteTagRelsByTagId(sourceTagId);
        }
        TagMergeStepResult result = new TagMergeStepResult();
        result.setMergeId(mergeId);
        result.setMigratedCount(migratedCount);
        return result;
    }

    private static Long parseTagId(String raw, String field) {
        if (raw == null) {
            throw new IllegalArgumentException(field + " 不能为空（plan.md#3.4 内部 API）");
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(field + " 必须为数字 ID：" + raw, e);
        }
    }
}
