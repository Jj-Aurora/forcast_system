package com.jLu.mapper;

// Implements: [REQ-21][AC-27] tasks.md T130 — 课程体系/课程/模块只读查询（course_db）
// db-design.md#ENTITY-19/20/21；基础维护端点不写实体表（维护→建议→审批链路，plan.md#3.3 附注）。
// 动态 SQL 一律走 MyBatis XML（同包 CurriculumMapper.xml）。
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 课程结构只读查询（curriculum/course/course_module）。 */
@Mapper
public interface CurriculumMapper {

    /** 已生效课程体系列表（按学年+版本号可选筛选，db-design.md#ENTITY-19 筛选查询）。 */
    List<Map<String, Object>> listCurricula(@Param("academicYear") String academicYear,
                                            @Param("versionNo") String versionNo);

    /** 课程体系详情，无则 null。 */
    Map<String, Object> findCurriculumById(@Param("id") Long id);

    /** 唯一组合（专业名称+学年+版本号）定位（uk_curriculum），无则 null。 */
    Long findCurriculumIdByUnique(@Param("majorName") String majorName,
                                 @Param("academicYear") String academicYear,
                                 @Param("versionNo") String versionNo);

    /** 课程体系下的课程列表。 */
    List<Map<String, Object>> listCoursesByCurriculumId(@Param("curriculumId") Long curriculumId);

    /** 课程详情，无则 null。 */
    Map<String, Object> findCourseById(@Param("id") Long id);

    /** 课程编码定位（uk_course_code），无则 null。 */
    Long findCourseIdByCode(@Param("courseCode") String courseCode);

    /** 课程模块详情（技能知识点所属模块校验用），无则 null。 */
    Map<String, Object> findCourseModuleById(@Param("id") Long id);
}
