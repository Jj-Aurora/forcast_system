package com.jLu.mapper;

// Implements: [REQ-04][AC-47] tasks.md T064 — upload_session / upload_chunk 持久化
// plan.md#5.3 分片表幂等语义：同一 uploadId/chunkIndex 校验和一致幂等成功、不一致冲突不覆盖
import com.jLu.entity.UploadChunk;
import com.jLu.entity.UploadSession;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface UploadMapper {

    // ================= upload_session（ENTITY-07） =================

    @Insert("INSERT INTO upload_session (session_code, file_name, file_size, chunk_size, total_chunks, status, created_by) "
            + "VALUES (#{sessionCode}, #{fileName}, #{fileSize}, #{chunkSize}, #{totalChunks}, #{status}, #{createdBy})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertSession(UploadSession session);

    @Select("SELECT id, session_code, file_name, file_size, chunk_size, total_chunks, status, created_by "
            + "FROM upload_session WHERE session_code = #{sessionCode}")
    @Results(id = "uploadSessionResult", value = {
            @Result(column = "id", property = "id", id = true),
            @Result(column = "session_code", property = "sessionCode"),
            @Result(column = "file_name", property = "fileName"),
            @Result(column = "file_size", property = "fileSize"),
            @Result(column = "chunk_size", property = "chunkSize"),
            @Result(column = "total_chunks", property = "totalChunks"),
            @Result(column = "status", property = "status"),
            @Result(column = "created_by", property = "createdBy")
    })
    UploadSession findSessionByCode(@Param("sessionCode") String sessionCode);

    @Select("SELECT id, session_code, file_name, file_size, chunk_size, total_chunks, status, created_by "
            + "FROM upload_session WHERE id = #{id}")
    @Results(id = "uploadSessionByIdResult", value = {
            @Result(column = "id", property = "id", id = true),
            @Result(column = "session_code", property = "sessionCode"),
            @Result(column = "file_name", property = "fileName"),
            @Result(column = "file_size", property = "fileSize"),
            @Result(column = "chunk_size", property = "chunkSize"),
            @Result(column = "total_chunks", property = "totalChunks"),
            @Result(column = "status", property = "status"),
            @Result(column = "created_by", property = "createdBy")
    })
    UploadSession findSessionById(@Param("id") Long id);

    @Update("UPDATE upload_session SET status = #{status} WHERE id = #{id}")
    int updateSessionStatus(@Param("id") Long id, @Param("status") String status);

    // ================= upload_chunk（ENTITY-08） =================

    @Insert("INSERT INTO upload_chunk (session_id, chunk_no, checksum, received_at) "
            + "VALUES (#{sessionId}, #{chunkNo}, #{checksum}, #{receivedAt})")
    int insertChunk(@Param("sessionId") Long sessionId, @Param("chunkNo") Integer chunkNo,
                    @Param("checksum") String checksum, @Param("receivedAt") LocalDateTime receivedAt);

    @Select("SELECT id, session_id, chunk_no, checksum FROM upload_chunk "
            + "WHERE session_id = #{sessionId} AND chunk_no = #{chunkNo}")
    @Results(id = "uploadChunkResult", value = {
            @Result(column = "id", property = "id", id = true),
            @Result(column = "session_id", property = "sessionId"),
            @Result(column = "chunk_no", property = "chunkNo"),
            @Result(column = "checksum", property = "checksum")
    })
    UploadChunk findChunk(@Param("sessionId") Long sessionId, @Param("chunkNo") Integer chunkNo);

    @Select("SELECT chunk_no FROM upload_chunk WHERE session_id = #{sessionId} ORDER BY chunk_no")
    List<Integer> findChunkNos(@Param("sessionId") Long sessionId);

    @Select("SELECT COUNT(*) FROM upload_chunk WHERE session_id = #{sessionId}")
    int countChunks(@Param("sessionId") Long sessionId);

    /**
     * 分片幂等写入（plan.md#5.3 分片表）：
     * 无同索引分片 → INSERTED；已有且校验和一致 → IDEMPOTENT（不重复保存）；
     * 已有且校验和不一致 → CONFLICT（不覆盖，调用方显式报 409）。
     */
    default ChunkWriteResult writeChunkIdempotent(Long sessionId, Integer chunkNo,
                                                  String checksum, LocalDateTime receivedAt) {
        UploadChunk existing = findChunk(sessionId, chunkNo);
        if (existing == null) {
            insertChunk(sessionId, chunkNo, checksum, receivedAt);
            return ChunkWriteResult.INSERTED;
        }
        if (checksum.equalsIgnoreCase(existing.getChecksum())) {
            return ChunkWriteResult.IDEMPOTENT;
        }
        return ChunkWriteResult.CONFLICT;
    }

    enum ChunkWriteResult {
        INSERTED, IDEMPOTENT, CONFLICT
    }
}
