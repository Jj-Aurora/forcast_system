package com.jLu.client;

// Implements: [REQ-27][AC-13] tasks.md T104 — plan.md#3.4 课程服务 /internal/course-coverage（调用方=数据服务）
// plan.md#1.7 ADR-04 内部 REST（OpenFeign + Nacos 服务发现，固定超时见 application.yml feign.client.config.courseCoverageClient）。
// 失败策略（plan.md#1.5 显式失败）：远程失败由调用方保留服务、请求 ID、超时/响应摘要并显式 503，不以 0 冒充。
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.dto.CourseCoverageSnapshot;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "course-service", contextId = "courseCoverageClient", path = "/internal")
public interface CourseCoverageClient {

    /** 课程覆盖快照：指定标准标签 → 被课程技能知识点关联的标签 ID + 数据充分性。 */
    @PostMapping("/course-coverage")
    CourseCoverageSnapshot getCoverage(@RequestBody CourseCoverageRequest request);
}
