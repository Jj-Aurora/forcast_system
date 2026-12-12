package com.jLu.service;

// Implements: [REQ-21][AC-27] tasks.md T130 — 课程体系/课程/模块维护服务
// spec.md#REQ-21（课程体系含专业名称、学年、版本号、备注；课程含名称、编码、目录、学期、学分、学时、
//   负责人、目标、大纲；课程模块位于课程内，用于分组技能知识点）；
// spec.md#AC-27（必填不完整不得静默保存为正式内容→422；保存即生效〔2026-12-11 裁决：课程更新免审批〕）。
// 保存即生效：新建/修改直接写 curriculum/course/course_module 正式实体表并即时生效，
//   不再生成课程更新建议（维护→建议→审批链路裁撤）；INSERT 置 is_new=1，UPDATE 不置（AC-34）。
// 唯一键重复 → 409（uk_curriculum 三元组、uk_course_code，plan.md#3.6）。
// 缓存失效时机④（spec.md#术语表-查询结果缓存）：写入成功后失效数据服务查询结果缓存，
//   失效失败只记日志不阻断保存（plan.md#3.4）。
// 版本令牌=行内容指纹（自裁，ENTITY-20 无 version 列，support/VersionFingerprint）。
import com.jLu.client.CacheInvalidateClient;
import com.jLu.dto.CourseModuleSaveRequest;
import com.jLu.dto.CourseModuleView;
import com.jLu.dto.CourseSaveRequest;
import com.jLu.dto.CourseView;
import com.jLu.dto.CurriculumSaveRequest;
import com.jLu.dto.CurriculumView;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.support.VersionFingerprint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 课程体系/课程/模块维护服务（全校课程，教师维护，保存即生效）。 */
@Service
public class CurriculumService {

    /** 时间戳序列化（contracts 口径：ISO 8601，yyyy-MM-dd'T'HH:mm:ss）。 */
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private static final Logger log = LoggerFactory.getLogger(CurriculumService.class);

    private final CurriculumMapper curriculumMapper;
    private final CacheInvalidateClient cacheInvalidateClient;

    public CurriculumService(CurriculumMapper curriculumMapper,
                             CacheInvalidateClient cacheInvalidateClient) {
        this.curriculumMapper = curriculumMapper;
        this.cacheInvalidateClient = cacheInvalidateClient;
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
     * 新建课程体系（plan.md#3.3 POST /curricula）保存即生效，直接落 curriculum 正式表。
     *
     * @param request 课程体系资料（专业名称、学年、版本号、备注）
     * @param userId  创建人 ID
     * @return 落库后的课程体系实体视图
     * @throws BusinessValidationException 必填缺失（422，AC-27 不完整内容不得保存）
     * @throws StateConflictException      唯一组合重复（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public CurriculumView createCurriculum(CurriculumSaveRequest request, Long userId) {
        if (request == null) {
            throw new BusinessValidationException("课程体系资料不可为 null");
        }
        String majorName = requireText(request.getMajorName(), "majorName", "专业名称");
        String academicYear = requireText(request.getAcademicYear(), "academicYear", "学年");
        String versionNo = requireText(request.getVersionNo(), "versionNo", "版本号");
        if (curriculumMapper.findCurriculumIdByUnique(majorName, academicYear, versionNo) != null) {
            throw new StateConflictException("课程体系已存在（专业名称+学年+版本号唯一）："
                    + majorName + "/" + academicYear + "/" + versionNo);
        }
        curriculumMapper.insertCurriculum(majorName, academicYear, versionNo,
                trimOrNull(request.getRemark()), userId);
        long id = curriculumMapper.selectLastInsertId();
        invalidateQueryResultCache("新建课程体系生效（id=" + id + "）");
        return getCurriculum(id);
    }

    /**
     * 删除课程体系（plan.md#3.3 DELETE /curricula/{id}，AC-52）软删除：置 status=DELETED，
     * 数据保留可追溯（AGENTS.md 禁止物理删除）；仅限体系下无课程；已删除行占用 uk 组合，
     * 同组合重建显式 409 不静默复活（对齐标准技能标签停用口径）。
     *
     * @param id 课程体系 ID
     * @throws ResourceNotFoundException 课程体系不存在或已删除（404）
     * @throws StateConflictException      体系下仍有课程（409，显式拒绝不静默删除课程内容）
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteCurriculum(Long id) {
        Map<String, Object> row = curriculumMapper.findCurriculumById(id);
        if (row == null) {
            throw new ResourceNotFoundException("课程体系不存在：" + id);
        }
        if (!curriculumMapper.listCoursesByCurriculumId(id).isEmpty()) {
            throw new StateConflictException("课程体系下仍有课程，禁止删除（请先处理课程）：" + id);
        }
        curriculumMapper.softDeleteCurriculum(id);
        invalidateQueryResultCache("删除课程体系生效（id=" + id + "）");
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
     * 新建课程（plan.md#3.3 POST /curricula/{id}/courses）保存即生效，直接落 course 正式表（is_new=1）。
     *
     * @param curriculumId 所属课程体系 ID
     * @param request      课程资料
     * @param userId       创建人 ID
     * @return 落库后的课程实体视图
     * @throws ResourceNotFoundException   课程体系不存在（404）
     * @throws BusinessValidationException 必填缺失（422）
     * @throws StateConflictException      课程编码重复（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseView createCourse(Long curriculumId, CourseSaveRequest request, Long userId) {
        getCurriculum(curriculumId);
        Map<String, Object> payload = coursePayload(request);
        String courseCode = (String) payload.get("courseCode");
        if (curriculumMapper.findCourseIdByCode(courseCode) != null) {
            throw new StateConflictException("课程编码已存在：" + courseCode);
        }
        curriculumMapper.insertCourse(curriculumId,
                (String) payload.get("courseName"), courseCode,
                (String) payload.get("catalog"), (String) payload.get("semester"),
                (String) payload.get("credit"), (Integer) payload.get("hours"),
                longOrNull((String) payload.get("ownerUserId")),
                (String) payload.get("objective"), (String) payload.get("syllabus"), true);
        long id = curriculumMapper.selectLastInsertId();
        invalidateQueryResultCache("新建课程生效（id=" + id + "）");
        return getCourse(id);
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
     * 课程内模块列表（GET /courses/{id}/modules，课程详情「课程模块」区）。
     *
     * @param courseId 课程 ID
     * @return 模块视图列表（按落库顺序）
     * @throws ResourceNotFoundException 课程不存在（404）
     */
    public List<CourseModuleView> listModules(Long courseId) {
        if (curriculumMapper.findCourseById(courseId) == null) {
            throw new ResourceNotFoundException("课程不存在：" + courseId);
        }
        List<CourseModuleView> views = new ArrayList<CourseModuleView>();
        for (Map<String, Object> row : curriculumMapper.listModulesByCourseId(courseId)) {
            views.add(courseModuleView(row));
        }
        return views;
    }

    /**
     * 修改课程（plan.md#3.3 PUT /courses/{id}：课程资料、版本）保存即生效，直接改 course 正式表（不置 is_new）。
     *
     * @param id      课程 ID
     * @param request 课程资料（含版本令牌）
     * @param userId  修改人 ID
     * @return 更新后的课程实体视图
     * @throws ResourceNotFoundException   课程不存在（404）
     * @throws IllegalArgumentException   版本缺失（400）
     * @throws BusinessValidationException 必填缺失（422）
     * @throws StateConflictException      版本不匹配或课程编码重复（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseView updateCourse(Long id, CourseSaveRequest request, Long userId) {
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
        if (existing != null && existing.longValue() != id.longValue()) {
            throw new StateConflictException("课程编码已存在：" + courseCode);
        }
        curriculumMapper.updateCourseFormal(id,
                (String) payload.get("courseName"), courseCode,
                (String) payload.get("catalog"), (String) payload.get("semester"),
                (String) payload.get("credit"), (Integer) payload.get("hours"),
                longOrNull((String) payload.get("ownerUserId")),
                (String) payload.get("objective"), (String) payload.get("syllabus"));
        invalidateQueryResultCache("修改课程生效（id=" + id + "）");
        return getCourse(id);
    }

    /**
     * 新建课程模块（plan.md#3.3 POST /courses/{id}/modules）保存即生效，直接落 course_module 正式表（is_new=1）。
     *
     * @param courseId 所属课程 ID
     * @param request  模块资料（模块名、排序号）
     * @param userId   创建人 ID
     * @return 落库后的课程模块实体视图
     * @throws ResourceNotFoundException   课程不存在（404）
     * @throws BusinessValidationException 模块名缺失（422）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourseModuleView createModule(Long courseId, CourseModuleSaveRequest request, Long userId) {
        if (curriculumMapper.findCourseById(courseId) == null) {
            throw new ResourceNotFoundException("课程不存在：" + courseId);
        }
        if (request == null) {
            throw new BusinessValidationException("课程模块资料不可为 null");
        }
        String moduleName = requireText(request.getModuleName(), "moduleName", "模块名");
        curriculumMapper.insertCourseModule(courseId, moduleName, request.getSortNo(), true);
        long id = curriculumMapper.selectLastInsertId();
        invalidateQueryResultCache("新建课程模块生效（id=" + id + "）");
        return courseModuleView(curriculumMapper.findCourseModuleById(id));
    }

    // ---------- 校验与派生 ----------

    /** 调用数据服务失效看板/查询结果缓存（plan.md#3.4）；失败只记日志不阻断保存，下次查询回源。 */
    private void invalidateQueryResultCache(String reason) {
        try {
            cacheInvalidateClient.invalidate();
        } catch (RuntimeException e) {
            log.warn("查询结果缓存失效调用失败（data-service POST /internal/cache/invalidate，{}），下次查询回源：原因：{}",
                    reason, e.getMessage(), e);
        }
    }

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

    private static Long longOrNull(String value) {
        return value == null ? null : Long.valueOf(value.trim());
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

    private static CourseModuleView courseModuleView(Map<String, Object> row) {
        CourseModuleView view = new CourseModuleView();
        view.setId(stringId(row.get("id")));
        view.setCourseId(stringId(row.get("course_id")));
        view.setModuleName((String) row.get("module_name"));
        view.setSortNo(row.get("sort_no") == null ? null : ((Number) row.get("sort_no")).intValue());
        view.setIsNew(isFlag(row.get("is_new")));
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
