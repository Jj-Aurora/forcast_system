package com.jLu.service;

// Implements: [REQ-21][AC-52] tasks.md T513 — 课程体系删除服务测试（软删除，红→绿 TDD）
// spec.md#AC-52（Given 教师在课程维护页选中一个课程体系 / When 教师删除该课程体系 /
//   Then 课程体系标记为已删除并从筛选列表与详情中移除，数据保留可追溯（软删除，禁止物理删除）；
//   体系下仍有课程时显式拒绝删除并提示，不静默删除课程内容；非教师角色访问被拒绝）。
// db-design.md#ENTITY-19：status（ACTIVE=已生效，DELETED=已删除），删除仅置状态不物理删行（AGENTS.md 禁止物理删除）。
// plan.md#3.3 DELETE /curricula/{id}：教师角色，仅限无课程体系，404/409 显式。
// 纯 Mockito 单测（不启 Spring、不连 course_db，规避真库清表风险）；角色门在 Controller 层。
import com.jLu.client.CacheInvalidateClient;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.CurriculumMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CurriculumServiceTest {

    private CurriculumMapper curriculumMapper;
    private CacheInvalidateClient cacheInvalidateClient;
    private CurriculumService curriculumService;

    @BeforeEach
    void setUp() {
        curriculumMapper = mock(CurriculumMapper.class);
        cacheInvalidateClient = mock(CacheInvalidateClient.class);
        curriculumService = new CurriculumService(curriculumMapper, cacheInvalidateClient);
    }

    private static Map<String, Object> activeCurriculumRow() {
        Map<String, Object> row = new HashMap<String, Object>();
        row.put("id", 27L);
        row.put("major_name", "软件工程");
        row.put("academic_year", "2026-2027");
        row.put("version_no", "V1.0");
        row.put("remark", "联调测试课程体系");
        row.put("status", "ACTIVE");
        return row;
    }

    /** AC-52 教师删除无课程的课程体系 → 软删除置已删除并失效查询缓存，数据保留可追溯。 */
    @Test
    @DisplayName("AC-52 删除无课程体系：软删除置已删除并失效查询缓存（数据保留，禁止物理删除）")
    void deleteCurriculum_withoutCourses_softDeletesAndInvalidatesCache() {
        when(curriculumMapper.findCurriculumById(27L)).thenReturn(activeCurriculumRow());
        when(curriculumMapper.listCoursesByCurriculumId(27L)).thenReturn(Collections.<Map<String, Object>>emptyList());

        assertThatCode(() -> curriculumService.deleteCurriculum(27L)).doesNotThrowAnyException();

        verify(curriculumMapper, times(1)).softDeleteCurriculum(27L);
        verify(cacheInvalidateClient, times(1)).invalidate();
    }

    /** AC-52 课程体系不存在（或已删除）→ 404 显式，不静默成功。 */
    @Test
    @DisplayName("AC-52 删除不存在/已删除的课程体系：404 显式失败不静默")
    void deleteCurriculum_notFound_throws404() {
        when(curriculumMapper.findCurriculumById(27L)).thenReturn(null);

        assertThatThrownBy(() -> curriculumService.deleteCurriculum(27L))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(curriculumMapper, never()).softDeleteCurriculum(anyLong());
        verify(cacheInvalidateClient, never()).invalidate();
    }

    /** AC-52 体系下仍有课程 → 显式拒绝删除并提示，不静默删除课程内容。 */
    @Test
    @DisplayName("AC-52 删除仍含课程的课程体系：显式 409 拒绝，不静默删除课程内容")
    void deleteCurriculum_withCourses_rejected409() {
        when(curriculumMapper.findCurriculumById(27L)).thenReturn(activeCurriculumRow());
        Map<String, Object> courseRow = new HashMap<String, Object>();
        courseRow.put("id", 14L);
        when(curriculumMapper.listCoursesByCurriculumId(27L))
                .thenReturn(Collections.singletonList(courseRow));

        assertThatThrownBy(() -> curriculumService.deleteCurriculum(27L))
                .isInstanceOf(StateConflictException.class);

        verify(curriculumMapper, never()).softDeleteCurriculum(anyLong());
        verify(cacheInvalidateClient, never()).invalidate();
    }
}
