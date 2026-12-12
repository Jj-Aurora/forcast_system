package com.jLu.service;

// Implements: [REQ-24][AC-30][INV-11] tasks.md T137/T138 — 专业调整建议生成编排
// spec.md#REQ-24：建议生成参数=目标课程体系（学年+版本号）+分析依据周期（可多个季度合并分析）
//   +建议范围（专业方向/课程内容/知识技能点，可多选）+补充说明；建议及其依据只使用 AI 判定为
//   软数智云企业的岗位数据分析，不用目标企业数据库数据；任何企业可使用全局公开数据。
// spec.md#AC-30：每次生成 10~14 条，每条标注所属范围三类之一与高/中/低优先级；
//   条数不足或超范围显式暴露，不落库伪完整建议。
// spec.md#INV-11：建议可追溯产生依据（快照 snapshot_json + 来源批次 source_import_id）。
// plan.md#2.6 链路：课程服务 → 数据服务获取分析快照 → AI 服务 → 课程服务保存建议；
//   远程失败不生成完整建议（plan.md#1.5）；快照 dataSufficient=false 显式"数据不足"提示（REQ-24 异常）。
// 链路两端 HTTP 调用在数据库事务外（plan.md#2.7），落库与审计走 MajorSuggestionSaveService 本地事务。

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.AdjustmentSnapshotClient;
import com.jLu.client.AdjustmentSuggestionAiClient;
import com.jLu.dto.AdjustmentSnapshot;
import com.jLu.dto.AdjustmentSnapshotRequest;
import com.jLu.dto.AdjustmentSuggestionItem;
import com.jLu.dto.AdjustmentSuggestionRequest;
import com.jLu.dto.AnalysisPeriod;
import com.jLu.dto.SuggestionGenerationRequest;
import com.jLu.dto.SuggestionGenerationView;
import com.jLu.entity.Priority;
import com.jLu.entity.RecommendedType;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.mapper.KnowledgePointMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class SuggestionGenerationService {

    /** 分析依据周期标签："2026 Q1" / "2026 Q1-Q2"（可多季度合并，落 major_suggestion_batch.analysis_period）。 */
    private static final Pattern QUARTER_LABEL = Pattern.compile("^(\\d{4}) Q([1-4])(?:-Q([1-4]))?$");

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final AdjustmentSnapshotClient snapshotClient;
    private final AdjustmentSuggestionAiClient aiClient;
    private final CurriculumMapper curriculumMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final MajorSuggestionSaveService saveService;

    public SuggestionGenerationService(AdjustmentSnapshotClient snapshotClient,
                                       AdjustmentSuggestionAiClient aiClient,
                                       CurriculumMapper curriculumMapper,
                                       KnowledgePointMapper knowledgePointMapper,
                                       MajorSuggestionSaveService saveService) {
        this.snapshotClient = Objects.requireNonNull(snapshotClient, "snapshotClient");
        this.aiClient = Objects.requireNonNull(aiClient, "aiClient");
        this.curriculumMapper = Objects.requireNonNull(curriculumMapper, "curriculumMapper");
        this.knowledgePointMapper = Objects.requireNonNull(knowledgePointMapper, "knowledgePointMapper");
        this.saveService = Objects.requireNonNull(saveService, "saveService");
    }

    /**
     * 生成链路：取数据快照（仅软数智云企业数据）→ 调 AI 生成 → 保存批次与建议（一对多）。
     * <p>
     * Implements: [AC-30] 每次生成 10~14 条，不足或超范围显式暴露、不落库伪完整建议；
     * 远程失败（快照/AI 任一）显式失败（503 语义），不保存无依据的完整建议；
     * 快照 dataSufficient=false 显式"数据不足"提示。批次 FAILED + ai_diagnostic 显式暴露诊断（INV-07）。
     */
    public SuggestionGenerationView generate(SuggestionGenerationRequest request, Long userId) {
        // ===== 请求校验（Fail-Fast，plan.md#3.6） =====
        if (request == null) {
            throw new IllegalArgumentException("请求体必填（plan.md#3.3）");
        }
        if (request.getCurriculumId() == null) {
            throw new IllegalArgumentException("curriculumId 必填（目标课程体系，plan.md#3.3）");
        }
        if (request.getImportId() == null) {
            throw new IllegalArgumentException("importId 必填（来源导入批次，plan.md#3.3）");
        }
        String analysisPeriod = request.getAnalysisPeriod();
        LocalDate[] range = parseQuarterRange(analysisPeriod);
        List<RecommendedType> scope = parseScope(request.getRecommendedTypes());

        Map<String, Object> curriculum = curriculumMapper.findCurriculumById(request.getCurriculumId());
        if (curriculum == null) {
            throw new ResourceNotFoundException("目标课程体系不存在：" + request.getCurriculumId());
        }

        // ===== 生成批次（RUNNING，异步任务起点，202 AI 任务） =====
        long batchId = saveService.createRunningBatch(request.getCurriculumId(), analysisPeriod,
                scopeCodes(scope), request.getNotes(), userId);

        // ===== 取数据快照（仅软数智云企业数据，远程调用在事务外） =====
        AdjustmentSnapshot snapshot;
        try {
            snapshot = snapshotClient.fetchSnapshot(new AdjustmentSnapshotRequest(
                    new AnalysisPeriod(range[0].toString(), range[1].toString())));
        } catch (Exception e) {
            saveService.markBatchFailed(batchId, "数据快照获取失败：" + e.getMessage());
            throw new RemoteServiceUnavailableException("data-service",
                    "数据快照获取失败，专业调整建议未生成：" + e.getMessage());
        }
        if (!snapshot.getDataSufficient()) {
            saveService.markBatchFailed(batchId, "数据不足：快照 dataSufficient=false（REQ-24 异常）");
            throw new BusinessValidationException("数据不足：分析依据数据不足，无法生成完整建议（REQ-24）");
        }

        // ===== 调 AI 生成（快照 + 目标课程体系作为输入，plan.md#3.4 契约） =====
        List<AdjustmentSuggestionItem> items;
        try {
            items = aiClient.generate(buildAiRequest(request, curriculum, snapshot, analysisPeriod));
        } catch (Exception e) {
            saveService.markBatchFailed(batchId, "AI 建议生成失败：" + e.getMessage());
            throw new RemoteServiceUnavailableException("ai-service",
                    "AI 建议生成失败，专业调整建议未生成：" + e.getMessage());
        }

        // ===== 结果校验（AC-30：10~14 条、范围三类之一且不超勾选、优先级越界词表） =====
        try {
            validateResult(items, scope);
        } catch (BusinessValidationException e) {
            saveService.markBatchFailed(batchId, "AI 生成结果校验失败：" + e.getMessage());
            throw e;
        }

        // ===== 本地事务落库：批次 + 建议（一对多）+ 审计同提交（plan.md#4.3） =====
        return saveService.saveGenerated(batchId, snapshot.getJobDemandTotal(), items,
                toJson(snapshot), firstSourceImportId(snapshot), userId);
    }

    // ================= 结果校验（AC-30 产出规模，失败显式） =================

    private static void validateResult(List<AdjustmentSuggestionItem> items, List<RecommendedType> scope) {
        int count = items == null ? 0 : items.size();
        if (count < 10 || count > 14) {
            throw new BusinessValidationException("AI 生成结果 " + count + " 条，不满足每次生成 10~14 条（AC-30），未落库");
        }
        for (AdjustmentSuggestionItem item : items) {
            RecommendedType type = typeByCode(item.getRecommendedTypeCode());
            if (type == null) {
                throw new BusinessValidationException(
                        "AI 建议范围越界（必须为专业方向/课程内容/知识技能点三类之一）：" + item.getRecommendedTypeCode());
            }
            if (!scope.contains(type)) {
                throw new BusinessValidationException("AI 建议不在勾选范围：" + item.getRecommendedType());
            }
            if (!isLegalLevel(item.getLevel())) {
                throw new BusinessValidationException("AI 建议优先级越界（必须为 HIGH/MEDIUM/LOW）：" + item.getLevel());
            }
        }
    }

    private static RecommendedType typeByCode(String code) {
        for (RecommendedType type : RecommendedType.values()) {
            if (type.getCode().equals(code)) {
                return type;
            }
        }
        return null;
    }

    /** 优先级词表（HIGH/MEDIUM/LOW，db-design.md#ENTITY-24 priority）。 */
    private static boolean isLegalLevel(String level) {
        for (Priority priority : Priority.values()) {
            if (priority.getCode().equals(level)) {
                return true;
            }
        }
        return false;
    }

    // ================= 请求装配（REQ-24 生成参数 → 快照区间/AI 请求） =================

    /**
     * 解析分析依据周期（可多季度合并）："2026 Q1" / "2026 Q1-Q2" → 快照查询区间 [from 含, to 末日]。
     */
    private static LocalDate[] parseQuarterRange(String label) {
        if (label == null) {
            throw new IllegalArgumentException("analysisPeriod 必填（分析依据周期，如 \"2026 Q1-Q2\"）");
        }
        Matcher matcher = QUARTER_LABEL.matcher(label);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "分析依据周期格式非法（期望如 \"2026 Q1\" 或 \"2026 Q1-Q2\"，可多季度合并）：" + label);
        }
        int year = Integer.parseInt(matcher.group(1));
        int startQuarter = Integer.parseInt(matcher.group(2));
        int endQuarter = matcher.group(3) == null ? startQuarter : Integer.parseInt(matcher.group(3));
        if (endQuarter < startQuarter) {
            throw new IllegalArgumentException("分析依据周期区间非法（起始季度晚于结束季度）：" + label);
        }
        LocalDate from = LocalDate.of(year, 3 * startQuarter - 2, 1);
        LocalDate to = LocalDate.of(year, 3 * endQuarter - 2, 1).plusMonths(3).minusDays(1);
        return new LocalDate[]{from, to};
    }

    /** 建议范围勾选（中文三类，可多选）→ 词表校验 + 组码序列（scope 落库逗号分隔组码）。 */
    private static List<RecommendedType> parseScope(List<String> selected) {
        if (selected == null || selected.isEmpty()) {
            throw new IllegalArgumentException("建议范围必填（专业方向/课程内容/知识技能点，可多选，REQ-24）");
        }
        Set<RecommendedType> scope = new LinkedHashSet<RecommendedType>();
        for (String name : selected) {
            RecommendedType matched = null;
            for (RecommendedType type : RecommendedType.values()) {
                if (type.getDisplayName().equals(name)) {
                    matched = type;
                    break;
                }
            }
            if (matched == null) {
                throw new IllegalArgumentException(
                        "建议范围越界词表（专业方向/课程内容/知识技能点）：" + name);
            }
            scope.add(matched);
        }
        return new ArrayList<RecommendedType>(scope);
    }

    private static String scopeCodes(List<RecommendedType> scope) {
        StringBuilder sb = new StringBuilder();
        for (RecommendedType type : scope) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(type.getCode());
        }
        return sb.toString();
    }

    private AdjustmentSuggestionRequest buildAiRequest(SuggestionGenerationRequest request,
                                                       Map<String, Object> curriculum,
                                                       AdjustmentSnapshot snapshot,
                                                       String analysisPeriod) {
        AdjustmentSuggestionRequest aiRequest = new AdjustmentSuggestionRequest();
        aiRequest.setAnalysisPeriod(analysisPeriod);
        aiRequest.setAcademicYear(String.valueOf(curriculum.get("academic_year")));
        aiRequest.setVersionNo(String.valueOf(curriculum.get("version_no")));
        aiRequest.setRecommendedTypes(new ArrayList<String>(request.getRecommendedTypes()));
        aiRequest.setNotes(request.getNotes());
        aiRequest.setJobs(buildJobs(snapshot));
        aiRequest.setCourseSystem(buildCourseSystem(request.getCurriculumId(), curriculum));
        aiRequest.setTagVocabulary(buildTagVocabulary(snapshot));
        return aiRequest;
    }

    /**
     * jobs：外部招聘岗位数据集（数据快照口径）。
     * 聚合快照不含岗位编码/岗位详情/每岗位标签映射：jobId 以岗位名标识、skills 诚实置空（不伪造每岗位映射）；
     * jd 承载快照真实聚合事实（需求数量、同比、期间标准技能需求），支撑 AC-30 依据
     * （对应岗位数量、岗位增长占比、岗位增速、岗位技能匹配缺口）。
     */
    private static List<AdjustmentSuggestionRequest.Job> buildJobs(AdjustmentSnapshot snapshot) {
        String skillSummary = skillDemandSummary(snapshot);
        List<AdjustmentSuggestionRequest.Job> jobs = new ArrayList<AdjustmentSuggestionRequest.Job>();
        for (AdjustmentSnapshot.JobGroup group : snapshot.getJobGroups().getItems()) {
            AdjustmentSuggestionRequest.Job job = new AdjustmentSuggestionRequest.Job();
            job.setJobId(group.getJobName());
            job.setJobName(group.getJobName());
            job.setJd("软数智云企业期间需求数量 " + group.getDemandCount() + "；" + yearOnYearText(group.getYearOnYear())
                    + "。期间标准技能需求（全部岗位口径）：" + skillSummary);
            job.setSkills(new ArrayList<String>());
            jobs.add(job);
        }
        return jobs;
    }

    private static String skillDemandSummary(AdjustmentSnapshot snapshot) {
        StringBuilder sb = new StringBuilder();
        for (AdjustmentSnapshot.SkillDemand demand : snapshot.getSkillDemands().getItems()) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append(demand.getTagName()).append('(').append(demand.getStandardTagId())
                    .append(")×").append(demand.getDemandCount());
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    private static String yearOnYearText(AdjustmentSnapshot.ComparisonValue yearOnYear) {
        if (yearOnYear != null && yearOnYear.getComparisonAvailable() && yearOnYear.getRate() != null) {
            return "同比增幅 " + yearOnYear.getRate();
        }
        return "同比不可比（零基期）";
    }

    /** courseSystem：目标课程体系（学年+版本号）+ 课程/技能点/技能标签（course_db 既有数据）。 */
    private AdjustmentSuggestionRequest.CourseSystem buildCourseSystem(Long curriculumId,
                                                                        Map<String, Object> curriculum) {
        AdjustmentSuggestionRequest.CourseSystem courseSystem = new AdjustmentSuggestionRequest.CourseSystem();
        courseSystem.setCourseSystemId(String.valueOf(curriculum.get("id")));
        courseSystem.setMajorName((String) curriculum.get("major_name"));
        courseSystem.setRemark((String) curriculum.get("remark"));

        List<AdjustmentSuggestionRequest.Course> courses =
                new ArrayList<AdjustmentSuggestionRequest.Course>();
        for (Map<String, Object> courseRow : curriculumMapper.listCoursesByCurriculumId(curriculumId)) {
            long courseId = ((Number) courseRow.get("id")).longValue();
            AdjustmentSuggestionRequest.Course course = new AdjustmentSuggestionRequest.Course();
            course.setCourseId(String.valueOf(courseId));
            course.setCourseCode((String) courseRow.get("course_code"));
            course.setCourseName((String) courseRow.get("course_name"));
            course.setOutline((String) courseRow.get("syllabus"));
            course.setPositioning((String) courseRow.get("objective"));
            course.setModules(buildModules(courseId));

            List<AdjustmentSuggestionRequest.SkillPoint> skillPoints =
                    new ArrayList<AdjustmentSuggestionRequest.SkillPoint>();
            for (Map<String, Object> kpRow : knowledgePointMapper.listKnowledgePointsByCourseId(courseId)) {
                long knowledgePointId = ((Number) kpRow.get("id")).longValue();
                AdjustmentSuggestionRequest.SkillPoint skillPoint =
                        new AdjustmentSuggestionRequest.SkillPoint();
                skillPoint.setSpId(String.valueOf(knowledgePointId));
                skillPoint.setSpCode((String) kpRow.get("skill_point_code"));
                skillPoint.setModuleId(String.valueOf(kpRow.get("module_id")));
                skillPoint.setSpName((String) kpRow.get("name"));
                skillPoint.setGoal((String) kpRow.get("ability_goal"));
                skillPoint.setSkills(tagIdsOf(knowledgePointId));
                skillPoints.add(skillPoint);
            }
            course.setSkillPoints(skillPoints);
            courses.add(course);
        }
        courseSystem.setCourses(courses);
        return courseSystem;
    }

    /** 课程模块清单（changeItems 修改/新增技能点的父引用，plan.md#3.4）。 */
    private List<AdjustmentSuggestionRequest.Module> buildModules(long courseId) {
        List<AdjustmentSuggestionRequest.Module> modules = new ArrayList<AdjustmentSuggestionRequest.Module>();
        for (Map<String, Object> moduleRow : curriculumMapper.listModulesByCourseId(courseId)) {
            AdjustmentSuggestionRequest.Module module = new AdjustmentSuggestionRequest.Module();
            module.setModuleId(String.valueOf(moduleRow.get("id")));
            module.setModuleName((String) moduleRow.get("module_name"));
            modules.add(module);
        }
        return modules;
    }

    /** 期间标准技能需求词表（changeItems 的 tagIds 取值域，plan.md#3.4；取自快照 skillDemands）。 */
    private static List<AdjustmentSuggestionRequest.TagVocabulary> buildTagVocabulary(AdjustmentSnapshot snapshot) {
        List<AdjustmentSuggestionRequest.TagVocabulary> vocabulary =
                new ArrayList<AdjustmentSuggestionRequest.TagVocabulary>();
        for (AdjustmentSnapshot.SkillDemand demand : snapshot.getSkillDemands().getItems()) {
            AdjustmentSuggestionRequest.TagVocabulary entry = new AdjustmentSuggestionRequest.TagVocabulary();
            entry.setTagId(demand.getStandardTagId());
            entry.setTagName(demand.getTagName());
            vocabulary.add(entry);
        }
        return vocabulary;
    }

    /** 技能标签（标准标签 ID 字符串，与快照 standardTagId 同源可匹配；标签名称属数据服务，跨服务无名称接口）。 */
    private List<String> tagIdsOf(long knowledgePointId) {
        List<String> tagIds = new ArrayList<String>();
        for (Map<String, Object> row :
                knowledgePointMapper.findTagIdsByKnowledgePointIds(
                        java.util.Collections.singletonList(knowledgePointId))) {
            tagIds.add(String.valueOf(row.get("standard_tag_id")));
        }
        return tagIds;
    }

    /** 快照来源批次（INV-11 建议可追溯产生依据，逻辑引用 data_db.import_task.id）。 */
    private static Long firstSourceImportId(AdjustmentSnapshot snapshot) {
        List<AdjustmentSnapshot.SourceImportBatch> batches = snapshot.getSourceImportBatches();
        if (batches == null || batches.isEmpty()) {
            return null;
        }
        String taskId = batches.get(0).getTaskId();
        try {
            return Long.valueOf(taskId);
        } catch (NumberFormatException e) {
            throw new IllegalStateException("快照来源批次 ID 非数字（INV-11 溯源字段）：" + taskId, e);
        }
    }

    private static String toJson(AdjustmentSnapshot snapshot) {
        try {
            return OBJECT_MAPPER.writeValueAsString(snapshot);
        } catch (Exception e) {
            throw new IllegalStateException("快照 JSON 序列化失败", e);
        }
    }
}
