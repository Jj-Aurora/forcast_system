package com.jLu.service;

// Implements: [REQ-07][REQ-16][AC-21][AC-22][AC-43] tasks.md T099/T100 — 导入结果面板查询
// plan.md#3.5 ImportResultView/RatioValue/Page 契约。口径（2026-12-03 裁决）：
//   valid=is_duplicate=0 AND is_discarded=0；softwareRelated=valid 且 software_category∈软件三类（REQ-20）；
//   有效/重复/废弃率分母=raw；软件岗位导入占比分子=softwareRelated、分母=valid（REQ-16/AC-21 分子分母均不含重复）；
//   AI 打标成功率=成功子任务数÷子任务总数；jobs.status=VALID|DUPLICATE|DISCARDED、diagnostic=missing_fields；
//   零分母不可计算（available=false 且不给 value，AC-22）；导入结果仅任务已完成（自动正式导入）后可查
//   （AC-43 Given、plan.md#3.3 409）。
import com.jLu.dto.ImportResultView;
import com.jLu.dto.ImportTaskView;
import com.jLu.dto.Page;
import com.jLu.dto.RatioValue;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class ImportResultService {

    /** jobs.status 词表（plan.md#3.5 ImportResultView.jobs，统一语言）。 */
    static final String JOB_VALID = "VALID";
    static final String JOB_DUPLICATE = "DUPLICATE";
    static final String JOB_DISCARDED = "DISCARDED";

    private final ImportTaskMapper importTaskMapper;
    private final RawRecruitmentRecordMapper recordMapper;
    private final AiTaggingTaskMapper taggingTaskMapper;

    public ImportResultService(ImportTaskMapper importTaskMapper,
                               RawRecruitmentRecordMapper recordMapper,
                               AiTaggingTaskMapper taggingTaskMapper) {
        this.importTaskMapper = importTaskMapper;
        this.recordMapper = recordMapper;
        this.taggingTaskMapper = taggingTaskMapper;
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
        if (!"COMPLETED".equals(status)) {
            throw new StateConflictException(
                    "导入结果仅在任务已完成（自动正式导入）后可查（当前状态：" + status + "）");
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

        int offset = (page - 1) * size;
        List<ImportResultView.JobItem> items = new ArrayList<ImportResultView.JobItem>();
        for (Map<String, Object> row : recordMapper.findResultJobPage(taskId, offset, size)) {
            ImportResultView.JobItem item = new ImportResultView.JobItem();
            item.setRawRecordId(String.valueOf(row.get("id")));
            item.setEnterpriseName((String) row.get("company_name"));
            item.setJobName((String) row.get("position_name"));
            item.setStatus(jobStatus(row));
            item.setDiagnostic((String) row.get("missing_fields"));
            items.add(item);
        }
        Page<ImportResultView.JobItem> jobs = new Page<ImportResultView.JobItem>();
        jobs.setItems(items);
        jobs.setPage(page);
        jobs.setSize(size);
        jobs.setTotal(raw);
        view.setJobs(jobs);
        return view;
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
