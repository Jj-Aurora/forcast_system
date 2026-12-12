package com.jLu.service;

// Implements: [REQ-07][REQ-16][AC-21][AC-22][AC-43] tasks.md T099/T100 — 导入结果面板查询
// plan.md#3.5 ImportResultView/RatioValue/Page 契约。口径（2026-12-03 裁决）：
//   valid=is_duplicate=0 AND is_discarded=0；softwareRelated=valid 且 software_category∈软件三类（REQ-20）；
//   有效/重复/废弃率分母=raw；软件岗位导入占比分子=softwareRelated、分母=valid（REQ-16/AC-21 分子分母均不含重复）；
//   AI 打标成功率=成功子任务数÷子任务总数；jobs.status=VALID|DUPLICATE|DISCARDED、diagnostic=missing_fields、
//   skills=SKILL_EXTRACT_MAP 抽取原文技能标签（INV-03，用户裁决 2026-12-10）；
//   零分母不可计算（available=false 且不给 value，AC-22）；publishRange=有效记录 publish_time min/max（yyyy-MM-dd），
//   无有效发布日期=null（2026-12-11 用户裁决：生成建议弹窗据此自动推导分析依据周期）；导入结果人工确认（已处理）后可查：
//   PROCESSED/ANALYZING/COMPLETED（用户裁决 2026-12-10，校验步技能标签需要；AC-43 完成后可查不变），
//   未人工确认（PENDING/QUEUED）与 FAILED 仍 409 显式拒绝（plan.md#3.3）。
import com.jLu.dto.ImportResultView;
import com.jLu.dto.ImportTaskView;
import com.jLu.dto.Page;
import com.jLu.dto.RatioValue;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.RawSkillTagMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ImportResultService {

    /** jobs.status 词表（plan.md#3.5 ImportResultView.jobs，统一语言）。 */
    static final String JOB_VALID = "VALID";
    static final String JOB_DUPLICATE = "DUPLICATE";
    static final String JOB_DISCARDED = "DISCARDED";

    /** 结果可查状态（人工确认后；用户裁决 2026-12-10）：PROCESSED/ANALYZING/COMPLETED。 */
    static final Set<String> RESULT_READABLE_STATUSES = new HashSet<String>(
            Arrays.asList("PROCESSED", "ANALYZING", "COMPLETED"));

    private final ImportTaskMapper importTaskMapper;
    private final RawRecruitmentRecordMapper recordMapper;
    private final AiTaggingTaskMapper taggingTaskMapper;
    private final RawSkillTagMapper skillTagMapper;

    public ImportResultService(ImportTaskMapper importTaskMapper,
                               RawRecruitmentRecordMapper recordMapper,
                               AiTaggingTaskMapper taggingTaskMapper,
                               RawSkillTagMapper skillTagMapper) {
        this.importTaskMapper = importTaskMapper;
        this.recordMapper = recordMapper;
        this.taggingTaskMapper = taggingTaskMapper;
        this.skillTagMapper = skillTagMapper;
    }

    public ImportResultView queryResult(Long taskId, int page, int size) {
        if (taskId == null) {
            throw new IllegalArgumentException("taskId 不可为 null");
        }
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("page/size 必须大于 0：" + page + "/" + size);
        }
        Map<String, Object> taskRow = importTaskMapper.findTaskRowById(taskId);
        if (taskRow == null) {
            throw new ResourceNotFoundException("导入任务不存在：" + taskId);
        }
        String status = (String) taskRow.get("status");
        if (!RESULT_READABLE_STATUSES.contains(status)) {
            throw new StateConflictException(
                    "导入结果在人工确认后可查（当前状态：" + status + "）");
        }

        long raw = recordMapper.countByTask(taskId);
        long valid = recordMapper.countValidByTask(taskId);
        long duplicate = recordMapper.countDuplicateByTask(taskId);
        long discarded = recordMapper.countDiscardedByTask(taskId);
        long softwareRelated = recordMapper.countSoftwareRelatedByTask(taskId);
        long successSubTasks = taggingTaskMapper.countSuccessByTask(taskId);
        long totalSubTasks = taggingTaskMapper.countByTask(taskId);

        ImportResultView view = new ImportResultView();
        ImportTaskView taskView = UploadService.buildTaskView(taskRow);
        taskView.setTaggingStatus(deriveTaggingStatus(taskId));
        view.setTask(taskView);

        ImportResultView.Counts counts = new ImportResultView.Counts();
        counts.setRaw(raw);
        counts.setValid(valid);
        counts.setDuplicate(duplicate);
        counts.setDiscarded(discarded);
        counts.setSoftwareRelated(softwareRelated);
        view.setCounts(counts);

        ImportResultView.Rates rates = new ImportResultView.Rates();
        rates.setValid(ratio(valid, raw));
        rates.setDuplicate(ratio(duplicate, raw));
        rates.setDiscarded(ratio(discarded, raw));
        rates.setSoftwareImport(ratio(softwareRelated, valid));
        rates.setAiTaggingSuccess(ratio(successSubTasks, totalSubTasks));
        view.setRates(rates);

        view.setPublishRange(buildPublishRange(recordMapper.findValidPublishRangeByTask(taskId)));
        view.setAnalysisCompanies(recordMapper.findAnalysisCompaniesByTask(taskId));

        int offset = (page - 1) * size;
        List<ImportResultView.JobItem> items = new ArrayList<ImportResultView.JobItem>();
        List<Long> recordIds = new ArrayList<Long>();
        for (Map<String, Object> row : recordMapper.findResultJobPage(taskId, offset, size)) {
            ImportResultView.JobItem item = new ImportResultView.JobItem();
            long recordId = Long.parseLong(String.valueOf(row.get("id")));
            item.setRawRecordId(String.valueOf(recordId));
            item.setEnterpriseName((String) row.get("company_name"));
            item.setJobName((String) row.get("position_name"));
            item.setStatus(jobStatus(row));
            item.setDiagnostic((String) row.get("missing_fields"));
            items.add(item);
            recordIds.add(recordId);
        }
        Map<Long, List<String>> skillsByRecord = loadRawSkills(recordIds);
        for (ImportResultView.JobItem item : items) {
            List<String> skills = skillsByRecord.get(Long.parseLong(item.getRawRecordId()));
            item.setSkills(skills == null ? new ArrayList<String>() : skills);
        }
        Page<ImportResultView.JobItem> jobs = new Page<ImportResultView.JobItem>();
        jobs.setItems(items);
        jobs.setPage(page);
        jobs.setSize(size);
        jobs.setTotal(raw);
        view.setJobs(jobs);
        return view;
    }

    /** 批量回读原文技能标签（INV-03）：按 record_id 分组、保持原文顺序；无标签记录不入表（回读侧给空数组）。 */
    private Map<Long, List<String>> loadRawSkills(List<Long> recordIds) {
        Map<Long, List<String>> skillsByRecord = new HashMap<Long, List<String>>();
        if (recordIds.isEmpty()) {
            return skillsByRecord;
        }
        for (Map<String, Object> row : skillTagMapper.findByRecordIds(recordIds)) {
            Long recordId = Long.parseLong(String.valueOf(row.get("record_id")));
            List<String> tags = skillsByRecord.get(recordId);
            if (tags == null) {
                tags = new ArrayList<String>();
                skillsByRecord.put(recordId, tags);
            }
            tags.add((String) row.get("tag_text"));
        }
        return skillsByRecord;
    }

    /** publishRange（2026-12-11 用户裁决）：有效记录 publish_time min/max（yyyy-MM-dd）；无有效发布日期=null
     *  （MyBatis Map 行全列为 NULL 时可能返回 null 或空 Map，均按无范围处理，不以伪范围冒充）。 */
    private static ImportResultView.PublishRange buildPublishRange(Map<String, Object> row) {
        Object min = row == null ? null : row.get("min_publish");
        Object max = row == null ? null : row.get("max_publish");
        if (min == null || max == null) {
            return null;
        }
        ImportResultView.PublishRange range = new ImportResultView.PublishRange();
        range.setMin(String.valueOf(min));
        range.setMax(String.valueOf(max));
        return range;
    }

    /** 比率（AC-22 零分母不可计算）：value=百分数（HALF_UP 保留两位小数 + %）。 */
    private static RatioValue ratio(long numerator, long denominator) {
        RatioValue ratio = new RatioValue();
        ratio.setNumerator(numerator);
        ratio.setDenominator(denominator);
        if (denominator == 0) {
            ratio.setAvailable(false);
            return ratio;
        }
        ratio.setAvailable(true);
        ratio.setValue(BigDecimal.valueOf(numerator * 100L)
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP).toPlainString() + "%");
        return ratio;
    }

    /** jobs.status（plan.md#3.5）：重复/废弃标记区分，其余有效。 */
    private static String jobStatus(Map<String, Object> row) {
        if (isTrue(row.get("is_duplicate"))) {
            return JOB_DUPLICATE;
        }
        if (isTrue(row.get("is_discarded"))) {
            return JOB_DISCARDED;
        }
        return JOB_VALID;
    }

    private static boolean isTrue(Object value) {
        return Boolean.TRUE.equals(value) || (value instanceof Number && ((Number) value).intValue() == 1);
    }

    /** taggingStatus（plan.md#3.5）：由打标子任务聚合（无子任务=NOT_STARTED；失败>运行>待执行>SUCCEEDED）。 */
    private String deriveTaggingStatus(Long taskId) {
        List<Map<String, Object>> subTasks = taggingTaskMapper.findByTaskId(taskId);
        if (subTasks.isEmpty()) {
            return "NOT_STARTED";
        }
        boolean anyRunning = false;
        boolean anyPending = false;
        for (Map<String, Object> subTask : subTasks) {
            String subStatus = (String) subTask.get("status");
            if ("FAILED".equals(subStatus)) {
                return "FAILED";
            }
            if ("RUNNING".equals(subStatus)) {
                anyRunning = true;
            } else if ("PENDING".equals(subStatus)) {
                anyPending = true;
            }
        }
        if (anyRunning) {
            return "RUNNING";
        }
        if (anyPending) {
            return "PENDING";
        }
        return "SUCCEEDED";
    }
}
