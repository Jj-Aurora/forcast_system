package com.jLu.controller;

// Implements: [REQ-24][AC-30] tasks.md T138 — POST /api/v1/adjustments/suggestions/generation 测试（POJO Controller）
// plan.md#3.3：课程服务基于数据快照生成建议，202 AI 任务（403、404、409、422、503）；对外路由套 /api/v1 既有约定。
// 角色门（spec.md 用户与角色、INV-15/16）：生成=教师发起（REQ-24 触发条件），本组生成端点允许
//   TEACHER/PROGRAM_DIRECTOR（自裁）；未登录 401、SYSTEM_ADMIN→403（AC-04 系统管理员不提供业务能力）、
//   审计员只读→403；错误体 ApiError 契约体（T406-⑧）。
// Controller 范式：POJO 直接 new Controller 测试（Mockito mock Service，不开 Spring）。
import com.jLu.dto.SuggestionGenerationRequest;
import com.jLu.dto.SuggestionGenerationView;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.service.SuggestionGenerationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdjustmentControllerTest {

    private SuggestionGenerationService service;
    private AdjustmentController controller;

    @BeforeEach
    void setup() {
        service = mock(SuggestionGenerationService.class);
        controller = new AdjustmentController(service);
        SuggestionGenerationView view = new SuggestionGenerationView();
        view.setBatchId("1");
        view.setBatchCode("MSB-1");
        view.setTaskStatus("SUCCEEDED");
        view.setSuggestionCount(10);
        when(service.generate(any(SuggestionGenerationRequest.class), eq(66L))).thenReturn(view);
    }

    private static SuggestionGenerationRequest request() {
        SuggestionGenerationRequest request = new SuggestionGenerationRequest();
        request.setCurriculumId(1L);
        request.setImportId(12L);
        request.setAnalysisPeriod("2026 Q1-Q2");
        request.setRecommendedTypes(Arrays.asList("专业方向", "课程内容"));
        request.setNotes("重点关注大模型应用方向");
        return request;
    }

    // ================= 202 异步受理（plan.md#3.3） =================

    @Test
    @DisplayName("[REQ-24][AC-30] TEACHER/PROGRAM_DIRECTOR 发起生成 → 202 AI 任务")
    void generate_shouldReturn202_forTeacherAndProgramDirector() {
        ResponseEntity<?> teacher = controller.generate(request(), 66L, "TEACHER");
        ResponseEntity<?> director = controller.generate(request(), 66L, "PROGRAM_DIRECTOR");

        assertThat(teacher.getStatusCodeValue()).isEqualTo(202);
        assertThat(((SuggestionGenerationView) teacher.getBody()).getBatchCode()).isEqualTo("MSB-1");
        assertThat(director.getStatusCodeValue()).isEqualTo(202);
    }

    // ================= 角色门（INV-15/16、AC-04） =================

    @Test
    @DisplayName("[REQ-24] 未登录 → 401；SYSTEM_ADMIN/审计员/其他角色 → 403，错误体 {\"error\":msg}")
    void generate_shouldEnforceRoleGates() {
        ResponseEntity<?> unauthenticated = controller.generate(request(), null, "TEACHER");
        assertThat(unauthenticated.getStatusCodeValue()).isEqualTo(401);
        assertThat(errorOf(unauthenticated)).isNotEmpty();

        assertThat(controller.generate(request(), 66L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.generate(request(), 66L, "AUDITOR").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.generate(request(), 66L, null).getStatusCodeValue()).isEqualTo(403);
        assertThat(errorOf(controller.generate(request(), 66L, "SYSTEM_ADMIN")))
                .contains("系统管理员");
    }

    // ================= 失败显式映射（plan.md#3.6 错误体 ApiError 契约体（T406-⑧）） =================

    @Test
    @DisplayName("[REQ-24] 服务失败显式映射：400 参数非法 / 404 体系不存在 / 422 生成校验失败 / 503 远程不可用")
    void generate_shouldMapFailuresExplicitly() {
        when(service.generate(any(SuggestionGenerationRequest.class), eq(66L)))
                .thenThrow(new IllegalArgumentException("分析依据周期非法"));
        assertThat(controller.generate(request(), 66L, "TEACHER").getStatusCodeValue()).isEqualTo(400);

        when(service.generate(any(SuggestionGenerationRequest.class), eq(66L)))
                .thenThrow(new ResourceNotFoundException("目标课程体系不存在"));
        assertThat(controller.generate(request(), 66L, "TEACHER").getStatusCodeValue()).isEqualTo(404);

        when(service.generate(any(SuggestionGenerationRequest.class), eq(66L)))
                .thenThrow(new BusinessValidationException("数据不足，无法生成完整建议"));
        ResponseEntity<?> insufficient = controller.generate(request(), 66L, "TEACHER");
        assertThat(insufficient.getStatusCodeValue()).isEqualTo(422);
        assertThat(errorOf(insufficient)).contains("数据不足");

        when(service.generate(any(SuggestionGenerationRequest.class), eq(66L)))
                .thenThrow(new RemoteServiceUnavailableException("data-service", "数据快照服务不可用"));
        ResponseEntity<?> unavailable = controller.generate(request(), 66L, "TEACHER");
        assertThat(unavailable.getStatusCodeValue()).isEqualTo(503);
        assertThat(errorOf(unavailable)).contains("数据快照");
    }

    @SuppressWarnings("unchecked")
    private static String errorOf(ResponseEntity<?> response) {
        Object body = response.getBody();
        return String.valueOf(((Map<String, Object>) body).get("message")); // T406-⑧ ApiError 契约体
    }
}
