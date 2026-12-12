package com.jLu.service;

// Implements: [REQ-08][AC-10][AC-45][INV-09][INV-17] tasks.md T089/T090 — AI 打标编排服务
// plan.md#2.7 逐项承接：
//   自动启动与失败重试：已处理任务自动转分析中并创建打标子任务；失败重试仅重置失败/未完成环节，成功结果保持不变；
//   AI 批次领取：数据服务条件更新领取子任务（PENDING→RUNNING），唯一幂等键（uk_tagging_task_type）防重复结果，
//   HTTP 调用在数据库事务外，逐批落库保留成功成果（AC-10/INV-07）。
// plan.md#1.6 显式失败：远程调用失败保留服务、请求 ID、超时/响应摘要，不使用默认值掩盖。
import com.jLu.client.AiCapabilityClient;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.ClassifiedJob;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.EnterpriseMarkingRequest;
import com.jLu.dto.JobClassificationRequest;
import com.jLu.dto.JobClassificationResult;
import com.jLu.dto.MarkedCompany;
import com.jLu.dto.RawTagInput;
import com.jLu.dto.SkillExtractionItem;
import com.jLu.dto.SkillExtractionRequest;
import com.jLu.dto.TagMappingItem;
import com.jLu.dto.TagMappingRequest;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.StandardSkillTagMapper;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class AiTaggingOrchestrationService {

    /** 打标子任务四类（db-design.md#ENTITY-12 tag_type 词表，统一语言；创建顺序即执行顺序）。 */
    static final String TAG_SKILL_EXTRACT_MAP = "SKILL_EXTRACT_MAP";
    static final String TAG_AI_COLLABORATIVE = "AI_COLLABORATIVE";
    static final String TAG_ENTERPRISE_TRACK = "ENTERPRISE_TRACK";
    static final String TAG_JOB_FAMILY = "JOB_FAMILY";
    static final List<String> TAG_TYPES = Collections.unmodifiableList(java.util.Arrays.asList(
            TAG_SKILL_EXTRACT_MAP, TAG_AI_COLLABORATIVE, TAG_ENTERPRISE_TRACK, TAG_JOB_FAMILY));

    /** 岗位族四类词表 → software_category（plan.md#3.4 落库翻译表，越界显式失败）。 */
    private static final Map<String, String> SOFTWARE_CATEGORY_BY_JOB_FAMILY;
    static {
        Map<String, String> m = new HashMap<String, String>();
        m.put("软件研发", "SOFTWARE_DEV");
        m.put("数据与 AI", "DATA_AI");
        m.put("测试运维", "TEST_OPS");
        m.put("其他岗位", "OTHER");
        SOFTWARE_CATEGORY_BY_JOB_FAMILY = Collections.unmodifiableMap(m);
    }

    private final ImportTaskMapper importTaskMapper;
    private final AiTaggingTaskMapper taggingTaskMapper;
    private final RawRecruitmentRecordMapper recordMapper;
    private final StandardSkillTagMapper standardSkillTagMapper;
    private final SkillTagResultService skillTagResultService;
    private final AutoPublishService autoPublishService;
    private final AiCapabilityClient aiCapabilityClient;
    private final Clock clock;
    private final int taggingBatchSize;

    public AiTaggingOrchestrationService(ImportTaskMapper importTaskMapper,
                                         AiTaggingTaskMapper taggingTaskMapper,
                                         RawRecruitmentRecordMapper recordMapper,
                                         StandardSkillTagMapper standardSkillTagMapper,
                                         SkillTagResultService skillTagResultService,
                                         AutoPublishService autoPublishService,
                                         AiCapabilityClient aiCapabilityClient,
                                         Clock clock,
                                         @Value("${import.tagging-batch-size:50}") int taggingBatchSize) {
        if (taggingBatchSize < 1) {
            throw new IllegalArgumentException("taggingBatchSize 必须大于 0：" + taggingBatchSize);
        }
        this.importTaskMapper = importTaskMapper;
        this.taggingTaskMapper = taggingTaskMapper;
        this.recordMapper = recordMapper;
        this.standardSkillTagMapper = standardSkillTagMapper;
        this.skillTagResultService = skillTagResultService;
        this.autoPublishService = autoPublishService;
        this.aiCapabilityClient = aiCapabilityClient;
        this.clock = clock;
        this.taggingBatchSize = taggingBatchSize;
    }

    /**
     * 人工确认后自动启动分析（plan.md#2.7 自动启动）：已处理→分析中（条件迁移）并创建四类打标子任务。
     * 唯一幂等键（UNIQUE(task_id, tag_type)）：重复启动不重复创建子任务（INV-17/AC-45）。
     */
    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> startAnalysis(Long taskId) {
        if (taskId == null) {
            throw new IllegalArgumentException("taskId 不可为 null");
        }
        if (importTaskMapper.findTaskRowById(taskId) == null) {
            throw new ResourceNotFoundException("导入任务不存在：" + taskId);
        }
        if (importTaskMapper.transitionProcessedToAnalyzing(taskId) == 0) {
            Map<String, Object> fresh = importTaskMapper.findTaskRowById(taskId);
            String status = fresh == null ? null : (String) fresh.get("status");
            if (!"ANALYZING".equals(status)) {
                throw new StateConflictException(
                        "仅已处理任务可自动启动分析（当前状态：" + status + "）");
            }
            // 幂等重入：已处于分析中，仅确保打标子任务存在（INSERT IGNORE）
        }
        for (String tagType : TAG_TYPES) {
            taggingTaskMapper.insertIfAbsent(taskId, tagType, "PENDING");
        }
        return taggingTaskMapper.findByTaskId(taskId);
    }

    /**
     * 已处理任务自动启动分析（plan.md#2.7 自动启动、plan.md#3.3「分析任务由系统后续启动」）：
     * 按创建顺序领取一个已处理任务，转分析中并创建四类打标子任务（幂等），供调度持续排空。
     * 岗位标签抽取（SKILL_EXTRACT_MAP）等打标环节由 {@link #processNext()} 随后执行。
     *
     * @return true=本次启动了一个任务；false=无已处理任务
     */
    public boolean startNextAnalysis() {
        Map<String, Object> row = importTaskMapper.findNextProcessed();
        if (row == null) {
            return false;
        }
        startAnalysis(((Number) row.get("id")).longValue());
        return true;
    }

    /**
     * 领取并执行一个待执行打标子任务（plan.md#2.7 AI 批次领取）：
     * 条件状态迁移领取（PENDING→RUNNING），HTTP 调用在数据库事务外、逐批落库；
     * 成功→SUCCESS；失败→FAILED 保留诊断与成功成果，主任务转失败（plan.md#2.3）。
     *
     * @return true=本次领取并执行了一个子任务；false=无待执行子任务或已被其他执行者领取
     */
    public boolean processNext() {
        Map<String, Object> next = taggingTaskMapper.findNextPending();
        if (next == null) {
            return false;
        }
        long subTaskId = ((Number) next.get("id")).longValue();
        long taskId = ((Number) next.get("task_id")).longValue();
        String tagType = (String) next.get("tag_type");
        if (taggingTaskMapper.claimForExecution(subTaskId, LocalDateTime.now(clock)) == 0) {
            return false;   // 唯一执行者：已被领取，防重复结果（INV-17）
        }
        try {
            executeStage(taskId, tagType);
            taggingTaskMapper.markSucceeded(subTaskId, LocalDateTime.now(clock));
        } catch (RuntimeException e) {
            String summary = remoteFailureSummary(tagType, e);
            taggingTaskMapper.markFailed(subTaskId, summary, LocalDateTime.now(clock));
            importTaskMapper.transitionAnalyzingToFailed(taskId, summary);
            return true;
        }
        autoPublishService.tryPublish(taskId);   // 自动完成检查/全部成功自动发布（plan.md#2.7、REQ-28）
        return true;
    }

    /**
     * 失败重试（AC-45、plan.md#2.3 失败→分析中）：仅重置失败/未完成环节，成功结果保持不变；
     * 不重复创建记录、不重复正式导入。仅失败任务可重试（Fail-Fast）。
     */
    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> retryFailedAnalysis(Long taskId) {
        if (taskId == null) {
            throw new IllegalArgumentException("taskId 不可为 null");
        }
        Map<String, Object> taskRow = importTaskMapper.findTaskRowById(taskId);
        if (taskRow == null) {
            throw new ResourceNotFoundException("导入任务不存在：" + taskId);
        }
        if (!"FAILED".equals(taskRow.get("status"))) {
            throw new StateConflictException(
                    "仅失败任务可重试分析（当前状态：" + taskRow.get("status") + "）");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        for (Map<String, Object> subTask : taggingTaskMapper.findByTaskId(taskId)) {
            String status = (String) subTask.get("status");
            if ("FAILED".equals(status) || "RUNNING".equals(status)) {
                taggingTaskMapper.resetForRetry(((Number) subTask.get("id")).longValue(), now);
            }
        }
        if (importTaskMapper.transitionFailedToAnalyzing(taskId) == 0) {
            throw new StateConflictException("重试竞争失败：任务已不处于失败");
        }
        autoPublishService.tryPublish(taskId);   // 重试后执行自动完成检查（plan.md#5.3 发布表）
        return taggingTaskMapper.findByTaskId(taskId);
    }

    // ================= 环节执行（HTTP 在事务外，逐批落库） =================

    private void executeStage(long taskId, String tagType) {
        if (TAG_SKILL_EXTRACT_MAP.equals(tagType)) {
            runSkillExtractionAndMapping(taskId);
        } else if (TAG_JOB_FAMILY.equals(tagType)) {
            runJobFamilyClassification(taskId);
        } else if (TAG_AI_COLLABORATIVE.equals(tagType)) {
            runAiCollaborativeMarking(taskId);
        } else if (TAG_ENTERPRISE_TRACK.equals(tagType)) {
            runEnterpriseMarking(taskId);
        } else {
            throw new IllegalStateException("打标子任务类型越界（db-design.md#ENTITY-12）：" + tagType);
        }
    }

    /** 技能抽取 + 标签映射（SKILL_EXTRACT_MAP 两相位，REQ-18/19）：仅处理未完成条目，复用成功结果（AC-45）。 */
    private void runSkillExtractionAndMapping(long taskId) {
        // 相位1：技能抽取（原始标签原文保留，INV-03）
        Set<Long> tagged = skillTagResultService.findRecordIdsWithRawTags(taskId);
        List<AiJobInput> pendingJobs = new ArrayList<AiJobInput>();
        for (Map<String, Object> row : recordMapper.findValidByTask(taskId)) {
            long recordId = ((Number) row.get("id")).longValue();
            if (!tagged.contains(recordId)) {
                pendingJobs.add(toJobInput(row));
            }
        }
        for (List<AiJobInput> batch : partition(pendingJobs)) {
            List<SkillExtractionItem> items = aiCapabilityClient.extractSkills(new SkillExtractionRequest(batch));
            if (items == null) {
                throw new IllegalStateException("技能抽取响应为 null");
            }
            Map<Long, List<String>> tagsByRecord = new LinkedHashMap<Long, List<String>>();
            for (SkillExtractionItem item : items) {
                if (item.getId() == null || item.getTags() == null) {
                    throw new IllegalStateException("技能抽取结果缺 id/tags：" + item.getId());
                }
                tagsByRecord.put(Long.parseLong(item.getId()), item.getTags());
            }
            skillTagResultService.saveSkillExtractionResults(taskId, tagsByRecord);
        }

        // 相位2：标签映射（已映射 mapped_by=AI、待映射不建行，plan.md#3.4 翻译表）
        List<Map<String, Object>> rawTags = skillTagResultService.findRawTagsWithoutMapping(taskId);
        Map<String, String> standardTags = loadStandardTagDictionary();
        for (List<Map<String, Object>> batch : partition(rawTags)) {
            List<RawTagInput> inputs = new ArrayList<RawTagInput>();
            for (Map<String, Object> row : batch) {
                inputs.add(new RawTagInput(String.valueOf(((Number) row.get("id")).longValue()),
                        (String) row.get("tag_text")));
            }
            List<TagMappingItem> items = aiCapabilityClient.mapTags(new TagMappingRequest(standardTags, inputs));
            skillTagResultService.saveTagMappingResults(items);
        }
    }

    /** 岗位分类（JOB_FAMILY，REQ-20）：jobFamily 四类词表→software_category（plan.md#3.4 翻译表）。 */
    private void runJobFamilyClassification(long taskId) {
        for (List<Map<String, Object>> batch : partition(recordMapper.findValidWithoutSoftwareCategory(taskId))) {
            JobClassificationResult result = aiCapabilityClient.classifyJobs(
                    new JobClassificationRequest(toJobInputs(batch), Collections.<CompanyInput>emptyList()));
            if (result == null || result.getJobs() == null) {
                throw new IllegalStateException("岗位分类响应缺 jobs");
            }
            for (ClassifiedJob job : result.getJobs()) {
                if (job.getId() == null || job.getJobFamily() == null) {
                    throw new IllegalStateException("岗位分类结果缺 id/jobFamily：" + job.getId());
                }
                String category = SOFTWARE_CATEGORY_BY_JOB_FAMILY.get(job.getJobFamily());
                if (category == null) {
                    throw new IllegalStateException("jobFamily 越界词表（plan.md#3.4）：" + job.getJobFamily());
                }
                recordMapper.updateSoftwareCategory(Long.parseLong(job.getId()), category);
            }
        }
    }

    /** AI 协同标记（AI_COLLABORATIVE，REQ-20/INV-04）：数字 0/1 回填，未判定保持 NULL 不以 0 冒充。 */
    private void runAiCollaborativeMarking(long taskId) {
        for (List<Map<String, Object>> batch : partition(recordMapper.findValidWithoutAiCollaborative(taskId))) {
            JobClassificationResult result = aiCapabilityClient.classifyJobs(
                    new JobClassificationRequest(toJobInputs(batch), Collections.<CompanyInput>emptyList()));
            if (result == null || result.getJobs() == null) {
                throw new IllegalStateException("AI 协同判定响应缺 jobs");
            }
            for (ClassifiedJob job : result.getJobs()) {
                Integer flag = job.getAiCollaborativeFlag();
                if (job.getId() == null || flag == null || (flag != 0 && flag != 1)) {
                    throw new IllegalStateException("aiCollaborativeFlag 必须数字 0/1：" + job.getId());
                }
                recordMapper.updateAiCollaborative(Long.parseLong(job.getId()), flag);
            }
        }
    }

    /** 企业软数智云标记（ENTERPRISE_TRACK，REQ-10/INV-04）：aiFlag 1/0 按企业回填，未判定保持 NULL。 */
    private void runEnterpriseMarking(long taskId) {
        for (List<String> batch : partition(recordMapper.findDistinctCompaniesWithoutEnterpriseTrack(taskId))) {
            List<CompanyInput> companies = new ArrayList<CompanyInput>();
            for (String company : batch) {
                companies.add(new CompanyInput(company, company));
            }
            List<MarkedCompany> marked = aiCapabilityClient.markEnterprises(new EnterpriseMarkingRequest(companies));
            if (marked == null) {
                throw new IllegalStateException("企业软数智云判定响应为 null");
            }
            for (MarkedCompany company : marked) {
                Integer flag = company.getAiFlag();
                if (company.getId() == null || flag == null || (flag != 0 && flag != 1)) {
                    throw new IllegalStateException("aiFlag 必须数字 0/1：" + company.getId());
                }
                recordMapper.updateEnterpriseTrackByCompany(taskId, company.getId(), flag);
            }
        }
    }

    // ================= 支撑 =================

    /** 远程失败摘要（plan.md#1.6）：保留服务、请求 ID、超时/响应摘要；显式失败不掩盖。 */
    private static String remoteFailureSummary(String tagType, RuntimeException e) {
        if (e instanceof DownstreamServiceException) {
            return e.getMessage();   // 客户端已保留服务/请求 ID/摘要
        }
        String requestId = MDC.get(com.jLu.config.LoggingConfig.REQUEST_ID_MDC_KEY);
        return "AI 打标环节失败：" + tagType + " 调用失败：service=ai-service，requestId="
                + (requestId == null ? "无" : requestId) + "，摘要=" + e.getMessage();
    }

    /** 标准技能标签字典（key=标准标签 ID 字符串，value=标签名，plan.md#3.4 standardTags）。 */
    private Map<String, String> loadStandardTagDictionary() {
        Map<String, String> dictionary = new LinkedHashMap<String, String>();
        for (Map<String, Object> row : standardSkillTagMapper.findActiveStandardTags()) {
            dictionary.put(String.valueOf(((Number) row.get("id")).longValue()), (String) row.get("tag_name"));
        }
        return dictionary;
    }

    private static AiJobInput toJobInput(Map<String, Object> row) {
        AiJobInput job = new AiJobInput();
        job.setId(String.valueOf(((Number) row.get("id")).longValue()));
        job.setJobName((String) row.get("position_name"));
        job.setJd((String) row.get("jd_text"));
        return job;
    }

    private List<AiJobInput> toJobInputs(List<Map<String, Object>> rows) {
        // plan.md#3.4 {dynamicJson} 元素 skills=已映射标准技能标签（参考）：按 record_id 批量回读，无映射给空数组
        List<Long> recordIds = new ArrayList<Long>();
        for (Map<String, Object> row : rows) {
            recordIds.add(((Number) row.get("id")).longValue());
        }
        Map<Long, List<String>> skillsByRecord = new LinkedHashMap<Long, List<String>>();
        for (Map<String, Object> tagRow : skillTagResultService.findStandardTagNamesByRecordIds(recordIds)) {
            Long recordId = ((Number) tagRow.get("record_id")).longValue();
            List<String> tags = skillsByRecord.get(recordId);
            if (tags == null) {
                tags = new ArrayList<String>();
                skillsByRecord.put(recordId, tags);
            }
            tags.add((String) tagRow.get("tag_name"));
        }
        List<AiJobInput> jobs = new ArrayList<AiJobInput>();
        for (Map<String, Object> row : rows) {
            AiJobInput job = toJobInput(row);
            List<String> skills = skillsByRecord.get(Long.parseLong(job.getId()));
            job.setSkills(skills == null ? new ArrayList<String>() : skills);
            jobs.add(job);
        }
        return jobs;
    }

    /** 批次切分（HTTP 批量调用粒度，配置 import.tagging-batch-size）。 */
    private <T> List<List<T>> partition(List<T> items) {
        List<List<T>> batches = new ArrayList<List<T>>();
        for (int from = 0; from < items.size(); from += taggingBatchSize) {
            batches.add(items.subList(from, Math.min(from + taggingBatchSize, items.size())));
        }
        return batches;
    }
}
