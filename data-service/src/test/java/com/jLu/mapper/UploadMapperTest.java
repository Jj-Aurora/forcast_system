package com.jLu.mapper;

// Implements: [REQ-04][AC-47] tasks.md T062 — upload_session/upload_chunk 持久化
// plan.md#5.3 分片表：同一分片重复上传且校验和一致→幂等成功不重复保存；
// 同一分索引出现不同校验和→冲突不覆盖（原分片保持不变）
// db-design.md#ENTITY-07/08（UNIQUE(session_id, chunk_no) 断点续传 AC-47）
import com.jLu.entity.UploadChunk;
import com.jLu.entity.UploadSession;
import com.jLu.support.MySqlIntegrationTestBase;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UploadMapperTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        runMigration("data_db.sql");
        Configuration configuration = new Configuration(new Environment(
                "upload-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(UploadMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void cleanTables() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM upload_chunk");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
    }

    // ---------- upload_session（ENTITY-07） ----------

    @Test
    @DisplayName("[REQ-04][ENTITY-07] 上传会话持久化并按会话编码回读")
    void insertSession_shouldRoundTripBySessionCode() {
        try (SqlSession session = sqlSessionFactory.openSession()) {
            UploadMapper mapper = session.getMapper(UploadMapper.class);
            UploadSession s = newSession("UP000000000000000001", "jobs.xlsx");
            mapper.insertSession(s);
            session.commit();

            UploadSession loaded = mapper.findSessionByCode("UP000000000000000001");
            assertThat(loaded).isNotNull();
            assertThat(loaded.getFileName()).isEqualTo("jobs.xlsx");
            assertThat(loaded.getFileSize()).isEqualTo(1024L);
            assertThat(loaded.getChunkSize()).isEqualTo(512);
            assertThat(loaded.getTotalChunks()).isEqualTo(2);
            assertThat(loaded.getStatus()).isEqualTo("UPLOADING");
            assertThat(loaded.getCreatedBy()).isEqualTo(7L);
        }
    }

    @Test
    @DisplayName("[AC-47] 断点续传：查询已接收分片序号（upload_chunk 明细）")
    void findChunkNos_shouldReturnReceivedChunkIndexes_forResume() {
        try (SqlSession session = sqlSessionFactory.openSession()) {
            UploadMapper mapper = session.getMapper(UploadMapper.class);
            UploadSession s = newSession("UP000000000000000002", "jobs.csv");
            mapper.insertSession(s);
            UploadSession loaded = mapper.findSessionByCode("UP000000000000000002");

            LocalDateTime now = LocalDateTime.of(2026, 12, 1, 10, 0);
            mapper.insertChunk(loaded.getId(), 0, sha("a"), now);
            mapper.insertChunk(loaded.getId(), 2, sha("c"), now);
            session.commit();

            List<Integer> received = mapper.findChunkNos(loaded.getId());
            assertThat(received).containsExactly(0, 2);
            assertThat(mapper.countChunks(loaded.getId())).isEqualTo(2);

            UploadChunk chunk = mapper.findChunk(loaded.getId(), 0);
            assertThat(chunk.getChecksum()).isEqualTo(sha("a"));
            assertThat(chunk.getChunkNo()).isEqualTo(0);
        }
    }

    // ---------- 幂等与冲突语义（plan.md#5.3 分片表） ----------

    @Test
    @DisplayName("[AC-47][plan.md#5.3] 同一分片重复上传且校验和一致 → 幂等成功，不重复保存")
    void writeChunkIdempotent_sameChecksum_shouldBeIdempotent() {
        try (SqlSession session = sqlSessionFactory.openSession()) {
            UploadMapper mapper = session.getMapper(UploadMapper.class);
            UploadSession s = newSession("UP000000000000000003", "jobs.xlsx");
            mapper.insertSession(s);
            UploadSession loaded = mapper.findSessionByCode("UP000000000000000003");
            LocalDateTime now = LocalDateTime.of(2026, 12, 1, 10, 0);

            UploadMapper.ChunkWriteResult first =
                    mapper.writeChunkIdempotent(loaded.getId(), 0, sha("a"), now);
            UploadMapper.ChunkWriteResult retry =
                    mapper.writeChunkIdempotent(loaded.getId(), 0, sha("a"), now);
            session.commit();

            assertThat(first).isEqualTo(UploadMapper.ChunkWriteResult.INSERTED);
            assertThat(retry).isEqualTo(UploadMapper.ChunkWriteResult.IDEMPOTENT);
            assertThat(mapper.countChunks(loaded.getId())).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("[AC-47][plan.md#5.3] 同一分索引出现不同校验和 → 冲突，原分片不被静默覆盖")
    void writeChunkIdempotent_differentChecksum_shouldConflictWithoutOverwrite() {
        try (SqlSession session = sqlSessionFactory.openSession()) {
            UploadMapper mapper = session.getMapper(UploadMapper.class);
            UploadSession s = newSession("UP000000000000000004", "jobs.xlsx");
            mapper.insertSession(s);
            UploadSession loaded = mapper.findSessionByCode("UP000000000000000004");
            LocalDateTime now = LocalDateTime.of(2026, 12, 1, 10, 0);

            mapper.writeChunkIdempotent(loaded.getId(), 1, sha("original"), now);
            UploadMapper.ChunkWriteResult conflict =
                    mapper.writeChunkIdempotent(loaded.getId(), 1, sha("different"), now);
            session.commit();

            assertThat(conflict).isEqualTo(UploadMapper.ChunkWriteResult.CONFLICT);
            assertThat(mapper.findChunk(loaded.getId(), 1).getChecksum())
                    .as("原分片校验和必须保持不变")
                    .isEqualTo(sha("original"));
            assertThat(mapper.countChunks(loaded.getId())).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("[AC-47] 并发重复插入被 UNIQUE(session_id, chunk_no) 阻止，不产生重复行")
    void insertChunk_duplicateUniqueKey_shouldBeRejected() {
        try (SqlSession session = sqlSessionFactory.openSession()) {
            UploadMapper mapper = session.getMapper(UploadMapper.class);
            UploadSession s = newSession("UP000000000000000005", "jobs.xlsx");
            mapper.insertSession(s);
            UploadSession loaded = mapper.findSessionByCode("UP000000000000000005");
            LocalDateTime now = LocalDateTime.of(2026, 12, 1, 10, 0);

            mapper.insertChunk(loaded.getId(), 0, sha("a"), now);
            session.commit();
            assertThatThrownBy(() -> {
                mapper.insertChunk(loaded.getId(), 0, sha("b"), now);
                session.commit();
            }).isInstanceOf(Exception.class);

            assertThat(mapper.countChunks(loaded.getId())).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("[REQ-04] 会话状态更新（UPLOADING→COMPLETED/EXPIRED）")
    void updateSessionStatus_shouldPersistStatus() {
        try (SqlSession session = sqlSessionFactory.openSession()) {
            UploadMapper mapper = session.getMapper(UploadMapper.class);
            UploadSession s = newSession("UP000000000000000006", "jobs.xlsx");
            mapper.insertSession(s);
            UploadSession loaded = mapper.findSessionByCode("UP000000000000000006");

            int updated = mapper.updateSessionStatus(loaded.getId(), "COMPLETED");
            session.commit();

            assertThat(updated).isEqualTo(1);
            assertThat(mapper.findSessionByCode("UP000000000000000006").getStatus())
                    .isEqualTo("COMPLETED");
        }
    }

    // ---------- helpers ----------

    private static UploadSession newSession(String code, String fileName) {
        UploadSession s = new UploadSession();
        s.setSessionCode(code);
        s.setFileName(fileName);
        s.setFileSize(1024L);
        s.setChunkSize(512);
        s.setTotalChunks(2);
        s.setStatus("UPLOADING");
        s.setCreatedBy(7L);
        return s;
    }

    private static String sha(String content) {
        // 测试固定值：64 位十六进制形态的伪 SHA-256（仅校验存储语义，不做密码学断言）
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 64; i++) {
            sb.append(Character.forDigit((content.hashCode() + i) & 0xF, 16));
        }
        return sb.toString();
    }

    private static void runMigration(String fileName) throws Exception {
        Path path = Paths.get("..", "db", "migrations", fileName);
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", fileName);
        }
        assertThat(path).as("迁移脚本必须存在（tasks.md T016）：" + fileName).exists();
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "upload-mapper-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
    }

    /** 连接 data_db 逻辑库（迁移脚本内 USE data_db 不作用于后续独立连接） */
    private static String dataDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + "data_db" + suffix;
    }
}
