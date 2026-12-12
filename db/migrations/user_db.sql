-- Implements: [ARCH-ADR-05] tasks.md T016 — db-design.md#逻辑数据模型（user_db）、
-- plan.md#2.1 微服务职责与数据所有权（用户服务独有数据）、plan.md#4.2 数据库（独立 schema、最小权限账号、禁止交叉连接）
-- 执行方式：CREATE USER 的密码占位符 ${MYSQL_SVC_PASSWORD} 必须在执行前渲染为实际密码
-- （密码只经环境变量注入，不写入文档与版本库，plan.md#4.2）。
-- 该脚本为初装脚本（建库建表），重复执行前需先清理同名对象；幂等重建由 SchemaIsolationTest 验证。

CREATE DATABASE IF NOT EXISTS user_db DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE user_db;

-- sys_user 用户（ENTITY-01，REQ-01）
CREATE TABLE sys_user (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    username      VARCHAR(50)  NOT NULL COMMENT '登录账号（工号/统一认证账号，单一账号字段）',
    password_hash VARCHAR(255) NOT NULL COMMENT '仅存密码哈希，不存明文',
    real_name     VARCHAR(50)  NULL COMMENT '姓名',
    department    VARCHAR(100) NULL COMMENT '所属部门',
    city          VARCHAR(50)  NULL COMMENT '所在城市',
    status        TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用',
    version       INT          NOT NULL DEFAULT 1 COMMENT '乐观锁（修改用户版本防并发覆盖，plan.md#3.3 用户资料、角色、版本）',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username)
) ENGINE = InnoDB COMMENT = '用户（ENTITY-01）';

-- 已建库补列（T406-⑦，plan.md#3.3 修改用户版本防并发覆盖）：
-- ALTER TABLE sys_user ADD COLUMN version INT NOT NULL DEFAULT 1 COMMENT '乐观锁（修改用户版本防并发覆盖）' AFTER status;

-- sys_role 角色（ENTITY-02，REQ-01 六类固定角色）
CREATE TABLE sys_role (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    role_code       VARCHAR(30) NOT NULL COMMENT 'SYSTEM_ADMIN/SUPER_ADMIN/AUDITOR/TEACHER/DATA_ANALYST/PROGRAM_DIRECTOR',
    role_name       VARCHAR(30) NOT NULL COMMENT '六类固定角色名',
    data_scope_code VARCHAR(30) NOT NULL COMMENT 'SYSTEM_ONLY/LOCAL_PUBLIC/LOCAL_REGION_READONLY/AUTHORIZED/GLOBAL',
    created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_code (role_code)
) ENGINE = InnoDB COMMENT = '角色（ENTITY-02）';

-- 六类固定角色种子（REQ-01 六类固定角色，spec.md#用户与角色；T406-① 词表=plan.md#3.5 Role 逐字）
-- data_scope_code 词表：SYSTEM_ONLY/LOCAL_PUBLIC/LOCAL_REGION_READONLY/AUTHORIZED/GLOBAL（spec.md#REQ-02 数据范围）
INSERT INTO sys_role (role_code, role_name, data_scope_code) VALUES
    ('SYSTEM_ADMIN',      '系统管理员', 'SYSTEM_ONLY'),
    ('SUPER_ADMIN',       '超级管理员', 'GLOBAL'),
    ('TEACHER',           '教师',     'LOCAL_PUBLIC'),
    ('DATA_ANALYST',      '数据分析员', 'AUTHORIZED'),
    ('PROGRAM_DIRECTOR',  '专业负责人', 'GLOBAL'),
    ('AUDITOR',           '审计员',    'LOCAL_REGION_READONLY');

-- sys_user_role 用户角色关联（REL-01，UNIQUE(user_id, role_id)）
CREATE TABLE sys_user_role (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id    BIGINT UNSIGNED NOT NULL,
    role_id    BIGINT UNSIGNED NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_role (user_id, role_id),
    CONSTRAINT fk_user_role_user FOREIGN KEY (user_id) REFERENCES sys_user (id),
    CONSTRAINT fk_user_role_role FOREIGN KEY (role_id) REFERENCES sys_role (id)
) ENGINE = InnoDB COMMENT = '用户角色关联（REL-01）';

-- sys_permission 权限（ENTITY-03，REQ-01）
CREATE TABLE sys_permission (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    perm_code  VARCHAR(50) NOT NULL COMMENT '权限编码',
    perm_name  VARCHAR(50) NOT NULL COMMENT '权限名',
    perm_type  VARCHAR(20) NOT NULL COMMENT 'MENU/API',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_perm_code (perm_code)
) ENGINE = InnoDB COMMENT = '权限（ENTITY-03）';

-- sys_role_permission 角色权限关联（UNIQUE(role_id, permission_id)，REQ-01 固定矩阵）
CREATE TABLE sys_role_permission (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    role_id       BIGINT UNSIGNED NOT NULL,
    permission_id BIGINT UNSIGNED NOT NULL,
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_permission (role_id, permission_id),
    CONSTRAINT fk_role_permission_role FOREIGN KEY (role_id) REFERENCES sys_role (id),
    CONSTRAINT fk_role_permission_perm FOREIGN KEY (permission_id) REFERENCES sys_permission (id)
) ENGINE = InnoDB COMMENT = '角色权限关联（REQ-01）';

-- sys_system_config 系统参数（ENTITY-04，REQ-03）
CREATE TABLE sys_system_config (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    config_key   VARCHAR(50)  NOT NULL COMMENT '参数键',
    config_value VARCHAR(500) NULL COMMENT '参数值',
    description  VARCHAR(200) NULL COMMENT '说明',
    updated_by   BIGINT UNSIGNED NULL COMMENT '更新人（逻辑引用 sys_user.id）',
    version      INT           NOT NULL DEFAULT 1 COMMENT '乐观锁（版本防并发覆盖，用户裁决 2026-11-30）',
    created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_config_key (config_key)
) ENGINE = InnoDB COMMENT = '系统参数（ENTITY-04）';

-- 已建库补列（用户裁决 2026-11-30，tasks.md T046 版本防并发覆盖）：
-- ALTER TABLE sys_system_config ADD COLUMN version INT NOT NULL DEFAULT 1 COMMENT '乐观锁（版本防并发覆盖）' AFTER updated_by;

-- sys_region_city 长三角城市清单（ENTITY-30，REQ-02，用户裁决 2026-11-27 独立表）
CREATE TABLE sys_region_city (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    city_name  VARCHAR(50) NOT NULL COMMENT '城市名',
    is_default TINYINT NOT NULL DEFAULT 0 COMMENT '1=默认清单（沪苏浙皖主要城市）',
    status     TINYINT NOT NULL DEFAULT 1 COMMENT '启用/停用',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_city_name (city_name)
) ENGINE = InnoDB COMMENT = '长三角城市清单（ENTITY-30）';

-- sys_audit_record 审计记录-用户服务分片（ENTITY-05，REQ-29；用户删除后审计保留，无 FK）
CREATE TABLE sys_audit_record (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id     BIGINT UNSIGNED NULL COMMENT '操作人（逻辑引用 sys_user.id，用户删除后审计保留）',
    username    VARCHAR(50) NULL COMMENT '操作人账号快照',
    audit_type  ENUM('LOGIN','LOGOUT','SYSTEM_OP') NOT NULL COMMENT 'REQ-29',
    action      VARCHAR(100) NOT NULL COMMENT '操作动作',
    target_type VARCHAR(50) NULL COMMENT '操作对象类型',
    target_id   BIGINT NULL COMMENT '操作对象 ID',
    detail      JSON NULL COMMENT '操作明细',
    ip          VARCHAR(45) NULL COMMENT '登录/操作来源（AC-37）',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_audit_user_time (user_id, created_at),
    INDEX idx_audit_time (created_at)
) ENGINE = InnoDB COMMENT = '审计记录-用户服务分片（ENTITY-05）';

-- sys_scheduled_task 调度任务（ENTITY-06，REQ-03）
CREATE TABLE sys_scheduled_task (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    task_code     VARCHAR(50)  NOT NULL COMMENT '调度编码',
    task_name     VARCHAR(100) NOT NULL COMMENT '任务名',
    schedule_expr VARCHAR(50)  NOT NULL COMMENT '调度表达式',
    status        VARCHAR(20)  NOT NULL COMMENT '状态',
    version       INT NOT NULL DEFAULT 1,
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_scheduled_task_code (task_code)
) ENGINE = InnoDB COMMENT = '调度任务（ENTITY-06）';

-- sys_model_access 模型接入登记（ENTITY-32，REQ-32；用户裁决 2026-12-12：元数据登记、API Key 不入库）
CREATE TABLE sys_model_access (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    model_name  VARCHAR(100) NOT NULL COMMENT '模型名称',
    provider    VARCHAR(50)  NOT NULL COMMENT '服务商',
    access_mode VARCHAR(30)  NOT NULL DEFAULT 'API' COMMENT '接入方式（API 接口）',
    base_url    VARCHAR(255) NULL COMMENT 'API Base URL（登记参考，实际调用地址由 ai-service 环境变量持有）',
    status      TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用',
    remark      VARCHAR(255) NULL COMMENT '备注（用途/计费/联系人）',
    version     INT          NOT NULL DEFAULT 1 COMMENT '乐观锁（版本防并发覆盖）',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_model_name (model_name)
) ENGINE = InnoDB COMMENT = '模型接入登记（ENTITY-32）';

-- 预置登记当前实际接入模型（REQ-32 台账初始数据；API Key 不入库，由 ai-service 环境变量持有）
INSERT INTO sys_model_access (model_name, provider, access_mode, base_url, status, remark) VALUES
    ('mimo-v2.6-pro', '小米 MiMo', 'API', 'https://token-plan-cn.xiaomimimo.com/v1/chat/completions', 1, '当前实际接入模型');

-- 最小权限账号（plan.md#4.2 数据库：独立 schema 和最小权限账号；禁止交叉连接）
-- 密码占位符 ${MYSQL_SVC_PASSWORD} 由执行器渲染（密码不写入版本库，plan.md#4.2）
CREATE USER IF NOT EXISTS 'svc_user'@'%' IDENTIFIED BY '${MYSQL_SVC_PASSWORD}';
GRANT ALL PRIVILEGES ON user_db.* TO 'svc_user'@'%';
