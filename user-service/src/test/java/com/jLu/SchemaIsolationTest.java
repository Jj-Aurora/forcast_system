package com.jLu;

// Implements: [ARCH-ADR-05] tasks.md T015 — db-design.md#逻辑数据模型（逐表一致）、#索引设计、
// #数据完整性约束；plan.md#4.2 数据库（独立 schema、最小权限账号、禁止交叉连接）、plan.md#2.1 数据所有权；
// [INV-01][REQ-06] 判重组合索引 idx_dedup 仅普通复合索引，不建判重唯一索引（project_memory 判重逻辑不建立唯一索引）
import com.jLu.support.MySqlIntegrationTestBase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * 三 schema 初始化与隔离验证（tasks.md T015）：
 * 执行 db/migrations/ 迁移后断言表/索引/约束与 db-design.md 一致，
 * 判重仅普通复合索引，最小权限账号禁止跨库连接。
 */
class SchemaIsolationTest extends MySqlIntegrationTestBase {

    /** 测试环境最小权限账号一次性密码（随机生成，不写入版本库，plan.md#4.2 密码不入库）。 */
    private static final String SVC_PASSWORD = UUID.randomUUID().toString();

    /** db-design.md#逻辑数据模型：三 schema 表清单（逐表一致性验收）。 */
    private static final Map<String, List<String>> TABLES_BY_SCHEMA = new LinkedHashMap<>();

    static {
        TABLES_BY_SCHEMA.put("user_db", Arrays.asList(
                "sys_user", "sys_role", "sys_user_role", "sys_permission", "sys_role_permission",
                "sys_system_config", "sys_region_city", "sys_audit_record", "sys_scheduled_task",
                "sys_model_access"));
        TABLES_BY_SCHEMA.put("data_db", Arrays.asList(
                "upload_session", "upload_chunk", "import_task", "raw_recruitment_record",
                "import_field_mapping", "ai_tagging_task", "raw_skill_tag", "skill_tag_category",
                "standard_skill_tag", "skill_tag_mapping", "target_enterprise", "data_audit_record",
                "tag_merge_order"));
        TABLES_BY_SCHEMA.put("course_db", Arrays.asList(
                "curriculum", "course", "course_module", "skill_knowledge_point", "knowledge_point_tag_rel",
                "major_suggestion_batch", "major_adjustment_suggestion", "major_suggestion_item",
                "course_update_suggestion", "course_update_item", "course_audit_record"));
    }

    /** db-design.md#索引设计：索引（schema、表、索引名、列、是否唯一）逐项一致。 */
    private static final List<IndexExpectation> EXPECTED_INDEXES = Arrays.asList(
            new IndexExpectation("user_db", "sys_user", "uk_username", "username", true),
            new IndexExpectation("user_db", "sys_model_access", "uk_model_name", "model_name", true),
            new IndexExpectation("user_db", "sys_audit_record", "idx_audit_user_time", "user_id,created_at", false),
            new IndexExpectation("user_db", "sys_audit_record", "idx_audit_time", "created_at", false),
            new IndexExpectation("data_db", "data_audit_record", "idx_audit_user_time", "user_id,created_at", false),
            new IndexExpectation("data_db", "data_audit_record", "idx_audit_time", "created_at", false),
            new IndexExpectation("course_db", "course_audit_record", "idx_audit_user_time", "user_id,created_at", false),
            new IndexExpectation("course_db", "course_audit_record", "idx_audit_time", "created_at", false),
            new IndexExpectation("data_db", "upload_chunk", "idx_chunk_session", "session_id,chunk_no", true),
            new IndexExpectation("data_db", "import_task", "uk_task_code", "task_code", true),
            new IndexExpectation("data_db", "import_task", "idx_task_status_pending", "status,pending_at", false),
            new IndexExpectation("data_db", "raw_recruitment_record", "idx_dedup",
                    "cleaned_company_name,cleaned_position_name,publish_time", false),
            new IndexExpectation("data_db", "raw_recruitment_record", "idx_record_task", "task_id", false),
            new IndexExpectation("data_db", "raw_recruitment_record", "idx_record_formal",
                    "is_formal,is_duplicate,is_discarded,city", false),
            new IndexExpectation("data_db", "raw_recruitment_record", "idx_record_publish", "publish_time", false),
            new IndexExpectation("data_db", "import_field_mapping", "idx_mapping_task", "task_id,source_field", true),
            new IndexExpectation("data_db", "skill_tag_mapping", "uk_tag_mapping_raw", "raw_tag_id", true),
            new IndexExpectation("data_db", "ai_tagging_task", "uk_tagging_task_type", "task_id,tag_type", true),
            new IndexExpectation("data_db", "raw_skill_tag", "idx_raw_tag_record", "record_id", false),
            new IndexExpectation("data_db", "raw_skill_tag", "idx_raw_tag_text", "tag_text", false),
            new IndexExpectation("data_db", "standard_skill_tag", "uk_tag_name", "tag_name", true),
            new IndexExpectation("data_db", "standard_skill_tag", "idx_tag_category", "category_id", false),
            new IndexExpectation("data_db", "skill_tag_mapping", "idx_tag_mapping_std", "standard_tag_id", false),
            new IndexExpectation("data_db", "target_enterprise", "uk_target_enterprise", "enterprise_name", true),
            new IndexExpectation("data_db", "tag_merge_order", "uk_tag_merge_code", "merge_code", true),
            new IndexExpectation("course_db", "curriculum", "uk_curriculum", "major_name,academic_year,version_no", true),
            new IndexExpectation("course_db", "course", "uk_course_code", "course_code", true),
            new IndexExpectation("course_db", "course_module", "idx_module_course", "course_id", false),
            new IndexExpectation("course_db", "skill_knowledge_point", "idx_skp_module", "module_id", false),
            new IndexExpectation("course_db", "skill_knowledge_point", "uk_skp_code", "skill_point_code", true),
            new IndexExpectation("course_db", "knowledge_point_tag_rel", "uk_kp_tag",
                    "knowledge_point_id,standard_tag_id", true),
            new IndexExpectation("course_db", "knowledge_point_tag_rel", "idx_kp_tag_std", "standard_tag_id", false),
            new IndexExpectation("course_db", "major_adjustment_suggestion", "idx_sugg_status", "status", false),
            new IndexExpectation("course_db", "major_adjustment_suggestion", "idx_sugg_batch", "batch_id", false),
            new IndexExpectation("course_db", "major_suggestion_batch", "uk_batch_code", "batch_code", true),
            new IndexExpectation("course_db", "major_suggestion_item", "idx_item_sugg", "suggestion_id", false),
            new IndexExpectation("course_db", "course_update_item", "idx_item_sugg", "suggestion_id", false),
            new IndexExpectation("course_db", "course_update_suggestion", "idx_update_status", "status", false),
            new IndexExpectation("course_db", "course_update_suggestion", "idx_update_creator", "created_by", false));

    @BeforeAll
    static void runMigrations() throws Exception {
        try (Connection c = adminConnection(); Statement s = c.createStatement()) {
            // 测试自洁：重建三库与最小权限账号，保证迁移脚本可重复验证（测试环境，不触及生产数据）
            for (String schema : TABLES_BY_SCHEMA.keySet()) {
                s.execute("DROP DATABASE IF EXISTS " + schema);
            }
            for (String account : Arrays.asList("svc_user", "svc_data", "svc_course")) {
                s.execute("DROP USER IF EXISTS '" + account + "'@'%'");
            }
        }
        executeMigration("user_db.sql");
        executeMigration("data_db.sql");
        executeMigration("course_db.sql");
    }

    @Test
    void ddl_shouldCreateAllTablesPerSchema_matchingDbDesignLdm() throws Exception {
        // 完成判据（tasks.md T015/T016）：表定义与 db-design.md 逐表一致，无缺表、无多余表
        try (Connection c = adminConnection()) {
            for (Map.Entry<String, List<String>> entry : TABLES_BY_SCHEMA.entrySet()) {
                Set<String> expected = new TreeSet<>(entry.getValue());
                Set<String> actual = new TreeSet<>(queryColumnValues(c,
                        "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = '"
                                + entry.getKey() + "' AND TABLE_TYPE = 'BASE TABLE'"));
                assertThat(actual)
                        .as("db-design.md#逻辑数据模型：%s 必须逐表一致", entry.getKey())
                        .isEqualTo(expected);
            }
        }
    }

    @Test
    void indexes_shouldMatchDbDesignIndexDesign() throws Exception {
        // db-design.md#索引设计：索引名/列序/唯一性逐项一致
        try (Connection c = adminConnection()) {
            for (IndexExpectation e : EXPECTED_INDEXES) {
                List<String> rows = queryColumnValues(c,
                        "SELECT CONCAT(INDEX_NAME, ':', NON_UNIQUE, ':', GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX))"
                                + " FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = '" + e.schema
                                + "' AND TABLE_NAME = '" + e.table + "' AND INDEX_NAME = '" + e.indexName
                                + "' GROUP BY INDEX_NAME, NON_UNIQUE");
                assertThat(rows)
                        .as("db-design.md#索引设计：%s.%s.%s（列 %s）必须存在且唯一性=%s",
                                e.schema, e.table, e.indexName, e.columns, e.unique)
                        .containsExactly(e.indexName + ":" + (e.unique ? 0 : 1) + ":" + e.columns);
            }
        }
    }

    @Test
    void dedupIndex_mustBeOrdinaryComposite_withoutAnyUniqueOnDedupColumns() throws Exception {
        // [INV-01][REQ-06] 判重键（清洗后公司+清洗后岗位+发布时间）只建普通复合索引；
        // 发布时间缺失视为同一取值、NULL 语义不适配唯一索引，判重在业务层执行（project_memory 判重逻辑不建立唯一索引）
        try (Connection c = adminConnection()) {
            List<String> uniqueIndexesOnDedup = queryColumnValues(c,
                    "SELECT INDEX_NAME FROM information_schema.STATISTICS"
                            + " WHERE TABLE_SCHEMA = 'data_db' AND TABLE_NAME = 'raw_recruitment_record'"
                            + " AND NON_UNIQUE = 0 AND COLUMN_NAME IN"
                            + " ('cleaned_company_name','cleaned_position_name','publish_time')"
                            + " GROUP BY INDEX_NAME HAVING COUNT(DISTINCT COLUMN_NAME) >= 2");
            assertThat(uniqueIndexesOnDedup)
                    .as("[INV-01][REQ-06] 判重列不得建立任何唯一索引（含组合），判重在 Service 层执行")
                    .isEmpty();
            List<String> idxDedupType = queryColumnValues(c,
                    "SELECT NON_UNIQUE FROM information_schema.STATISTICS"
                            + " WHERE TABLE_SCHEMA = 'data_db' AND TABLE_NAME = 'raw_recruitment_record'"
                            + " AND INDEX_NAME = 'idx_dedup' LIMIT 1");
            assertThat(idxDedupType)
                    .as("[INV-01][REQ-06] idx_dedup 必须是普通复合索引（NON_UNIQUE=1）")
                    .containsExactly("1");
        }
    }

    @Test
    void importTaskFk_shouldCascadeDelete_unpublishedStagedRecords() throws Exception {
        // [AC-40][INV-02] 待处理超时=任务+未发布暂存记录一并删除：三条 FK 对 import_task 为 ON DELETE CASCADE
        try (Connection c = adminConnection()) {
            for (String table : Arrays.asList("raw_recruitment_record", "import_field_mapping", "ai_tagging_task")) {
                List<String> rules = queryColumnValues(c,
                        "SELECT DELETE_RULE FROM information_schema.REFERENTIAL_CONSTRAINTS"
                                + " WHERE CONSTRAINT_SCHEMA = 'data_db' AND TABLE_NAME = '" + table
                                + "' AND REFERENCED_TABLE_NAME = 'import_task'");
                assertThat(rules)
                        .as("[AC-40] %s → import_task 必须 ON DELETE CASCADE（数据完整性约束节）", table)
                        .containsExactly("CASCADE");
            }
        }
    }

    @Test
    void salaryCheckConstraints_shouldExist() throws Exception {
        // [REQ-07][AC-41] 薪资三条 CHECK（数据完整性约束节）：非负且下限≤上限
        try (Connection c = adminConnection()) {
            List<String> names = queryColumnValues(c,
                    "SELECT CONSTRAINT_NAME FROM information_schema.TABLE_CONSTRAINTS"
                            + " WHERE CONSTRAINT_SCHEMA = 'data_db' AND TABLE_NAME = 'raw_recruitment_record'"
                            + " AND CONSTRAINT_TYPE = 'CHECK'");
            assertThat(names)
                    .as("[REQ-07][AC-41] 薪资 CHECK 约束必须存在")
                    .containsExactlyInAnyOrder("chk_salary_min", "chk_salary_max", "chk_salary_range");
        }
    }

    @Test
    void minimalPrivilegeAccounts_crossSchemaAccessMustBeDenied() throws Exception {
        // [plan.md#2.1][plan.md#4.2] 独立 schema + 最小权限账号；禁止交叉连接
        Map<String, String> ownSchemaByAccount = new LinkedHashMap<>();
        ownSchemaByAccount.put("svc_user", "user_db");
        ownSchemaByAccount.put("svc_data", "data_db");
        ownSchemaByAccount.put("svc_course", "course_db");
        List<String> tablesBySchemaUser = TABLES_BY_SCHEMA.get("user_db");
        List<String> tablesBySchemaData = TABLES_BY_SCHEMA.get("data_db");
        List<String> tablesBySchemaCourse = TABLES_BY_SCHEMA.get("course_db");

        for (Map.Entry<String, String> entry : ownSchemaByAccount.entrySet()) {
            String account = entry.getKey();
            String ownSchema = entry.getValue();
            String ownTable = ownSchema.equals("user_db") ? tablesBySchemaUser.get(0)
                    : ownSchema.equals("data_db") ? tablesBySchemaData.get(0) : tablesBySchemaCourse.get(0);
            // 本 schema 可访问（最小权限账号可用）
            try (Connection c = DriverManager.getConnection(JDBC_URL, account, SVC_PASSWORD);
                 Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM " + ownSchema + "." + ownTable)) {
                assertThat(rs.next()).isTrue();
            }
            // 其他 schema 一律拒绝（plan.md#4.2 禁止交叉连接）
            for (String otherSchema : TABLES_BY_SCHEMA.keySet()) {
                if (otherSchema.equals(ownSchema)) {
                    continue;
                }
                String otherTable = otherSchema.equals("user_db") ? tablesBySchemaUser.get(0)
                        : otherSchema.equals("data_db") ? tablesBySchemaData.get(0) : tablesBySchemaCourse.get(0);
                try (Connection c = DriverManager.getConnection(JDBC_URL, account, SVC_PASSWORD);
                     Statement s = c.createStatement()) {
                    s.executeQuery("SELECT COUNT(*) FROM " + otherSchema + "." + otherTable);
                    fail("plan.md#4.2 禁止交叉连接：" + account + " 访问 " + otherSchema + " 必须被拒绝");
                } catch (SQLException e) {
                    assertThat(e.getErrorCode())
                            .as("plan.md#4.2：%s 访问 %s 必须 Access denied", account, otherSchema)
                            .isIn(1044, 1142, 1143);
                }
            }
        }
    }

    private static Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
    }

    /** 执行 db/migrations/ 迁移脚本；测试环境渲染账号密码占位符（随机一次性密码，不入库）。 */
    private static void executeMigration(String fileName) throws Exception {
        Path path = Paths.get("..", "db", "migrations", fileName);
        assertThat(path).as("迁移脚本必须存在（tasks.md T016）：" + fileName).exists();
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", SVC_PASSWORD);
        try (Connection c = adminConnection(); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static List<String> queryColumnValues(Connection c, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    private static final class IndexExpectation {

        private final String schema;
        private final String table;
        private final String indexName;
        private final String columns;
        private final boolean unique;

        private IndexExpectation(String schema, String table, String indexName, String columns, boolean unique) {
            this.schema = schema;
            this.table = table;
            this.indexName = indexName;
            this.columns = columns;
            this.unique = unique;
        }
    }
}
