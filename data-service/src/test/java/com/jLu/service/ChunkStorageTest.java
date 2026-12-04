package com.jLu.service;

// Implements: [REQ-04][AC-47][AC-06] tasks.md T062 — 分片存储测试（临时目录）
// plan.md#5.3 分片表：同一分片重复上传且校验和一致→幂等成功不重复保存；
// 同一分索引出现不同校验和→冲突不覆盖；分片与合并均流式读写（plan.md#4.4）
import com.jLu.config.ImportProperties;
import com.jLu.config.LocalFileStorage;
import com.jLu.dto.ImportUploadSessionView;
import com.jLu.entity.UploadChunk;
import com.jLu.entity.UploadSession;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.UploadMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChunkStorageTest {

    private static final String UPLOAD_ID = "UP000000000000000001";
    private static final String OCTET_STREAM = "application/octet-stream";

    @TempDir
    Path tempDir;

    private UploadMapper uploadMapper;
    private ImportTaskMapper importTaskMapper;
    private LocalFileStorage fileStorage;
    private UploadService uploadService;

    @BeforeEach
    void setUp() {
        uploadMapper = mock(UploadMapper.class);
        importTaskMapper = mock(ImportTaskMapper.class);
        ImportProperties props = new ImportProperties();
        props.setStorageDir(tempDir.toString());
        props.setMaxFileSize(DataSize.ofMegabytes(1));
        props.setChunkSize(DataSize.ofKilobytes(64));
        props.setLargeFileThreshold(DataSize.ofMegabytes(500));
        fileStorage = new LocalFileStorage(props);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-01T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        uploadService = new UploadService(uploadMapper, importTaskMapper, fileStorage, props, fixedClock);
        stubSession();
    }

    // ---------- 新分片：流式落盘 + 元数据记录 ----------

    @Test
    @DisplayName("[REQ-04][AC-47] 新分片流式落盘并记录分片元数据")
    void receiveChunk_newChunk_shouldStreamToFileAndRecordMetadata() throws Exception {
        when(uploadMapper.findChunk(1L, 0)).thenReturn(null);
        when(uploadMapper.writeChunkIdempotent(anyLong(), anyInt(), anyString(), any()))
                .thenReturn(UploadMapper.ChunkWriteResult.INSERTED);
        when(uploadMapper.findChunkNos(1L)).thenReturn(java.util.Arrays.asList(0));

        byte[] bytes = "chunk-content".getBytes(StandardCharsets.UTF_8);
        ImportUploadSessionView view = uploadService.receiveChunk(
                UPLOAD_ID, 0, sha256(bytes), OCTET_STREAM, new ByteArrayInputStream(bytes));

        assertThat(view.getUploadedChunkIndexes()).containsExactly(0);
        verify(uploadMapper).writeChunkIdempotent(eq(1L), eq(0), eq(sha256(bytes)), any());
    }

    // ---------- plan.md#5.3 分片表两行 ----------

    @Test
    @DisplayName("[plan.md#5.3] 同一分片重复上传且校验和一致 → 幂等成功，不重复保存")
    void receiveChunk_sameChecksumRetry_shouldBeIdempotentWithoutRewrite() throws Exception {
        byte[] bytes = "chunk-content".getBytes(StandardCharsets.UTF_8);
        String checksum = sha256(bytes);
        UploadChunk existing = new UploadChunk();
        existing.setSessionId(1L);
        existing.setChunkNo(0);
        existing.setChecksum(checksum);
        when(uploadMapper.findChunk(1L, 0)).thenReturn(existing);
        when(uploadMapper.findChunkNos(1L)).thenReturn(java.util.Collections.singletonList(0));

        ImportUploadSessionView view = uploadService.receiveChunk(
                UPLOAD_ID, 0, checksum, OCTET_STREAM, new ByteArrayInputStream(bytes));

        assertThat(view.getUploadedChunkIndexes()).containsExactly(0);
        verify(uploadMapper, never()).writeChunkIdempotent(anyLong(), anyInt(), anyString(), any());
    }

    @Test
    @DisplayName("[plan.md#5.3] 同一分索引出现不同校验和 → 409 冲突，原分片不被静默覆盖")
    void receiveChunk_differentChecksumSameIndex_shouldConflictAndPreserveOriginal() {
        byte[] original = "original-bytes".getBytes(StandardCharsets.UTF_8);
        fileStorage.saveChunk(UPLOAD_ID, 0, new ByteArrayInputStream(original));
        UploadChunk existing = new UploadChunk();
        existing.setSessionId(1L);
        existing.setChunkNo(0);
        existing.setChecksum(sha256(original));
        when(uploadMapper.findChunk(1L, 0)).thenReturn(existing);

        byte[] incoming = "attacker-bytes".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> uploadService.receiveChunk(
                UPLOAD_ID, 0, sha256(incoming), OCTET_STREAM, new ByteArrayInputStream(incoming)))
                .hasMessageContaining("校验和");

        verify(uploadMapper, never()).writeChunkIdempotent(anyLong(), anyInt(), anyString(), any());
    }

    // ---------- 校验和与大小校验（Fail-Fast） ----------

    @Test
    @DisplayName("[AC-06] 分片实际内容与声明校验和不符 → 显式失败，不落元数据")
    void receiveChunk_checksumMismatch_shouldFailExplicitly() {
        when(uploadMapper.findChunk(1L, 0)).thenReturn(null);
        byte[] bytes = "actual-bytes".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> uploadService.receiveChunk(
                UPLOAD_ID, 0, sha256("other".getBytes(StandardCharsets.UTF_8)),
                OCTET_STREAM, new ByteArrayInputStream(bytes)))
                .hasMessageContaining("校验和");

        verify(uploadMapper, never()).writeChunkIdempotent(anyLong(), anyInt(), anyString(), any());
    }

    @Test
    @DisplayName("[plan.md#3.3][plan.md#4.2] 单分片超过配置分片大小 → 显式拒绝（413 语义）")
    void receiveChunk_exceedingChunkSize_shouldBeRejected() {
        when(uploadMapper.findChunk(1L, 0)).thenReturn(null);
        byte[] bytes = new byte[65 * 1024];   // 超过 64KB 分片配置

        assertThatThrownBy(() -> uploadService.receiveChunk(
                UPLOAD_ID, 0, sha256(bytes), OCTET_STREAM, new ByteArrayInputStream(bytes)))
                .isInstanceOf(org.springframework.web.multipart.MaxUploadSizeExceededException.class);

        verify(uploadMapper, never()).writeChunkIdempotent(anyLong(), anyInt(), anyString(), any());
    }

    // ---------- 合并与清理（流式，plan.md#4.4） ----------

    @Test
    @DisplayName("[REQ-04][plan.md#4.4] 分片流式合并、合并大小可查、删除清理彻底")
    void mergeChunks_shouldStreamAllChunks_andSupportCleanup() throws Exception {
        byte[] c0 = "AAAA".getBytes(StandardCharsets.UTF_8);
        byte[] c1 = "BBBBB".getBytes(StandardCharsets.UTF_8);
        fileStorage.saveChunk(UPLOAD_ID, 0, new ByteArrayInputStream(c0));
        fileStorage.saveChunk(UPLOAD_ID, 1, new ByteArrayInputStream(c1));

        fileStorage.mergeChunks(UPLOAD_ID, 2);

        assertThat(fileStorage.mergedSize(UPLOAD_ID)).isEqualTo(9L);
        try (InputStream in = fileStorage.openMerged(UPLOAD_ID)) {
            byte[] merged = readAll(in);
            assertThat(new String(merged, StandardCharsets.UTF_8)).isEqualTo("AAAABBBBB");
        }

        fileStorage.deleteUpload(UPLOAD_ID);
        assertThatThrownBy(() -> fileStorage.mergedSize(UPLOAD_ID))
                .as("删除后不得残留合并文件")
                .isInstanceOf(IllegalStateException.class);
    }

    // ---------- helpers ----------

    private void stubSession() {
        UploadSession session = new UploadSession();
        session.setId(1L);
        session.setSessionCode(UPLOAD_ID);
        session.setFileName("jobs.xlsx");
        session.setFileSize(100L);
        session.setChunkSize(64 * 1024);
        session.setTotalChunks(2);
        session.setStatus("UPLOADING");
        session.setCreatedBy(7L);
        when(uploadMapper.findSessionByCode(UPLOAD_ID)).thenReturn(session);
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

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
