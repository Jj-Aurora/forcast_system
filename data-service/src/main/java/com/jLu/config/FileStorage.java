package com.jLu.config;

// Implements: [REQ-04][AC-47] tasks.md T010 — plan.md#2.5 FileStorage：管理导入文件存储，
// 不代替业务授权，不暴露任意路径；分片与合并文件均流式读写（plan.md#4.4）。
import java.io.InputStream;

/** 导入文件存储抽象：按 uploadId 管理分片与合并后的完整文件。 */
public interface FileStorage {

    /** 流式写入分片（同一 uploadId/chunkIndex 幂等覆盖）。 */
    void saveChunk(String uploadId, int chunkIndex, InputStream content);

    /** 流式合并全部分片为完整文件；合并后大小超过 max-file-size 显式拒绝。 */
    void mergeChunks(String uploadId, int totalChunks);

    /** 流式读取合并后的完整文件。 */
    InputStream openMerged(String uploadId);

    /** 合并后完整文件大小（字节）。 */
    long mergedSize(String uploadId);

    /** 删除某上传的全部分片与合并文件。 */
    void deleteUpload(String uploadId);

    /**
     * 完成时校验总大小（plan.md#2.7 完成时校验分片数量与总大小、双重大小校验）：
     * 返回全部已接收分片实际字节总和；任一分片文件缺失显式失败，不静默跳过。
     */
    long chunksTotalSize(String uploadId, int totalChunks);
}
