package com.jLu.client;

// Implements: [REQ-19][AC-46] tasks.md T122 — plan.md#3.4 课程服务 /internal/tag-merges/{mergeId}（调用方=数据服务）
// 标签合并编排第二步：课程服务按 mergeId 幂等迁移课程关联并返回本步骤结果
// （course-service InternalTagMergeController，契约样例 contracts/internal-tag-merge.sample.json）。
// 失败语义（plan.md#1.5 显式失败）：远程失败抛 DownstreamServiceException/RemoteServiceUnavailableException
// 语义异常，由 TagMergeService 显式记录诊断、合并单转可重试失败，源标签最终提交前保持启用（INV-18）。
// 模仿 client/CourseCoverageClient.java 的 Feign 风格（plan.md#1.7 ADR-04 内部 REST）。
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeStepResult;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "course-service", contextId = "courseTagMergeClient", path = "/internal")
public interface CourseTagMergeClient {

    /** 幂等迁移课程关联（重复调用不重复迁移，幂等键=mergeId）。 */
    @PostMapping("/tag-merges/{mergeId}")
    TagMergeStepResult migrateTagRelations(@PathVariable("mergeId") String mergeId,
                                           @RequestBody TagMergeRequest request);
}
