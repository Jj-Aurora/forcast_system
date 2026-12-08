package com.jLu.service;

// Implements: [REQ-04][AC-05][AC-06][AC-47][AC-48] tasks.md T064 — 分片上传与任务创建
// plan.md#2.7：3GB 默认上限、uploadId/chunkIndex 幂等重试、完成时校验分片数量与总大小（双重大小校验）、
// 流式合并并创建排队中任务；plan.md#5.3 分片表幂等/冲突语义
import com.jLu.config.FileStorage;
import com.jLu.config.ImportProperties;
import com.jLu.dto.ImportTaskView;
import com.jLu.dto.ImportUploadSessionView;
import com.jLu.entity.UploadChunk;
import com.jLu.entity.UploadSession;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.UploadMapper;
import org.springframework.stereotype.Service;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class UploadService {

    private static final String STATUS_UPLOADING = "UPLOADING";
    private static final String STATUS_COMPLETED = "COMPLETED";
    private static final String STATUS_EXPIRED = "EXPIRED";
    private static final String UPLOAD_ID_PREFIX = "UP";
    private static final String TASK_CODE_PREFIX = "T";
    private static final int CODE_LENGTH = 20;
    private static final String CHUNK_CONTENT_TYPE = "application/octet-stream";

    private final UploadMapper uploadMapper;
    private final ImportTaskMapper importTaskMapper;
    private final FileStorage fileStorage;
    private final ImportProperties properties;
    private final Clock clock;

    public UploadService(UploadMapper uploadMapper, ImportTaskMapper importTaskMapper,
                         FileStorage fileStorage, ImportProperties properties, Clock clock) {
        this.uploadMapper = uploadMapper;
        this.importTaskMapper = importTaskMapper;
        this.fileStorage = fileStorage;
        this.properties = properties;
        this.clock = clock;
    }

    // ================= POST /imports/upload-sessions =================

    public ImportUploadSessionView createSession(String fileName, long fileSize, String contentType,
                                                 int totalChunks, Long createdBy)
            throws HttpMediaTypeNotSupportedException {
        if (fileName == null || fileName.trim().isEmpty()) {
            throw new IllegalArgumentException("fileName 必填（plan.md#3.3）");
        }
        if (fileSize <= 0) {
            throw new IllegalArgumentException("fileSize 必须大于 0（plan.md#3.3）");
        }
        if (totalChunks <= 0) {
            throw new IllegalArgumentException("totalChunks 必须大于 0（plan.md#3.3）");
        }
        if (contentType == null || contentType.trim().isEmpty()) {
            throw new IllegalArgumentException("contentType 必填（plan.md#3.3）");
        }
        // 格式校验（REQ-04：仅支持 .xlsx（Excel 2007+）与 CSV（UTF-8）；AC-06 显式拒绝）
        String lowerName = fileName.trim().toLowerCase();
        if (!lowerName.endsWith(".xlsx") && !lowerName.endsWith(".csv")) {
            throw new HttpMediaTypeNotSupportedException(
                    "仅支持 .xlsx（Excel 2007+）与 CSV（UTF-8）文件：" + fileName);
        }
        // 大小校验（1/2）：声明文件大小不得超过配置上限（默认 3GB，plan.md#4.2）
        long maxFileSize = properties.getMaxFileSize().toBytes();
        if (fileSize > maxFileSize) {
            throw new MaxUploadSizeExceededException(maxFileSize);
        }
        int chunkSize = (int) properties.getChunkSize().toBytes();
        long expectedChunks = (fileSize + chunkSize - 1) / chunkSize;
        if (totalChunks != expectedChunks) {
            throw new BusinessValidationException("totalChunks 与 fileSize/chunkSize 不一致：期望 "
                    + expectedChunks + "，实际 " + totalChunks + "（plan.md#2.7）");
        }

        UploadSession session = new UploadSession();
        session.setSessionCode(generateCode(UPLOAD_ID_PREFIX));
        session.setFileName(fileName.trim());
        session.setFileSize(fileSize);
        session.setChunkSize(chunkSize);
        session.setTotalChunks(totalChunks);
        session.setStatus(STATUS_UPLOADING);
        session.setCreatedBy(createdBy);
        uploadMapper.insertSession(session);
        return buildSessionView(session);
    }

    // ================= GET /imports/upload-sessions/{uploadId} =================

    public ImportUploadSessionView getSession(String uploadId) {
        return buildSessionView(requireSession(uploadId));
    }

    // ================= PUT .../chunks/{chunkIndex} =================

    public ImportUploadSessionView receiveChunk(String uploadId, int chunkIndex, String checksum,
                                                String contentType, InputStream content)
            throws HttpMediaTypeNotSupportedException {
        if (uploadId == null || uploadId.trim().isEmpty()) {
            throw new IllegalArgumentException("uploadId 必填（plan.md#3.3）");
        }
        if (chunkIndex < 0) {
            throw new IllegalArgumentException("chunkIndex 不得为负（plan.md#3.3）");
        }
        if (checksum == null || !checksum.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException("checksum 必须为 SHA-256 十六进制串（plan.md#3.3）");
        }
        if (contentType == null || !CHUNK_CONTENT_TYPE.equalsIgnoreCase(contentType.trim())) {
            throw new HttpMediaTypeNotSupportedException(
                    "分片请求 Content-Type 必须为 " + CHUNK_CONTENT_TYPE + "，实际：" + contentType);
        }
        UploadSession session = requireSession(uploadId);
        if (chunkIndex >= session.getTotalChunks()) {
            throw new BusinessValidationException("chunkIndex 超出分片范围 [0," + session.getTotalChunks() + ")：" + chunkIndex);
        }
        if (!STATUS_UPLOADING.equals(session.getStatus())) {
            throw new StateConflictException("上传会话状态不允许接收分片：" + session.getStatus());
        }

        UploadChunk existing = uploadMapper.findChunk(session.getId(), chunkIndex);
        if (existing != null) {
            // plan.md#5.3：同校验和幂等成功不重复保存；不同校验和冲突不覆盖
            if (checksum.equalsIgnoreCase(existing.getChecksum())) {
                return buildSessionView(session);
            }
            throw new StateConflictException("同一分片已存在不同校验和，不覆盖：" + uploadId + "#" + chunkIndex);
        }

        int chunkSizeLimit = session.getChunkSize();
        MessageDigest digest = sha256Digest();
        try (InputStream limited = new DigestInputStream(new SizeLimitingInputStream(content, chunkSizeLimit), digest)) {
            fileStorage.saveChunk(uploadId, chunkIndex, limited);
        } catch (IOException e) {
            throw new IllegalStateException("分片保存失败 uploadId=" + uploadId + " chunkIndex=" + chunkIndex, e);
        }
        String actualChecksum = toHex(digest.digest());
        if (!actualChecksum.equalsIgnoreCase(checksum)) {
            // 校验和不符显式失败（AC-06）；不留元数据，重试时同名分片文件被覆盖，不进入合并
            throw new BusinessValidationException("分片校验和不匹配 uploadId=" + uploadId + " chunkIndex=" + chunkIndex);
        }

        UploadMapper.ChunkWriteResult result = uploadMapper.writeChunkIdempotent(
                session.getId(), chunkIndex, checksum, LocalDateTime.now(clock));
        if (result == UploadMapper.ChunkWriteResult.CONFLICT) {
            throw new StateConflictException("同一分片已存在不同校验和，不覆盖：" + uploadId + "#" + chunkIndex);
        }
        return buildSessionView(session);
    }

    // ================= POST .../completion =================

    public ImportTaskView complete(String uploadId) {
        UploadSession session = requireSession(uploadId);

        // 按路径 uploadId 幂等：已完成并已有任务时直接返回同一任务（plan.md#3.3）
        // 注意：Mockito 对 Map 返回类型默认给空 Map，以非空为“存在”判据
        Map<String, Object> existingTask = importTaskMapper.findTaskBySessionId(session.getId());
        if (existingTask != null && !existingTask.isEmpty()) {
            return buildTaskView(existingTask);
        }
        if (!STATUS_UPLOADING.equals(session.getStatus())) {
            throw new StateConflictException("上传会话状态不允许完成：" + session.getStatus());
        }

        // 完成时校验分片数量（plan.md#2.7；AC-06 不产生看似成功的空导入）
        Set<Integer> received = new HashSet<>(uploadMapper.findChunkNos(session.getId()));
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < session.getTotalChunks(); i++) {
            if (!received.contains(i)) {
                missing.add(i);
            }
        }
        if (!missing.isEmpty()) {
            throw new BusinessValidationException("缺失分片：" + missing + "（plan.md#2.7 完成时校验分片数量与总大小）");
        }

        // 完成时校验总大小（双重大小校验 2/2：声明校验之外按实际分片总大小复核，plan.md#2.7）
        long actualTotal = fileStorage.chunksTotalSize(uploadId, session.getTotalChunks());
        long maxFileSize = properties.getMaxFileSize().toBytes();
        if (actualTotal > maxFileSize) {
            throw new MaxUploadSizeExceededException(maxFileSize);
        }
        if (actualTotal != session.getFileSize()) {
            throw new BusinessValidationException("合并总大小与声明不一致：声明 " + session.getFileSize()
                    + "，实际 " + actualTotal + "（plan.md#2.7）");
        }

        // 流式合并并创建排队中任务（AC-05）
        fileStorage.mergeChunks(uploadId, session.getTotalChunks());
        String taskCode = generateCode(TASK_CODE_PREFIX);
        importTaskMapper.insertTask(taskCode, session.getId(), session.getFileName(),
                session.getFileSize(), "QUEUED");
        uploadMapper.updateSessionStatus(session.getId(), STATUS_COMPLETED);

        Map<String, Object> taskRow = importTaskMapper.findTaskBySessionId(session.getId());
        if (taskRow == null) {
            throw new IllegalStateException("排队中任务创建后无法回读 taskCode=" + taskCode);
        }
        return buildTaskView(taskRow);
    }

    // ================= helpers =================

    private UploadSession requireSession(String uploadId) {
        if (uploadId == null || uploadId.trim().isEmpty()) {
            throw new IllegalArgumentException("uploadId 必填（plan.md#3.3）");
        }
        UploadSession session = uploadMapper.findSessionByCode(uploadId);
        if (session == null) {
            throw new ResourceNotFoundException("上传会话不存在：" + uploadId);
        }
        return session;
    }

    private ImportUploadSessionView buildSessionView(UploadSession session) {
        ImportUploadSessionView view = new ImportUploadSessionView();
        view.setUploadId(session.getSessionCode());
        view.setFileName(session.getFileName());
        view.setFileSize(session.getFileSize());
        view.setChunkSize(session.getChunkSize());
        view.setTotalChunks(session.getTotalChunks());
        view.setUploadedChunkIndexes(new ArrayList<>(uploadMapper.findChunkNos(session.getId())));
        Map<String, Object> taskRow = importTaskMapper.findTaskBySessionId(session.getId());
        if (taskRow != null && taskRow.get("id") != null) {
            view.setTaskId(String.valueOf(taskRow.get("id")));
        }
        return view;
    }

    /** taskRow 取值键为 SQL 列名（与 ImportTaskMapper 查询列一致；视图字段名见 plan.md#3.5） */
    static ImportTaskView buildTaskView(Map<String, Object> taskRow) {
        ImportTaskView view = new ImportTaskView();
        view.setId(taskRow.get("id") == null ? null : String.valueOf(taskRow.get("id")));
        view.setTaskCode((String) taskRow.get("task_code"));
        view.setFileName((String) taskRow.get("file_name"));
        // importerName=导入人标识（upload_session.created_by 用户 ID，plan.md#3.5/AC-43）；姓名解析属 AC-43 展示任务
        Object createdBy = taskRow.get("created_by");
        view.setImporterName(createdBy == null ? null : String.valueOf(createdBy));
        view.setImportStatus((String) taskRow.get("status"));
        // plan.md#3.5：taggingStatus = "NOT_STARTED" | TaggingTaskView["status"]（由 ai_tagging_task 衍生）；
        // 打标阶段尚未产生打标子任务，恒为 NOT_STARTED，衍生规则由 T077/打标阶段补强
        view.setTaggingStatus("NOT_STARTED");
        view.setExceptionReason((String) taskRow.get("diagnostic"));
        view.setCreatedAt(isoString(taskRow.get("created_at")));
        view.setPendingAt(isoString(taskRow.get("pending_at")));
        view.setCompletedAt(isoString(taskRow.get("completed_at")));
        Object version = taskRow.get("version");
        view.setVersion(version == null ? 0 : ((Number) version).intValue());
        return view;
    }

    private static String isoString(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.time.temporal.TemporalAccessor) {
            return java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(
                    (java.time.temporal.TemporalAccessor) value);
        }
        return String.valueOf(value);
    }

    /** 20 位任务/会话编码（db-design task_code/session_code CHAR(20)）：时间戳 + 随机后缀 */
    private static String generateCode(String prefix) {
        String stamp = Long.toString(System.currentTimeMillis(), 36).toUpperCase();
        StringBuilder random = new StringBuilder();
        String alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        for (int i = 0; i < CODE_LENGTH - prefix.length() - stamp.length(); i++) {
            random.append(alphabet.charAt(ThreadLocalRandom.current().nextInt(alphabet.length())));
        }
        String code = prefix + stamp + random;
        return code.length() >= CODE_LENGTH ? code.substring(0, CODE_LENGTH) : code;
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    /** 单分片大小上限流式执行（plan.md#4.2 网关仅限单分片大小；服务端复核），超出即显式拒绝 */
    private static final class SizeLimitingInputStream extends FilterInputStream {

        private final long limit;
        private long count;

        private SizeLimitingInputStream(InputStream in, long limit) {
            super(in);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                increment(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                increment(n);
            }
            return n;
        }

        private void increment(int delta) {
            count += delta;
            if (count > limit) {
                throw new MaxUploadSizeExceededException(limit);
            }
        }
    }
}
