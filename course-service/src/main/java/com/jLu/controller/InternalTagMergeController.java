package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [AC-46][INV-18] tasks.md T128 — plan.md#3.4 内部 API 课程服务 /internal/tag-merges/{mergeId}
// POST：数据服务调用（标签合并编排），幂等迁移课程关联并返回本步骤结果；/internal/** 不对外路由（plan.md#3.2），
// 只做 HTTP 适配（plan.md#2.4）。错误口径（自裁）：400 参数非法、404 mergeId 缺失或格式非法、
// 409 源标签包含目标标签（合并冲突）；错误体 {"error": msg}。
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeStepResult;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.KnowledgePointTagMigrationService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/internal")
public class InternalTagMergeController {

    private final KnowledgePointTagMigrationService knowledgePointTagMigrationService;

    public InternalTagMergeController(KnowledgePointTagMigrationService knowledgePointTagMigrationService) {
        this.knowledgePointTagMigrationService = knowledgePointTagMigrationService;
    }

    @PostMapping("/tag-merges/{mergeId}")
    public ResponseEntity<?> migrateTagRelations(@PathVariable("mergeId") String mergeId,
                                                 @RequestBody TagMergeRequest request) {
        try {
            TagMergeStepResult result = knowledgePointTagMigrationService.migrate(mergeId, request);
            return ResponseEntity.ok(result);
        } catch (ResourceNotFoundException e) {
            return error(404, e);
        } catch (StateConflictException e) {
            return error(409, e);
        } catch (IllegalArgumentException e) {
            return error(400, e);
        }
    }

    private static ResponseEntity<Map<String, Object>> error(int status, RuntimeException e) {
        // T406-⑧：错误体为 ApiError 契约体（plan.md#3.5/§3.6），禁止 {"error":msg}
        return ResponseEntity.status(status).body(ApiErrors.of(status, e.getMessage()));
    }
}
