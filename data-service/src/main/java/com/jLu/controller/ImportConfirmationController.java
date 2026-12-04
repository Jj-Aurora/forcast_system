package com.jLu.controller;

import com.jLu.service.ImportConfirmationService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ImportConfirmationController — 人工确认 API
 * Implements: [REQ-07] [AC-41] — tasks.md T074
 * 完成判据：确认动作内同步完成校验判重（REQ-07 流程）
 * ArchUnit: 通过 ImportConfirmationService 间接访问 Mapper
 */
@RestController
@RequestMapping("/api/v1/import/tasks/{taskId}/confirm")
public class ImportConfirmationController {

    private final ImportConfirmationService confirmationService;

    public ImportConfirmationController(ImportConfirmationService confirmationService) {
        this.confirmationService = confirmationService;
    }

    /**
     * 单条确认正式记录（人工确认选中一条，其余同判重组自动标记为重复）
     * Implements: [REQ-07/AC-41] — 单事务内校验→判重→标记
     */
    @PostMapping("/formal")
    public ResponseEntity<Map<String, Object>> confirmFormal(
            @PathVariable Long taskId,
            @RequestBody Map<String, Long> body,
            @RequestHeader("X-User-Id") Long operatorId) {

        Long recordId = body.get("recordId");
        if (recordId == null) {
            return ResponseEntity.badRequest().body(singleErr("recordId 不可为 null"));
        }
        if (operatorId == null) {
            return ResponseEntity.badRequest().body(singleErr("X-User-Id header 不可为 null"));
        }

        confirmationService.confirmAsFormal(taskId, recordId, operatorId);
        return ResponseEntity.ok(singleOk());
    }

    /**
     * 批量标记重复
     * Implements: [REQ-07] — idx_dedup 命中的重复记录集合
     */
    @PostMapping("/duplicates")
    public ResponseEntity<Map<String, Object>> markDuplicates(
            @PathVariable Long taskId,
            @RequestBody Map<String, Object> body,
            @RequestHeader("X-User-Id") Long operatorId) {

        if (operatorId == null) {
            return ResponseEntity.badRequest().body(singleErr("X-User-Id header 不可为 null"));
        }
        @SuppressWarnings("unchecked")
        List<Long> ids = (List<Long>) body.get("ids");
        if (ids == null || ids.isEmpty()) {
            return ResponseEntity.badRequest().body(singleErr("ids 不可为 null 或空"));
        }

        int updated = confirmationService.markBatchDuplicate(taskId, ids);
        Map<String, Object> resp = singleOk();
        resp.put("updated", updated);
        return ResponseEntity.ok(resp);
    }

    /**
     * 批量标记废弃
     * Implements: [REQ-07]
     */
    @PostMapping("/discarded")
    public ResponseEntity<Map<String, Object>> markDiscarded(
            @PathVariable Long taskId,
            @RequestBody Map<String, Object> body,
            @RequestHeader("X-User-Id") Long operatorId) {

        if (operatorId == null) {
            return ResponseEntity.badRequest().body(singleErr("X-User-Id header 不可为 null"));
        }
        @SuppressWarnings("unchecked")
        List<Long> ids = (List<Long>) body.get("ids");
        if (ids == null || ids.isEmpty()) {
            return ResponseEntity.badRequest().body(singleErr("ids 不可为 null 或空"));
        }

        int updated = confirmationService.markBatchDiscarded(taskId, ids);
        Map<String, Object> resp = singleOk();
        resp.put("updated", updated);
        return ResponseEntity.ok(resp);
    }

    // --- helpers ---
    private Map<String, Object> singleErr(String msg) {
        Map<String, Object> m = new HashMap<>();
        m.put("error", msg);
        return m;
    }

    private Map<String, Object> singleOk() {
        Map<String, Object> m = new HashMap<>();
        m.put("success", true);
        return m;
    }
}
