package com.jLu.support;

// Implements: [ARCH-ADR-02] tasks.md T012 — plan.md#5.2 存储测试基类
// （用户裁决 2026-11-30：开发机外部 MySQL 8.0 经环境变量直连，CI Testcontainers MySQL）
// 与 data-service 同口径（T125/T127/T128 课程库存储测试复用）。
import org.testcontainers.containers.MySQLContainer;

/**
 * MySQL 存储测试基类（用户裁决 2026-11-30）：
 * 已设置 {@code MYSQL_PASSWORD} 时直连外部 MySQL 8.0（开发机，plan.md#4.2 root + 环境变量注入）；
 * 否则启动 Testcontainers MySQL 容器（CI）。
 * 两者皆不可用时显式失败，不静默跳过存储测试。
 */
public abstract class MySqlIntegrationTestBase {

    protected static final String JDBC_URL;
    protected static final String USERNAME;
    protected static final String PASSWORD;

    private static final MySQLContainer<?> MYSQL;

    /**
     * 测试库名（2026-12-12 测试库隔离修复，默认 course_db_test，不触碰真实 course_db）。
     * <p>测试自建自毁（DROP + 迁移脚本重建）；COURSE_TEST_DB 环境变量可覆盖。
     * 替代此前直连 course_db 清表的坑（项目记忆 2026-12-11 事故）。</p>
     */
    public static final String TEST_SCHEMA = envOrDefault("COURSE_TEST_DB", "course_db_test");

    static {
        String externalPassword = System.getenv("MYSQL_PASSWORD");
        if (externalPassword != null && !externalPassword.isEmpty()) {
            MYSQL = null;
            USERNAME = envOrDefault("MYSQL_USER", "root");
            PASSWORD = externalPassword;
            JDBC_URL = "jdbc:mysql://" + envOrDefault("MYSQL_HOST", "127.0.0.1")
                    + ":" + envOrDefault("MYSQL_PORT", "3306")
                    + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai"
                    + "&characterEncoding=utf8&allowMultiQueries=true";
        } else {
            MYSQL = new MySQLContainer<>("mysql:8.0");
            try {
                MYSQL.start();
            } catch (Throwable e) {
                throw new IllegalStateException(
                        "MySQL 测试环境不可用：未设置 MYSQL_PASSWORD（外部 MySQL 直连）且 Testcontainers 启动失败（plan.md#5.2）", e);
            }
            JDBC_URL = MYSQL.getJdbcUrl();
            USERNAME = MYSQL.getUsername();
            PASSWORD = MYSQL.getPassword();
        }
    }

    private static String envOrDefault(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? defaultValue : value;
    }
}
