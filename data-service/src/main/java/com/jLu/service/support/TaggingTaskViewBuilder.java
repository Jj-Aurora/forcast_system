package com.jLu.service.support;

// Implements: [REQ-07][REQ-08][AC-42][AC-50] tasks.md T093/T094 — TaggingTaskView 查询构建（T098 复用）
// plan.md#3.5 TaggingTaskView 契约。视图口径（2026-12-03 裁决）：
//   5 行视图 ← 4 存储子任务：SKILL_EXTRACT_MAP 拆 SKILL_EXTRACTION/TAG_MAPPING 两相位行（同 id/状态/诊断），
//   JOB_FAMILY→JOB_CLASSIFICATION、AI_COLLABORATIVE→AI_COLLABORATION、ENTERPRISE_TRACK→ENTERPRISE_MARKING；
//   status SUCCESS→SUCCEEDED（两套词表不得混用）；
//   counts 派生（无计数列）：total=条目数（技能抽取/岗位分类/AI 协同=有效记录数；标签映射=原始标签行数；
//   企业标记=有效记录企业去重数）；succeeded=已持久化成果数（子任务 SUCCESS 时补全为 total）；
//   failed=FAILED 时 total−succeeded 否则 0。
// 零标签/待映射在非终态呈保守下界（成果陆续落库，非失败）；标签生效与本轮发布状态正交（INV-03）。
// plan.md#3.3 GET /imports/{id}/tagging-tasks：404=任务不存在（不返回空数组冒充无子任务）。
import com.jLu.dto.TaggingTaskView;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.RawSkillTagMapper;
import com.jLu.mapper.SkillTagMappingMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class TaggingTaskViewBuilder {

    /** 打标子任务四类（db-design.md#ENTITY-12 tag_type 词表，统一语言）。 */
    static final String TAG_SKILL_EXTRACT_MAP = "SKILL_EXTRACT_MAP";
    static final String TAG_AI_COLLABORATIVE = "AI_COLLABORATIVE";
    static final String TAG_ENTERPRISE_TRACK = "ENTERPRISE_TRACK";
    static final String TAG_JOB_FAMILY = "JOB_FAMILY";

    private final ImportTaskMapper importTaskMapper;
    private final AiTaggingTaskMapper taggingTaskMapper;
    private final RawRecruitmentRecordMapper recordMapper;
    private final RawSkillTagMapper rawSkillTagMapper;
    private final SkillTagMappingMapper skillTagMappingMapper;

    public TaggingTaskViewBuilder(ImportTaskMapper importTaskMapper,
                                  AiTaggingTaskMapper taggingTaskMapper,
                                  RawRecruitmentRecordMapper recordMapper,
                                  RawSkillTagMapper rawSkillTagMapper,
                                  SkillTagMappingMapper skillTagMappingMapper) {
        this.importTaskMapper = importTaskMapper;
        this.taggingTaskMapper = taggingTaskMapper;
        this.recordMapper = recordMapper;
        this.rawSkillTagMapper = rawSkillTagMapper;
        this.skillTagMappingMapper = skillTagMappingMapper;
    }

    /**
     * 打标任务视图（GET /imports/{id}/tagging-tasks 裸数组，plan.md#3.3；T098 202 响应复用）。
     * 任务不存在显式 404；尚未启动分析返回空数组（不虚构 PENDING 行）。
     */
    public List<TaggingTaskView> listByTask(Long taskId) {
        if (taskId == null) {
            throw new IllegalArgumentException("taskId 不可为 null");
        }
        if (importTaskMapper.findTaskRowById(taskId) == null) {
            throw new ResourceNotFoundException("导入任务不存在：" + taskId);
        }
        List<Map<String, Object>> subTasks = taggingTaskMapper.findByTaskId(taskId);
        if (subTasks.isEmpty()) {
            return Collections.emptyList();
        }
        Map<String, Map<String, Object>> byType = new HashMap<String, Map<String, Object>>();
        for (Map<String, Object> row : subTasks) {
            byType.put((String) row.get("tag_type"), row);
        }
        Map<String, Object> skillExtractMap = requireSubTask(byType, TAG_SKILL_EXTRACT_MAP);
        Map<String, Object> jobFamily = requireSubTask(byType, TAG_JOB_FAMILY);
        Map<String, Object> aiCollaborative = requireSubTask(byType, TAG_AI_COLLABORATIVE);
        Map<String, Object> enterpriseTrack = requireSubTask(byType, TAG_ENTERPRISE_TRACK);

        long valid = recordMapper.countValidByTask(taskId);
        long rawTagRows = rawSkillTagMapper.countByTask(taskId);
        long recordsWithRawTags = rawSkillTagMapper.countRecordsWithRawTags(taskId);
        long mappedRawTags = skillTagMappingMapper.countByTask(taskId);
        long withSoftwareCategory = recordMapper.countValidWithSoftwareCategory(taskId);
        long withAiCollaborative = recordMapper.countValidWithAiCollaborative(taskId);
        long companies = recordMapper.countDistinctValidCompanies(taskId);
        long companiesMarked = recordMapper.countDistinctCompaniesWithEnterpriseTrack(taskId);

        List<TaggingTaskView> views = new ArrayList<TaggingTaskView>();
        views.add(view(skillExtractMap, "SKILL_EXTRACTION", valid, recordsWithRawTags));
        views.add(view(skillExtractMap, "TAG_MAPPING", rawTagRows, mappedRawTags));
        views.add(view(jobFamily, "JOB_CLASSIFICATION", valid, withSoftwareCategory));
        views.add(view(aiCollaborative, "AI_COLLABORATION", valid, withAiCollaborative));
        views.add(view(enterpriseTrack, "ENTERPRISE_MARKING", companies, companiesMarked));
        return views;
    }

    /** UNIQUE(task_id, tag_type) 幂等键下 4 子任务成组出现，缺失=持久化状态不一致，显式失败（INV-17）。 */
    private Map<String, Object> requireSubTask(Map<String, Map<String, Object>> byType, String tagType) {
        Map<String, Object> row = byType.get(tagType);
        if (row == null) {
            throw new IllegalStateException("打标子任务缺失（uk_tagging_task_type 不一致，INV-17）：" + tagType);
        }
        return row;
    }

    private TaggingTaskView view(Map<String, Object> subTask, String type, long total, long succeeded) {
        String status = viewStatus((String) subTask.get("status"));
        if ("SUCCEEDED".equals(status)) {
            succeeded = total;   // 终态补全：成功=成果全部持久化（非终态保守下界在此修正）
        }
        TaggingTaskView v = new TaggingTaskView();
        v.setId(String.valueOf(subTask.get("id")));
        v.setType(type);
        v.setStatus(status);
        v.setTotal(total);
        v.setSucceeded(succeeded);
        v.setFailed("FAILED".equals(status) ? total - succeeded : 0);
        v.setDiagnostic((String) subTask.get("diagnostic"));
        return v;
    }

    /** 存储词表（PENDING/RUNNING/SUCCESS/FAILED）→ 视图词表（plan.md#3.5），词表越界显式失败。 */
    private static String viewStatus(String stored) {
        if ("SUCCESS".equals(stored)) {
            return "SUCCEEDED";
        }
        if ("PENDING".equals(stored) || "RUNNING".equals(stored) || "FAILED".equals(stored)) {
            return stored;
        }
        throw new IllegalStateException("打标子任务状态词表越界：" + stored);
    }
}
