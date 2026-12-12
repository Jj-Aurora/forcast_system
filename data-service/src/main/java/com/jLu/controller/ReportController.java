package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-09][AC-11] tasks.md T118 — 报告生成 API（plan.md#3.3 POST /reports）
// 请求：filter（AnalysisFilter 组合收窄条件）、format=docx/pdf；响应：文档字节流（文件流）。
// 路由对齐 plan.md#3.3 路由骨架 + 项目 /api/v1 约定（同 DashboardController/AnalysisQueryController）。
// 权限（spec.md 用户与角色 + REQ-09）：报告编制=数据分析员职责；越权导出服务端 403（AC-03）；
// 未登录 401（INV-05）；SYSTEM_ADMIN 数据范围=系统配置数据 → 403（INV-15/16）。
// 失败显式（REQ-09/REQ-30）：渲染/数据源失败 500、下游失败 502，{"error":...}，导出失败不得报告成功。
import com.jLu.dto.ReportGenerateRequest;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.service.ReportService;
import com.jLu.service.support.ReportExporter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @PostMapping
    public ResponseEntity<?> generate(@RequestBody(required = false) ReportGenerateRequest request,
                                      @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                      @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        if (request == null) {
            return error(400, "请求体不能为空（format 与 filter，plan.md#3.3）");
        }
        String format = request.getFormat();
        if (!ReportExporter.FORMAT_DOCX.equals(format) && !ReportExporter.FORMAT_PDF.equals(format)) {
            return error(400, "format 仅支持 docx/pdf：" + format);
        }
        try {
            ReportExporter.Document document = reportService.generate(request.getFilter(), format);
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(document.getContentType()))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + document.getFileName() + "\"")
                    .body(document.getContent());
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (DownstreamServiceException e) {
            return error(502, e.getMessage());
        } catch (RuntimeException e) {
            // 渲染/数据源失败显式报错，不产出"成功的不完整产物"（REQ-09/REQ-30）
            return error(500, "报告导出失败：" + e.getMessage());
        }
    }

    private ResponseEntity<?> authorize(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasAnyRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        // 报告编制=数据分析员职责（spec.md 用户与角色，AC-03 越权导出服务端 403）
        if (!hasAnyRole(userRoles, "DATA_ANALYST")) {
            return error(403, hasAnyRole(userRoles, "SYSTEM_ADMIN")
                    ? "越权编制报告：系统管理员数据范围为系统配置数据（INV-15/16）"
                    : "越权编制报告：报告编制为数据分析员职责（spec.md 用户与角色，AC-03）");
        }
        return null;
    }

    private static boolean hasAnyRole(String userRoles, String... roles) {
        if (userRoles == null) {
            return false;
        }
        for (String candidate : userRoles.split(",")) {
            String trimmed = candidate.trim();
            for (String role : roles) {
                if (role.equals(trimmed)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ResponseEntity<?> error(int status, String message) {
        Map<String, Object> body = new HashMap<String, Object>();
        body.putAll(ApiErrors.of(status, message == null ? "" : message)); // T406-⑧ ApiError 契约体
        return ResponseEntity.status(status).body(body);
    }
}
