package com.jLu.mapper;

// Implements: [REQ-21][AC-27] tasks.md T130 — 课程体系/课程/模块查询与写入（course_db）
// db-design.md#ENTITY-19/20/21；保存即生效〔2026-12-11 裁决：课程更新免审批〕：
//   维护服务新建/修改直接调用写入方法落实体行（INSERT 置 is_new=1，UPDATE 不置）。
// 动态 SQL 一律走 MyBatis XML（同包 CurriculumMapper.xml）。
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/** 课程结构查询与写入（curriculum/course/course_module）。 */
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

    /** 课程模块列表（AI 建议变更明细的父引用清单，plan.md#3.4）。 */
    List<Map<String, Object>> listModulesByCourseId(@Param("courseId") Long courseId);

    // ---- 保存即生效正式写入（AC-27/AC-34，db-design.md#ENTITY-19/20/21） ----

    /** 同连接最近一次插入自增 ID（insertCurriculum/insertCourse/insertCourseModule 后取新行 ID）。 */
    @Select("SELECT LAST_INSERT_ID()")
    long selectLastInsertId();

    /** 落课程体系实体行（curriculum 无 is_new 列）。 */
    @Insert("INSERT INTO curriculum (major_name, academic_year, version_no, remark, created_by)"
            + " VALUES (#{majorName}, #{academicYear}, #{versionNo}, #{remark}, #{createdBy})")
    int insertCurriculum(@Param("majorName") String majorName, @Param("academicYear") String academicYear,
                         @Param("versionNo") String versionNo, @Param("remark") String remark,
                         @Param("createdBy") Long createdBy);

    /** 修改课程体系既有行。 */
    @Update("UPDATE curriculum SET major_name = #{majorName}, academic_year = #{academicYear},"
            + " version_no = #{versionNo}, remark = #{remark} WHERE id = #{id}")
    int updateCurriculum(@Param("id") long id, @Param("majorName") String majorName,
                         @Param("academicYear") String academicYear, @Param("versionNo") String versionNo,
                         @Param("remark") String remark);

    /** 软删除课程体系（AC-52）：置 status=DELETED，保留数据行可追溯，禁止物理删除。 */
    @Update("UPDATE curriculum SET status = 'DELETED' WHERE id = #{id} AND status = 'ACTIVE'")
    int softDeleteCurriculum(@Param("id") long id);

    /** 落课程实体行（AC-34 新增标记 is_new）。 */
    @Insert("INSERT INTO course (curriculum_id, course_name, course_code, catalog, semester, credit, hours,"
            + " owner_user_id, objective, syllabus, is_new)"
            + " VALUES (#{curriculumId}, #{courseName}, #{courseCode}, #{catalog}, #{semester}, #{credit},"
            + " #{hours}, #{ownerUserId}, #{objective}, #{syllabus}, #{isNew})")
    int insertCourse(@Param("curriculumId") Long curriculumId, @Param("courseName") String courseName,
                     @Param("courseCode") String courseCode, @Param("catalog") String catalog,
                     @Param("semester") String semester, @Param("credit") String credit,
                     @Param("hours") Integer hours, @Param("ownerUserId") Long ownerUserId,
                     @Param("objective") String objective, @Param("syllabus") String syllabus,
                     @Param("isNew") boolean isNew);

    /** 修改课程既有行（AC-34 既有内容不置 is_new，不显示"已更新"）。 */
    @Update("UPDATE course SET course_name = #{courseName}, course_code = #{courseCode}, catalog = #{catalog},"
            + " semester = #{semester}, credit = #{credit}, hours = #{hours}, owner_user_id = #{ownerUserId},"
            + " objective = #{objective}, syllabus = #{syllabus} WHERE id = #{id}")
    int updateCourseFormal(@Param("id") long id, @Param("courseName") String courseName,
                           @Param("courseCode") String courseCode, @Param("catalog") String catalog,
                           @Param("semester") String semester, @Param("credit") String credit,
                           @Param("hours") Integer hours, @Param("ownerUserId") Long ownerUserId,
                           @Param("objective") String objective, @Param("syllabus") String syllabus);

    /** 落课程模块实体行（AC-34 新增标记 is_new）。 */
    @Insert("INSERT INTO course_module (course_id, module_name, sort_no, is_new)"
            + " VALUES (#{courseId}, #{moduleName}, #{sortNo}, #{isNew})")
    int insertCourseModule(@Param("courseId") Long courseId, @Param("moduleName") String moduleName,
                           @Param("sortNo") Integer sortNo, @Param("isNew") boolean isNew);

    /** 修改课程模块既有行（AC-34 既有内容不置 is_new）。 */
    @Update("UPDATE course_module SET module_name = #{moduleName}, sort_no = #{sortNo} WHERE id = #{id}")
    int updateCourseModuleFormal(@Param("id") long id, @Param("moduleName") String moduleName,
                                 @Param("sortNo") Integer sortNo);
}
