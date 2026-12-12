package com.jLu.mapper;

// TDD 复现（2026-12-12 报障）：POST /admin/users 创建账号 500。
// 真实缺陷证据 logs/user-service-out.log：
//   MyBatisSystemException: Could not determine which parameter to assign generated keys to.
//   Note that when there are multiple parameters, 'keyProperty' must include the parameter name (e.g. 'param.id').
//   Specified key properties are [userId] and available parameters are [param3, userId, param1, passwordHash, username, param2]
// 验收标准：sys_user 插入后自增 id 必须回填给调用方（createUser/register 依赖此契约返回用户详情/userId）。
// 测试库隔离（项目记忆 2026-12-11 course_db 清表事故教训）：只用 user_db_test，不触碰真实 user_db。
// 集成测试范式对齐 course-service CourseAuditRecorderTest（真实 MyBatis SqlSessionFactory + 外部 MySQL）。
import com.jLu.support.MySqlIntegrationTestBase;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SysUserMapper.insert 自增 id 回填契约测试（真实 MySQL，非 mock）。
 * <p>mock 单测通过 doAnswer 手动回填 id 掩盖了 MyBatis 多参 keyProperty 缺陷，
 * 本测试用真实 mapper 复现并守住「insert 后 id 回填」契约。</p>
 *
 * @author jLU
 * @date 2026-12-12
 */
class SysUserMapperInsertTest extends MySqlIntegrationTestBase {

    private static final String TEST_SCHEMA = envOrDefault("USER_TEST_DB", "user_db_test");

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private SysUserMapper userMapper;

    /**
     * 读取环境变量，未设置时用默认值。
     *
     * @param name         环境变量名
     * @param defaultValue 默认值
     * @return 环境变量值或默认值
     */
    private static String envOrDefault(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? defaultValue : value;
    }

    /**
     * 建 user_db_test 隔离库（user_db.sql 迁移脚本换库名执行）并初始化真实 MyBatis 工厂。
     */
    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "user_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "user_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "sys-user-mapper-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + TEST_SCHEMA);
            s.execute(sql.replace("user_db", TEST_SCHEMA));
        }
        Configuration configuration = new Configuration(new Environment(
                "sys-user-mapper-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", userDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(SysUserMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /**
     * 拼接指向测试库的 JDBC URL。
     *
     * @return user_db_test 的 JDBC URL
     */
    private static String userDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + TEST_SCHEMA + suffix;
    }

    /**
     * 每个用例前清空 sys_user 并打开真实 mapper 会话。
     */
    @BeforeEach
    void setup() throws Exception {
        try (Connection c = DriverManager.getConnection(userDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM sys_user");
        }
        session = sqlSessionFactory.openSession(true);
        userMapper = session.getMapper(SysUserMapper.class);
    }

    /**
     * 每个用例后关闭会话。
     */
    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    /**
     * 验收标准：创建账号应成功并回填自增 id。
     * <p>Given 空 sys_user 表 / When 调用 insert 插入用户 / Then 不抛异常、自增 id 回填且 >0、行可按该 id 读回。</p>
     */
    @Test
    @DisplayName("验收标准：创建账号应成功并回填自增 id（POST /admin/users / register 共用契约）")
    void insert_shouldBackfillGeneratedId() throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("username", "alice");
        params.put("passwordHash", "$2a$10$placeholder");

        userMapper.insert(params);

        Object generatedId = params.get("id");
        assertThat(generatedId)
                .as("insert 必须把 sys_user 自增 id 回填给调用方（createUser/register 依赖此契约）")
                .isInstanceOf(Number.class);
        long userId = ((Number) generatedId).longValue();
        assertThat(userId).isGreaterThan(0L);

        try (Connection c = DriverManager.getConnection(userDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, username FROM sys_user WHERE id = ?")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as("回填的 id 必须对应一行 sys_user 记录").isTrue();
                assertThat(rs.getString("username")).isEqualTo("alice");
            }
        }
    }
}
