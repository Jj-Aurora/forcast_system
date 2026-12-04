package com.jLu.controller;

// Implements: [REQ-27][AC-13] tasks.md T125 — plan.md#3.4 内部 API 课程服务 /internal/course-coverage
// POST /internal/course-coverage：数据服务调用（课程匹配、看板"课程未覆盖标签"），返回指定标准标签
// 覆盖快照与数据充分性；/internal/** 不对外路由（plan.md#3.2），只做内部适配（plan.md#2.4）。
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.dto.CourseCoverageSnapshot;
import com.jLu.service.CourseCoverageService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/internal")
public class InternalCourseCoverageController {

    private final CourseCoverageService courseCoverageService;

    public InternalCourseCoverageController(CourseCoverageService courseCoverageService) {
        this.courseCoverageService = courseCoverageService;
    }

    @PostMapping("/course-coverage")
    public ResponseEntity<?> getCoverage(@RequestBody CourseCoverageRequest request) {
        try {
            CourseCoverageSnapshot snapshot = courseCoverageService.buildSnapshot(request);
            return ResponseEntity.ok(snapshot);
        } catch (IllegalArgumentException e) {
            Map<String, Object> body = new HashMap<String, Object>();
            body.put("error", e.getMessage());
            return ResponseEntity.status(400).body(body);
        }
    }
}
