package com.jLu.controller;

// Implements: [REQ-04][AC-05][AC-47][AC-48] tasks.md T063 — 分片上传 API 契约测试
// plan.md#3.3：POST /imports/upload-sessions、GET /imports/upload-sessions/{uploadId}、
// PUT /imports/upload-sessions/{uploadId}/chunks/{chunkIndex}、POST /imports/upload-sessions/{uploadId}/completion
// 状态码矩阵逐一断言（400/401/403/404/409/413/415/422）；样例契约 contracts/import-upload-session.sample.json
// 角色门口径（2026-12-01 用户裁决）：仅数据分析员（plan.md#3.5 Role 词表 DATA_ANALYST），未登录 401、其余角色 403
import com.jLu.config.ImportProperties;
import com.jLu.config.LocalFileStorage;
import com.jLu.dto.ImportTaskView;
import com.jLu.dto.ImportUploadSessionView;
import com.jLu.dto.UploadSessionCreateRequest;
import com.jLu.entity.UploadChunk;
import com.jLu.entity.UploadSession;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.UploadMapper;
import com.jLu.service.UploadService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UploadControllerTest {

    private static final String UPLOAD_ID = "UP000000000000000001";
    private static final String OCTET_STREAM = "application/octet-stream";
    private static final String ANALYST = "DATA_ANALYST";
    private static final String ADMIN = "SYSTEM_ADMIN";

    @TempDir
    Path tempDir;

    private UploadMapper uploadMapper;
    private ImportTaskMapper importTaskMapper;
    private UploadService uploadService;
    private UploadController controller;

    @BeforeEach
    void setUp() {
        uploadMapper = mock(UploadMapper.class);
        importTaskMapper = mock(ImportTaskMapper.class);
        ImportProperties props = new ImportProperties();
        props.setStorageDir(tempDir.toString());
        props.setMaxFileSize(DataSize.ofMegabytes(1));
        props.setChunkSize(DataSize.ofKilobytes(1));   // 1KB 分片，便于 422/413 用例
        props.setLargeFileThreshold(DataSize.ofMegabytes(500));
        LocalFileStorage fileStorage = new LocalFileStorage(props);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-01T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        uploadService = new UploadService(
                uploadMapper, importTaskMapper, fileStorage, props, fixedClock);
        controller = new UploadController(uploadService);
    }

    // ================= POST /imports/upload-sessions =================

    @Test
    @DisplayName("[REQ-04][AC-05] 创建上传会话成功返回 ImportUploadSessionView（plan.md#3.5）")
    void createSession_shouldReturnSessionView() {
        ResponseEntity<?> resp = controller.createSession(
                request("jobs.xlsx", 3000, 3, "application/vnd.openxmlformats"),
                7L, ANALYST);

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        ImportUploadSessionView view = (ImportUploadSessionView) resp.getBody();
        assertThat(view.getUploadId()).isNotBlank();
        assertThat(view.getFileName()).isEqualTo("jobs.xlsx");
        assertThat(view.getFileSize()).isEqualTo(3000L);
        assertThat(view.getChunkSize()).isEqualTo(1024);
        assertThat(view.getTotalChunks()).isEqualTo(3);
        assertThat(view.getUploadedChunkIndexes()).isEmpty();
        assertThat(view.getTaskId()).isNull();
    }

    @Test
    @DisplayName("[plan.md#3.3] 参数缺失/非法 → 400")
    void createSession_invalidParams_shouldReturn400() {
        assertThat(controller.createSession(request("", 10, 1, "text/csv"), 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.createSession(request("jobs.csv", 0, 1, "text/csv"), 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.createSession(request("jobs.csv", 10, 0, "text/csv"), 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("[plan.md#3.3] 未登录 401、越权 403（2026-12-01 用户裁决：仅数据分析员）")
    void createSession_authGate_shouldReturn401And403() {
        assertThat(controller.createSession(request("jobs.csv", 10, 1, "text/csv"), null, null)
                .getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.createSession(request("jobs.csv", 10, 1, "text/csv"), 7L, ADMIN)
                .getStatusCodeValue()).isEqualTo(403);
    }

    @Test
    @DisplayName("[AC-06][plan.md#3.3] 格式不支持（非 .xlsx/.csv）→ 415")
    void createSession_unsupportedFormat_shouldReturn415() {
        assertThat(controller.createSession(request("jobs.txt", 10, 1, "text/plain"), 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(415);
    }

    @Test
    @DisplayName("[AC-06][plan.md#3.3] 超过文件大小上限 → 413")
    void createSession_exceedingMaxSize_shouldReturn413() {
        assertThat(controller.createSession(
                request("jobs.csv", 2L * 1024 * 1024, 2048, "text/csv"), 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(413);
    }

    @Test
    @DisplayName("[plan.md#3.3] totalChunks 与文件大小/分片大小不一致 → 422")
    void createSession_inconsistentTotalChunks_shouldReturn422() {
        assertThat(controller.createSession(request("jobs.csv", 3000, 9, "text/csv"), 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(422);
    }

    // ================= GET /imports/upload-sessions/{uploadId} =================

    @Test
    @DisplayName("[AC-47] 断点续传查询返回已接收分片序号")
    void getSession_shouldReturnUploadedChunkIndexes() {
        stubSession("UPLOADING");
        when(uploadMapper.findChunkNos(1L)).thenReturn(Arrays.asList(0, 2));

        ResponseEntity<?> resp = controller.getSession(UPLOAD_ID, 7L, ANALYST);

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(((ImportUploadSessionView) resp.getBody()).getUploadedChunkIndexes())
                .containsExactly(0, 2);
    }

    @Test
    @DisplayName("[plan.md#3.3] 会话不存在 → 404；未登录/越权 → 401/403")
    void getSession_missingOrForbidden() {
        when(uploadMapper.findSessionByCode("UNKNOWN")).thenReturn(null);
        assertThat(controller.getSession("UNKNOWN", 7L, ANALYST).getStatusCodeValue()).isEqualTo(404);
        assertThat(controller.getSession(UPLOAD_ID, null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.getSession(UPLOAD_ID, 7L, ADMIN).getStatusCodeValue()).isEqualTo(403);
    }

    // ================= PUT .../chunks/{chunkIndex} =================

    @Test
    @DisplayName("[REQ-04][AC-47] 分片上传成功（幂等键 uploadId/chunkIndex）")
    void putChunk_shouldAcceptChunk() {
        stubSession("UPLOADING");
        when(uploadMapper.findChunk(1L, 0)).thenReturn(null);
        when(uploadMapper.writeChunkIdempotent(anyLong(), anyInt(), anyString(), any()))
                .thenReturn(UploadMapper.ChunkWriteResult.INSERTED);
        when(uploadMapper.findChunkNos(1L)).thenReturn(Collections.singletonList(0));
        byte[] bytes = "abc".getBytes(StandardCharsets.UTF_8);

        ResponseEntity<?> resp = controller.putChunk(
                UPLOAD_ID, 0, sha256(bytes), OCTET_STREAM, bytes, 7L, ANALYST);

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(((ImportUploadSessionView) resp.getBody()).getUploadedChunkIndexes())
                .containsExactly(0);
    }

    @Test
    @DisplayName("[plan.md#3.3][plan.md#5.3] 同分片同校验和重试幂等成功；不同校验和 → 409")
    void putChunk_idempotentAndConflict() {
        stubSession("UPLOADING");
        byte[] bytes = "abc".getBytes(StandardCharsets.UTF_8);
        UploadChunk existing = new UploadChunk();
        existing.setSessionId(1L);
        existing.setChunkNo(0);
        existing.setChecksum(sha256(bytes));
        when(uploadMapper.findChunk(1L, 0)).thenReturn(existing);
        when(uploadMapper.findChunkNos(1L)).thenReturn(Collections.singletonList(0));

        assertThat(controller.putChunk(UPLOAD_ID, 0, sha256(bytes), OCTET_STREAM, bytes, 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(200);

        byte[] other = "xyz".getBytes(StandardCharsets.UTF_8);
        assertThat(controller.putChunk(UPLOAD_ID, 0, sha256(other), OCTET_STREAM, other, 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(409);
    }

    @Test
    @DisplayName("[plan.md#3.3] 校验和缺失/非法 → 400；非二进制分片 → 415")
    void putChunk_badChecksumOrContentType() {
        stubSession("UPLOADING");
        byte[] bytes = "abc".getBytes(StandardCharsets.UTF_8);
        assertThat(controller.putChunk(UPLOAD_ID, 0, "nothex", OCTET_STREAM, bytes, 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.putChunk(UPLOAD_ID, 0, null, OCTET_STREAM, bytes, 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.putChunk(UPLOAD_ID, 0, sha256(bytes), "text/csv", bytes, 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(415);
    }

    @Test
    @DisplayName("[plan.md#3.3] 会话不存在 → 404；chunkIndex 越界 → 422；会话非上传中 → 409")
    void putChunk_stateAndBounds() {
        when(uploadMapper.findSessionByCode("UNKNOWN")).thenReturn(null);
        byte[] bytes = "abc".getBytes(StandardCharsets.UTF_8);
        assertThat(controller.putChunk("UNKNOWN", 0, sha256(bytes), OCTET_STREAM, bytes, 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(404);

        stubSession("UPLOADING");
        assertThat(controller.putChunk(UPLOAD_ID, 9, sha256(bytes), OCTET_STREAM, bytes, 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(422);

        stubSession("COMPLETED");
        assertThat(controller.putChunk(UPLOAD_ID, 0, sha256(bytes), OCTET_STREAM, bytes, 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(409);
    }

    @Test
    @DisplayName("[plan.md#3.3][plan.md#4.2] 单分片超限 → 413")
    void putChunk_oversized_shouldReturn413() {
        stubSession("UPLOADING");
        when(uploadMapper.findChunk(1L, 0)).thenReturn(null);
        byte[] bytes = new byte[2048];   // 超过 1KB 分片配置

        assertThat(controller.putChunk(UPLOAD_ID, 0, sha256(bytes), OCTET_STREAM, bytes, 7L, ANALYST)
                .getStatusCodeValue()).isEqualTo(413);
    }

    @Test
    @DisplayName("[plan.md#3.3] 分片上传 401/403")
    void putChunk_authGate() {
        byte[] bytes = "abc".getBytes(StandardCharsets.UTF_8);
        assertThat(controller.putChunk(UPLOAD_ID, 0, sha256(bytes), OCTET_STREAM, bytes, null, null)
                .getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.putChunk(UPLOAD_ID, 0, sha256(bytes), OCTET_STREAM, bytes, 7L, ADMIN)
                .getStatusCodeValue()).isEqualTo(403);
    }

    // ================= POST .../completion =================

    @Test
    @DisplayName("[REQ-04][AC-05] 完成上传：合并校验并创建排队中任务，返回 ImportTaskView")
    void complete_shouldMergeAndCreateQueuedTask() throws Exception {
        stubSession("UPLOADING");
        when(uploadMapper.findChunk(1L, 0)).thenReturn(null);
        when(uploadMapper.writeChunkIdempotent(anyLong(), anyInt(), anyString(), any()))
                .thenReturn(UploadMapper.ChunkWriteResult.INSERTED);
        when(uploadMapper.findChunkNos(1L))
                .thenReturn(Collections.singletonList(0))
                .thenReturn(Arrays.asList(0, 1))
                .thenReturn(Arrays.asList(0, 1))
                .thenReturn(Arrays.asList(0, 1));
        byte[] c0 = new byte[700];
        byte[] c1 = new byte[700];
        uploadService.receiveChunk(UPLOAD_ID, 0, sha256(c0), OCTET_STREAM, new ByteArrayInputStream(c0));
        uploadService.receiveChunk(UPLOAD_ID, 1, sha256(c1), OCTET_STREAM, new ByteArrayInputStream(c1));
        when(importTaskMapper.findTaskBySessionId(1L))
                .thenReturn(null)
                .thenReturn(taskRow("T000000000000000001", "QUEUED"));
        when(importTaskMapper.insertTask(anyString(), anyLong(), anyString(), anyLong(), anyString()))
                .thenReturn(1);
        when(uploadMapper.updateSessionStatus(eq(1L), eq("COMPLETED"))).thenReturn(1);

        ResponseEntity<?> resp = controller.complete(UPLOAD_ID, 7L, ANALYST);

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        ImportTaskView view = (ImportTaskView) resp.getBody();
        assertThat(view.getTaskCode()).isEqualTo("T000000000000000001");
        assertThat(view.getImportStatus()).isEqualTo("QUEUED");
        assertThat(view.getTaggingStatus()).isEqualTo("NOT_STARTED");
        verify(uploadMapper).updateSessionStatus(1L, "COMPLETED");
    }

    @Test
    @DisplayName("[plan.md#3.3] completion 按 uploadId 幂等：重复提交返回同一任务")
    void complete_shouldBeIdempotentByUploadId() {
        stubSession("COMPLETED");
        when(importTaskMapper.findTaskBySessionId(1L))
                .thenReturn(taskRow("T000000000000000001", "QUEUED"));

        ResponseEntity<?> resp = controller.complete(UPLOAD_ID, 7L, ANALYST);

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(((ImportTaskView) resp.getBody()).getTaskCode())
                .isEqualTo("T000000000000000001");
        verify(importTaskMapper, never()).insertTask(anyString(), anyLong(), anyString(), anyLong(), anyString());
    }

    @Test
    @DisplayName("[plan.md#3.3] 缺失分片 → 422（明确缺失分片序号，不产生看似成功的空导入 AC-06）")
    void complete_missingChunks_shouldReturn422() {
        stubSession("UPLOADING");
        when(uploadMapper.findChunkNos(1L)).thenReturn(Collections.singletonList(0));

        assertThat(controller.complete(UPLOAD_ID, 7L, ANALYST).getStatusCodeValue()).isEqualTo(422);
        verify(importTaskMapper, never()).insertTask(anyString(), anyLong(), anyString(), anyLong(), anyString());
    }

    @Test
    @DisplayName("[plan.md#3.3] 会话不存在 → 404；会话已过期 → 409")
    void complete_missingOrExpiredSession() {
        when(uploadMapper.findSessionByCode("UNKNOWN")).thenReturn(null);
        assertThat(controller.complete("UNKNOWN", 7L, ANALYST).getStatusCodeValue()).isEqualTo(404);

        stubSession("EXPIRED");
        assertThat(controller.complete(UPLOAD_ID, 7L, ANALYST).getStatusCodeValue()).isEqualTo(409);
    }

    @Test
    @DisplayName("[plan.md#2.7][plan.md#3.3] 双重大小校验：合并实际大小超限 → 413")
    void complete_mergedExceedingMax_shouldReturn413() throws Exception {
        stubSession("UPLOADING", 800 * 1024);
        when(uploadMapper.findChunk(1L, 0)).thenReturn(null);
        when(uploadMapper.findChunk(1L, 1)).thenReturn(null);
        when(uploadMapper.writeChunkIdempotent(anyLong(), anyInt(), anyString(), any()))
                .thenReturn(UploadMapper.ChunkWriteResult.INSERTED);
        when(uploadMapper.findChunkNos(1L)).thenReturn(Arrays.asList(0, 1));
        // 实际合并大小远超声明与上限（1MB），应被第二次大小校验显式拒绝
        byte[] big = new byte[700 * 1024];
        uploadService.receiveChunk(UPLOAD_ID, 0, sha256(big), OCTET_STREAM, new ByteArrayInputStream(big));
        uploadService.receiveChunk(UPLOAD_ID, 1, sha256(big), OCTET_STREAM, new ByteArrayInputStream(big));

        assertThat(controller.complete(UPLOAD_ID, 7L, ANALYST).getStatusCodeValue()).isEqualTo(413);
    }

    @Test
    @DisplayName("[plan.md#3.3] completion 401/403")
    void complete_authGate() {
        assertThat(controller.complete(UPLOAD_ID, null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.complete(UPLOAD_ID, 7L, ADMIN).getStatusCodeValue()).isEqualTo(403);
    }

    // ================= helpers =================

    private void stubSession(String status) {
        stubSession(status, 1024);
    }

    private void stubSession(String status, int chunkSize) {
        UploadSession session = new UploadSession();
        session.setId(1L);
        session.setSessionCode(UPLOAD_ID);
        session.setFileName("jobs.xlsx");
        session.setFileSize(1400L);          // 2 × 700 字节（happy 完成用例）/ 413 用例按实际大小复核
        session.setChunkSize(chunkSize);
        session.setTotalChunks(2);
        session.setStatus(status);
        session.setCreatedBy(7L);
        when(uploadMapper.findSessionByCode(UPLOAD_ID)).thenReturn(session);
    }

    private static Map<String, Object> taskRow(String taskCode, String status) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", 5L);
        row.put("task_code", taskCode);
        row.put("upload_session_id", 1L);
        row.put("file_name", "jobs.xlsx");
        row.put("file_size", 1400L);
        row.put("status", status);
        row.put("version", 1);
        return row;
    }

    private static UploadSessionCreateRequest request(String fileName, long fileSize, int totalChunks, String contentType) {
        UploadSessionCreateRequest request = new UploadSessionCreateRequest();
        request.setFileName(fileName);
        request.setFileSize(fileSize);
        request.setTotalChunks(totalChunks);
        request.setContentType(contentType);
        return request;
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
