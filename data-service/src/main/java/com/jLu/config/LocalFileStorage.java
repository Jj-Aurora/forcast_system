package com.jLu.config;

// Implements: [REQ-04][AC-47] tasks.md T010 — plan.md#2.5 FileStorage（受保护目录校验、不暴露任意路径）、
// plan.md#4.4 导入性能：分片与合并文件均流式读写。
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.regex.Pattern;

/** 本地文件存储实现：启动期校验受保护目录可写，uploadId 规范化防路径穿越。 */
@Component
public class LocalFileStorage implements FileStorage {

    private static final Pattern UPLOAD_ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final String CHUNKS_DIR = "chunks";
    private static final String MERGED_DIR = "merged";
    private static final int STREAM_BUFFER_SIZE = 64 * 1024;

    private final Path root;
    private final DataSize maxFileSize;

    public LocalFileStorage(ImportProperties properties) {
        if (properties.getMaxFileSize() == null) {
            throw new IllegalStateException("导入文件存储配置缺失：import.max-file-size");
        }
        this.maxFileSize = properties.getMaxFileSize();
        this.root = initRoot(properties.getStorageDir());
    }

    @Override
    public void saveChunk(String uploadId, int chunkIndex, InputStream content) {
        if (chunkIndex < 0) {
            throw new IllegalArgumentException("chunkIndex 不得为负: " + chunkIndex);
        }
        Path chunkPath = chunkPath(uploadId, chunkIndex);
        try {
            Files.createDirectories(chunkPath.getParent());
            Files.copy(content, chunkPath, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("分片写入失败 uploadId=" + uploadId + " chunkIndex=" + chunkIndex, e);
        }
    }

    @Override
    public void mergeChunks(String uploadId, int totalChunks) {
        if (totalChunks <= 0) {
            throw new IllegalArgumentException("totalChunks 必须大于 0: " + totalChunks);
        }
        Path merged = mergedPath(uploadId);
        long mergedSize = 0;
        try {
            Files.createDirectories(merged.getParent());
            try (OutputStream out = Files.newOutputStream(merged,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
                byte[] buffer = new byte[STREAM_BUFFER_SIZE];
                for (int chunkIndex = 0; chunkIndex < totalChunks; chunkIndex++) {
                    Path chunk = chunkPath(uploadId, chunkIndex);
                    if (!Files.isRegularFile(chunk)) {
                        throw new IllegalStateException(
                                "分片缺失，合并中止 uploadId=" + uploadId + " chunkIndex=" + chunkIndex);
                    }
                    try (InputStream in = Files.newInputStream(chunk)) {
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                            mergedSize += read;
                        }
                    }
                }
            }
            if (mergedSize > maxFileSize.toBytes()) {
                Files.deleteIfExists(merged);
                throw new IllegalStateException("合并后大小 " + mergedSize
                        + " 超过 max-file-size " + maxFileSize + " uploadId=" + uploadId);
            }
        } catch (IOException e) {
            throw new IllegalStateException("合并失败 uploadId=" + uploadId, e);
        }
    }

    @Override
    public InputStream openMerged(String uploadId) {
        Path merged = mergedPath(uploadId);
        try {
            return Files.newInputStream(merged);
        } catch (IOException e) {
            throw new IllegalStateException("合并文件读取失败 uploadId=" + uploadId, e);
        }
    }

    @Override
    public long mergedSize(String uploadId) {
        Path merged = mergedPath(uploadId);
        try {
            return Files.size(merged);
        } catch (IOException e) {
            throw new IllegalStateException("合并文件大小读取失败 uploadId=" + uploadId, e);
        }
    }

    @Override
    public void deleteUpload(String uploadId) {
        Path chunksDir = root.resolve(CHUNKS_DIR).resolve(requireValidUploadId(uploadId));
        try {
            if (Files.isDirectory(chunksDir)) {
                try (DirectoryStream<Path> chunks = Files.newDirectoryStream(chunksDir)) {
                    for (Path chunk : chunks) {
                        Files.deleteIfExists(chunk);
                    }
                }
                Files.deleteIfExists(chunksDir);
            }
            Files.deleteIfExists(mergedPath(uploadId));
        } catch (IOException e) {
            throw new IllegalStateException("上传文件清理失败 uploadId=" + uploadId, e);
        }
    }

    @Override
    public long chunksTotalSize(String uploadId, int totalChunks) {
        long total = 0;
        for (int chunkIndex = 0; chunkIndex < totalChunks; chunkIndex++) {
            Path chunk = chunkPath(uploadId, chunkIndex);
            if (!Files.isRegularFile(chunk)) {
                throw new IllegalStateException(
                        "分片缺失，无法校验总大小 uploadId=" + uploadId + " chunkIndex=" + chunkIndex);
            }
            try {
                total += Files.size(chunk);
            } catch (IOException e) {
                throw new IllegalStateException("分片大小读取失败 uploadId=" + uploadId + " chunkIndex=" + chunkIndex, e);
            }
        }
        return total;
    }

    /** 启动期校验：受保护目录可创建、可写（失败显式，plan.md#2.5）。 */
    private static Path initRoot(String storageDir) {
        if (storageDir == null || storageDir.trim().isEmpty()) {
            throw new IllegalStateException("导入文件存储目录未配置（import.storage-dir）");
        }
        Path root = Paths.get(storageDir.trim());
        try {
            Files.createDirectories(root);
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("导入文件存储目录不可用: " + root, e);
        }
        if (!Files.isDirectory(root)) {
            throw new IllegalStateException("导入文件存储目录不是目录: " + root);
        }
        Path probe = null;
        try {
            probe = Files.createTempFile(root, ".import-storage-probe", ".tmp");
        } catch (IOException e) {
            throw new IllegalStateException("导入文件存储目录不可写: " + root, e);
        } finally {
            if (probe != null) {
                try {
                    Files.deleteIfExists(probe);
                } catch (IOException e) {
                    throw new IllegalStateException("导入文件存储目录校验失败: " + root, e);
                }
            }
        }
        return root;
    }

    private Path chunkPath(String uploadId, int chunkIndex) {
        return root.resolve(CHUNKS_DIR).resolve(requireValidUploadId(uploadId))
                .resolve(chunkIndex + ".part");
    }

    private Path mergedPath(String uploadId) {
        return root.resolve(MERGED_DIR).resolve(requireValidUploadId(uploadId) + ".bin");
    }

    /** uploadId 规范化：仅允许安全字符，杜绝路径穿越（plan.md#2.5 不暴露任意路径）。 */
    private static String requireValidUploadId(String uploadId) {
        if (uploadId == null || !UPLOAD_ID_PATTERN.matcher(uploadId).matches()) {
            throw new IllegalArgumentException("uploadId 非法，禁止路径穿越: " + uploadId);
        }
        return uploadId;
    }
}
