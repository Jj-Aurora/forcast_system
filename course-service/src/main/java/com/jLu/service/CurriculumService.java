package com.jLu.service;

// Implements: [REQ-21][AC-27][INV-12] tasks.md T130 — 课程体系/课程/模块维护服务
// spec.md#REQ-21（课程体系含专业名称、学年、版本号、备注；课程含名称、编码、目录、学期、学分、学时、
//   负责人、目标、大纲；课程模块位于课程内，用于分组技能知识点）；
// spec.md#AC-27（必填不完整不得静默保存为正式内容→422）、INV-12（正式课程变更必须经专业负责人审批后生效）。
// 维护→建议→审批链路（db-design.md#ENTITY-19 R-I 裁决、plan.md#3.3 附注）：
//   新建/修改仅生成课程更新建议（PENDING）+变更项，绝不直接写 curriculum/course/course_module 实体表；
//   唯一键重复/重复提交 → 409（uk_curriculum 三元组、uk_course_code，plan.md#3.6）。
// 版本令牌=行内容指纹（自裁，ENTITY-20 无 version 列，support/VersionFingerprint）。
import com.jLu.dto.CourseModuleSaveRequest;
import com.jLu.dto.CourseSaveRequest;
import com.jLu.dto.CourseUpdateSuggestionView;
import com.jLu.dto.CourseView;
import com.jLu.dto.CurriculumSaveRequest;
import com.jLu.dto.CurriculumView;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.support.VersionFingerprint;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 课程体系/课程/模块维护服务（全校课程，教师维护→建议→审批）。 */
@Service
public class CurriculumService {

    /** 时间戳序列化（contracts 口径：ISO 8601，yyyy-MM-dd'T'HH:mm:ss）。 */
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final CurriculumMapper curriculumMapper;
    private final CourseUpdateSuggestionService courseUpdateSuggestionService;

    public CurriculumService(CurriculumMapper curriculumMapper,
                             CourseUpdateSuggestionService courseUpdateSuggestionService) {
        this.curriculumMapper = curriculumMapper;
        this.courseUpdateSuggestionService = courseUpdateSuggestionService;
    }

    /** 已生效课程体系列表（按学年+版本号可选筛选）。 */
    public List<CurriculumView> listCurricula(String academicYear, String versionNo) {
        List<CurriculumView> views = new ArrayList<CurriculumView>();
        for (Map<String, Object> row : curriculumMapper.listCurricula(trimOrNull(academicYear), trimOrNull(versionNo))) {
            views.add(curriculumView(row));
        }
        return views;
    }

    /** 课程体系详情（GET /curricula/{id} 连带课程查询校验用）。 */
    public CurriculumView getCurriculum(Long id) {
        Map<String, Object> row = curriculumMapper.findCurriculumById(id);
        if (row == null) {
            throw new ResourceNotFoundException("课程体系不存在：" + id);
        }
        return curriculumView(row);
    }

    /**
     * 新建课程体系（plan.md#3.3 POST /curricula）=CURRICULUM/INSERT 课程更新建议。
     *
     * @throws BusinessValidationException 必填缺失（422，AC-27 不完整内容不得保存）
     * @throws StateConflictException      唯一组合重复或重复提交（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionView createCurriculum(CurriculumSaveRequest request, Long userId) {
        if (request == null) {
            throw new BusinessValidationException("课程体系资料不可为 null");
        }
        String majorName = requireText(request.getMajorName(), "majorName", "专业名称");
        String academicYear = requireText(request.getAcademicYear(), "academicYear", "学年");
        String versionNo = requireText(request.getVersionNo(), "versionNo", "版本号");
        Map<String, Object> key = new LinkedHashMap<String, Object>();
        key.put("majorName", majorName);
        key.put("academicYear", academicYear);
        key.put("versionNo", versionNo);
        if (curriculumMapper.findCurriculumIdByUnique(majorName, academicYear, versionNo) != null
                || courseUpdateSuggestionService.hasPendingInsertConflict("CURRICULUM", key)) {
            throw new StateConflictException("课程体系已存在（专业名称+学年+版本号唯一）："
                    + majorName + "/" + academicYear + "/" + versionNo);
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>(key);
        payload.put("remark", trimOrNull(request.getRemark()));
        return courseUpdateSuggestionService.recordChange(userId, "INSERT", "CURRICULUM", null, payload);
    }

    /** 课程体系下的课程列表（GET /curricula/{id}/courses）。 */
    public List<CourseView> listCourses(Long curriculumId) {
        getCurriculum(curriculumId);
        List<CourseView> views = new ArrayList<CourseView>();
        for (Map<String, Object> row : curriculumMapper.listCoursesByCurriculumId(curriculumId)) {
            views.add(courseView(row));
        }
        return views;
    }

    /**
     * 新建课程（plan.md#3.3 POST /curricula/{id}/courses）=COURSE/INSERT 课程更新建议。
     *
     * @throws ResourceNotFoundException   课程体系不存在（404）
     * @throws BusinessValidationException 必填缺失（422）
     * @throws StateConflictException      课程编码重复或重复提交（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionView createCourse(Long curriculumId, CourseSaveRequest request, Long userId) {
        getCurriculum(curriculumId);
        Map<String, Object> payload = coursePayload(request);
        // 变更内容含所属体系（T142 审批应用需将 payload 回放为实体写入，course.curriculum_id 非空）
        payload.put("curriculumId", String.valueOf(curriculumId));
        String courseCode = (String) payload.get("courseCode");
        Map<String, Object> key = new LinkedHashMap<String, Object>();
        key.put("courseCode", courseCode);
        if (curriculumMapper.findCourseIdByCode(courseCode) != null
                || courseUpdateSuggestionService.hasPendingInsertConflict("COURSE", key)) {
            throw new StateConflictException("课程编码已存在：" + courseCode);
        }
        return courseUpdateSuggestionService.recordChange(userId, "INSERT", "COURSE", null, payload);
    }

    /** 课程详情（GET /courses/{id}）。 */
    public CourseView getCourse(Long id) {
        Map<String, Object> row = curriculumMapper.findCourseById(id);
        if (row == null) {
            throw new ResourceNotFoundException("课程不存在：" + id);
        }
        return courseView(row);
    }

    /**
     * 修改课程（plan.md#3.3 PUT /courses/{id}：课程资料、版本）=COURSE/UPDATE 课程更新建议。
     *
     * @throws ResourceNotFoundException   课程不存在（404）
     * @throws IllegalArgumentException   版本缺失（400）
     * @throws BusinessValidationException 必填缺失（422）
     * @throws StateConflictException      版本不匹配或课程编码重复（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionView updateCourse(Long id, CourseSaveRequest request, Long userId) {
        Map<String, Object> row = curriculumMapper.findCourseById(id);
        if (row == null) {
            throw new ResourceNotFoundException("课程不存在：" + id);
        }
        if (request == null || request.getVersion() == null || request.getVersion().trim().isEmpty()) {
            throw new IllegalArgumentException("版本必填（plan.md#3.3 课程资料、版本）");
        }
        if (!courseVersion(row).equals(request.getVersion().trim())) {
            throw new StateConflictException("版本不匹配，禁止覆盖他人修改：" + id);
        }
        Map<String, Object> payload = coursePayload(request);
        String courseCode = (String) payload.get("courseCode");
        Long existing = curriculumMapper.findCourseIdByCode(courseCode);
        Map<String, Object> key = new LinkedHashMap<String, Object>();
        key.put("courseCode", courseCode);
        if ((existing != null && existing.longValue() != id.longValue())
                || courseUpdateSuggestionService.hasPendingInsertConflict("COURSE", key)) {
            throw new StateConflictException("课程编码已存在：" + courseCode);
        }
        return courseUpdateSuggestionService.recordChange(userId, "UPDATE", "COURSE", id, payload);
    }

    /**
     * 新建课程模块（plan.md#3.3 POST /courses/{id}/modules）=COURSE_MODULE/INSERT 课程更新建议。
     *
     * @throws ResourceNotFoundException   课程不存在（404）
     * @throws BusinessValidationException 模块名缺失（422）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionView createModule(Long courseId, CourseModuleSaveRequest request, Long userId) {
        if (curriculumMapper.findCourseById(courseId) == null) {
            throw new ResourceNotFoundException("课程不存在：" + courseId);
        }
        if (request == null) {
            throw new BusinessValidationException("课程模块资料不可为 null");
        }
        String moduleName = requireText(request.getModuleName(), "moduleName", "模块名");
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        // 变更内容含所属课程（T142 审批应用需将 payload 回放为实体写入，course_module.course_id 非空）
        payload.put("courseId", String.valueOf(courseId));
        payload.put("moduleName", moduleName);
        payload.put("sortNo", request.getSortNo());
        return courseUpdateSuggestionService.recordChange(userId, "INSERT", "COURSE_MODULE", null, payload);
    }

    // ---------- 校验与派生 ----------

    /** 课程变更内容（ENTITY-20 字段；目标与大纲分列不合并）。 */
    private static Map<String, Object> coursePayload(CourseSaveRequest request) {
        if (request == null) {
            throw new BusinessValidationException("课程资料不可为 null");
        }
        String ownerUserId = trimOrNull(request.getOwnerUserId());
        if (ownerUserId != null) {
            try {
                Long.parseLong(ownerUserId);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("ownerUserId 必须为数字 ID：" + ownerUserId, e);
            }
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("courseName", requireText(request.getCourseName(), "courseName", "课程名称"));
        payload.put("courseCode", requireText(request.getCourseCode(), "courseCode", "课程编码"));
        payload.put("catalog", trimOrNull(request.getCatalog()));
        payload.put("semester", trimOrNull(request.getSemester()));
        payload.put("credit", trimOrNull(request.getCredit()));
        payload.put("hours", request.getHours());
        payload.put("ownerUserId", ownerUserId);
        payload.put("objective", trimOrNull(request.getObjective()));
        payload.put("syllabus", trimOrNull(request.getSyllabus()));
        return payload;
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

    private static CurriculumView curriculumView(Map<String, Object> row) {
        CurriculumView view = new CurriculumView();
        view.setId(stringId(row.get("id")));
        view.setMajorName((String) row.get("major_name"));
        view.setAcademicYear((String) row.get("academic_year"));
        view.setVersionNo((String) row.get("version_no"));
        view.setRemark((String) row.get("remark"));
        view.setCreatedAt(formatTime(row.get("created_at")));
        view.setUpdatedAt(formatTime(row.get("updated_at")));
        return view;
    }

    private static CourseView courseView(Map<String, Object> row) {
        CourseView view = new CourseView();
        view.setId(stringId(row.get("id")));
        view.setCurriculumId(stringId(row.get("curriculum_id")));
        view.setCourseName((String) row.get("course_name"));
        view.setCourseCode((String) row.get("course_code"));
        view.setCatalog((String) row.get("catalog"));
        view.setSemester((String) row.get("semester"));
        view.setCredit(row.get("credit") == null ? null : String.valueOf(row.get("credit")));
        view.setHours(row.get("hours") == null ? null : ((Number) row.get("hours")).intValue());
        view.setOwnerUserId(stringId(row.get("owner_user_id")));
        view.setObjective((String) row.get("objective"));
        view.setSyllabus((String) row.get("syllabus"));
        view.setIsNew(isFlag(row.get("is_new")));
        view.setVersion(courseVersion(row));
        view.setCreatedAt(formatTime(row.get("created_at")));
        view.setUpdatedAt(formatTime(row.get("updated_at")));
        return view;
    }

    /** 课程版本令牌（自裁）：行内容指纹，ENTITY-20 无 version 列且不改表结构。 */
    private static String courseVersion(Map<String, Object> row) {
        return VersionFingerprint.of(
                String.valueOf(row.get("curriculum_id")),
                String.valueOf(row.get("course_name")),
                String.valueOf(row.get("course_code")),
                String.valueOf(row.get("catalog")),
                String.valueOf(row.get("semester")),
                String.valueOf(row.get("credit")),
                String.valueOf(row.get("hours")),
                String.valueOf(row.get("owner_user_id")),
                String.valueOf(row.get("objective")),
                String.valueOf(row.get("syllabus")),
                String.valueOf(row.get("is_new")),
                formatTime(row.get("updated_at")));
    }

    private static String stringId(Object value) {
        return value == null ? null : String.valueOf(((Number) value).longValue());
    }

    /** TINYINT(1) 标记（MySQL 驱动可能回 Boolean 或 Number）。 */
    private static boolean isFlag(Object value) {
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue();
        }
        return value != null && ((Number) value).intValue() == 1;
    }

    private static String formatTime(Object value) {
        return value instanceof LocalDateTime ? DATE_TIME.format((LocalDateTime) value) : null;
    }
}
