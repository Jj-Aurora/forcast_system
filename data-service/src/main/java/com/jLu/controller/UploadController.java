package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-04][AC-05][AC-47] tasks.md T064 — plan.md#3.3 上传 API（四端点）
// 路由前缀对齐 plan.md#3.3 路由骨架 + 项目 /api/v1 约定；状态码矩阵见 plan.md#3.3/§3.6
// 角色门（2026-12-01 用户裁决）：导入链仅数据分析员（plan.md#3.5 Role=DATA_ANALYST），未登录 401、越权 403
import com.jLu.dto.ImportTaskView;
import com.jLu.dto.ImportUploadSessionView;
import com.jLu.dto.UploadSessionCreateRequest;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.UploadService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/imports")
public class UploadController {

    /** 角色编码取 plan.md#3.5 Role 词表（2026-12-01 用户裁决：导入链仅数据分析员） */
    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final UploadService uploadService;

    public UploadController(UploadService uploadService) {
        this.uploadService = uploadService;
    }

    @PostMapping("/upload-sessions")
    public ResponseEntity<?> createSession(@RequestBody UploadSessionCreateRequest request,
                                           @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                           @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return handle(() -> uploadService.createSession(
                request.getFileName(), request.getFileSize(), request.getContentType(),
                request.getTotalChunks(), userId));
    }

    @PutMapping("/upload-sessions/{uploadId}/chunks/{chunkIndex}")
    public ResponseEntity<?> putChunk(@PathVariable("uploadId") String uploadId,
                                      @PathVariable("chunkIndex") int chunkIndex,
                                      @RequestHeader(value = "X-Chunk-Checksum", required = false) String checksum,
                                      @RequestHeader(value = "Content-Type", required = false) String contentType,
                                      @RequestBody byte[] content,
                                      @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                      @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return handle(() -> uploadService.receiveChunk(uploadId, chunkIndex, checksum, contentType,
                new ByteArrayInputStream(content == null ? new byte[0] : content)));
    }

    @GetMapping("/upload-sessions/{uploadId}")
    public ResponseEntity<?> getSession(@PathVariable("uploadId") String uploadId,
                                        @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                        @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return handle(() -> uploadService.getSession(uploadId));
    }

    @PostMapping("/upload-sessions/{uploadId}/completion")
    public ResponseEntity<?> complete(@PathVariable("uploadId") String uploadId,
                                      @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                      @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return handle(() -> uploadService.complete(uploadId));
    }

    /** 统一异常→状态码翻译（plan.md#3.6）：400/404/409/413/415/422 */
    private ResponseEntity<?> handle(ServiceCall action) {
        try {
            return ResponseEntity.ok(action.call());
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (MaxUploadSizeExceededException e) {
            return error(413, e.getMessage());
        } catch (HttpMediaTypeNotSupportedException e) {
            return error(415, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        }
    }

    /** 端点业务调用（HttpMediaTypeNotSupportedException 为受检异常，需显式声明） */
    private interface ServiceCall {
        Object call() throws HttpMediaTypeNotSupportedException;
    }

    private ResponseEntity<?> authorize(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (!hasRole(userRoles, ROLE_DATA_ANALYST)) {
            return error(403, "越权访问导入链路：仅数据分析员（INV-15/16，2026-12-01 用户裁决）");
        }
        return null;
    }

    private static boolean hasRole(String userRoles, String role) {
        if (userRoles == null) {
            return false;
        }
        for (String candidate : userRoles.split(",")) {
            if (role.equals(candidate.trim())) {
                return true;
            }
        }
        return false;
    }

    private static ResponseEntity<?> error(int status, String message) {
        Map<String, Object> body = new HashMap<>();
        body.putAll(ApiErrors.of(status, message == null ? "" : message)); // T406-⑧ ApiError 契约体
        return ResponseEntity.status(status).body(body);
    }
}
