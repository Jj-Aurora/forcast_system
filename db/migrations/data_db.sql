-- Implements: [ARCH-ADR-05] tasks.md T016 — db-design.md#逻辑数据模型（data_db）、#数据完整性约束、
-- plan.md#2.1 微服务职责与数据所有权（数据服务独有数据）、plan.md#4.2 数据库（独立 schema、最小权限账号、禁止交叉连接）
-- 执行方式：CREATE USER 的密码占位符 ${MYSQL_SVC_PASSWORD} 必须在执行前渲染为实际密码
-- （密码只经环境变量注入，不写入文档与版本库，plan.md#4.2）。
-- 该脚本为初装脚本（建库建表），重复执行前需先清理同名对象；幂等重建由 SchemaIsolationTest 验证。

CREATE DATABASE IF NOT EXISTS data_db DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE data_db;

-- upload_session 上传会话（ENTITY-07，REQ-04）
CREATE TABLE upload_session (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    session_code CHAR(20)     NOT NULL COMMENT '会话编码',
    file_name    VARCHAR(255) NOT NULL COMMENT '来源文件名',
    file_size    BIGINT       NULL COMMENT '文件大小（字节）',
    chunk_size   INT          NULL COMMENT '分片大小',
    total_chunks INT          NULL COMMENT '分片总数',
    status       ENUM('UPLOADING','COMPLETED','EXPIRED') NOT NULL COMMENT '上传中/已完成/已过期',
    created_by   BIGINT UNSIGNED NULL COMMENT '创建人（逻辑引用 user）',
    created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_session_code (session_code)
) ENGINE = InnoDB COMMENT = '上传会话（ENTITY-07）';

-- upload_chunk 上传分片（ENTITY-08，REQ-04；UNIQUE(session_id, chunk_no) 断点续传 AC-47）
CREATE TABLE upload_chunk (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    session_id  BIGINT UNSIGNED NOT NULL,
    chunk_no    INT          NOT NULL COMMENT '分片序号',
    checksum    VARCHAR(64)  NULL COMMENT '分片校验和',
    received_at DATETIME     NULL COMMENT '接收时刻',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY idx_chunk_session (session_id, chunk_no),
    CONSTRAINT fk_chunk_session FOREIGN KEY (session_id) REFERENCES upload_session (id)
) ENGINE = InnoDB COMMENT = '上传分片（ENTITY-08）';

-- import_task 导入任务（ENTITY-09，REQ-04/07、INV-10 六态任务）
CREATE TABLE import_task (
    id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    task_code           CHAR(20)     NOT NULL COMMENT '任务编码',
    upload_session_id   BIGINT UNSIGNED NOT NULL,
    file_name           VARCHAR(255) NULL COMMENT '来源文件',
    file_size           BIGINT       NULL COMMENT '来源文件大小',
    status              ENUM('QUEUED','PENDING','PROCESSED','ANALYZING','COMPLETED','FAILED') NOT NULL
                        COMMENT '排队中/待处理/已处理/分析中/已完成/失败（六态，REQ-04、INV-10）',
    pending_at          DATETIME     NULL COMMENT '进入待处理的时刻，2 小时超时删除起点（AC-40）',
    confirmed_by        BIGINT UNSIGNED NULL COMMENT '人工确认人（逻辑引用 user）',
    confirmed_at        DATETIME     NULL COMMENT '人工确认时刻',
    completed_at        DATETIME     NULL COMMENT '正式导入完成时刻',
    diagnostic          TEXT         NULL COMMENT '失败诊断（显式暴露，INV-07）',
    version             INT          NOT NULL DEFAULT 1 COMMENT '乐观锁版本（plan.md#3.5 ImportTaskView.version）',
    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_code (task_code),
    INDEX idx_task_status_pending (status, pending_at),
    CONSTRAINT fk_import_task_session FOREIGN KEY (upload_session_id) REFERENCES upload_session (id)
) ENGINE = InnoDB COMMENT = '导入任务（ENTITY-09）';

-- raw_recruitment_record 原始招聘记录（ENTITY-10，REQ-04/06；INV-01/02 原始不可覆盖、判重业务层执行）
CREATE TABLE raw_recruitment_record (
    id                        BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    task_id                   BIGINT UNSIGNED NOT NULL,
    row_no                    INT          NULL COMMENT '来源行序（同任务判重"先出现者"依据，REQ-06）',
    company_name              VARCHAR(200) NOT NULL COMMENT '企业名称原值',
    cleaned_company_name      VARCHAR(200) NULL COMMENT '企业名称基础清洗值（REQ-06）',
    position_name             VARCHAR(200) NOT NULL COMMENT '岗位名称原值',
    cleaned_position_name     VARCHAR(200) NULL COMMENT '岗位名称基础清洗值（REQ-06）',
    publish_time              DATETIME     NULL COMMENT '发布时间；缺失=判重视为同一取值（REQ-06）',
    salary_text               VARCHAR(100) NULL COMMENT '待遇原值',
    salary_min                DECIMAL(12,2) NULL COMMENT '薪资下限（由待遇解析）',
    salary_max                DECIMAL(12,2) NULL COMMENT '薪资上限（由待遇解析）',
    city                      VARCHAR(50)  NULL COMMENT '城市（数据范围归属、区域对比）',
    education                 VARCHAR(50)  NULL COMMENT '学历要求',
    experience                VARCHAR(50)  NULL COMMENT '经验要求',
    jd_text                   MEDIUMTEXT   NULL COMMENT '岗位 JD（分类与打标输入）',
    related_company_name      VARCHAR(200) NULL COMMENT '关联公司名称（原值，仅保留，不参与判重）',
    work_region               VARCHAR(100) NULL COMMENT '工作地点所在区域（原值，仅保留）',
    department                VARCHAR(100) NULL COMMENT '所属部门（原值，仅保留）',
    welfare                   VARCHAR(500) NULL COMMENT '福利（原值，仅保留）',
    subordinate_count         VARCHAR(50)  NULL COMMENT '下属人数（原文本保留）',
    age_requirement           VARCHAR(50)  NULL COMMENT '年龄要求（原值，仅保留）',
    language_requirement      VARCHAR(100) NULL COMMENT '语言要求（原值，仅保留）',
    job_type                  VARCHAR(50)  NULL COMMENT '职位类型（原值，区别于 AI 岗位族归类 job_family）',
    major_requirement         VARCHAR(200) NULL COMMENT '专业要求（原值，仅保留）',
    gender_requirement        VARCHAR(20)  NULL COMMENT '性别要求（原值，仅保留）',
    company_intro             VARCHAR(1000) NULL COMMENT '公司简介（原值，仅保留）',
    company_size              VARCHAR(50)  NULL COMMENT '公司规模（原值，仅保留）',
    company_address           VARCHAR(200) NULL COMMENT '公司地址（原值，仅保留）',
    industry                  VARCHAR(100) NULL COMMENT '行业（原值，仅保留）',
    job_status                VARCHAR(50)  NULL COMMENT '职位状态（原值，仅保留）',
    recruitment_req           VARCHAR(500) NULL COMMENT '招聘需求（原值，仅保留）',
    missing_fields            VARCHAR(100) NULL COMMENT '缺失字段标记（薪资/发布时间等，AC-41）',
    is_duplicate              TINYINT(1) NOT NULL DEFAULT 0 COMMENT '重复标记（INV-01）',
    duplicate_of_id           BIGINT UNSIGNED NULL COMMENT '先出现者记录 ID（逻辑引用本表）',
    is_discarded              TINYINT(1) NOT NULL DEFAULT 0 COMMENT '废弃标记（INV-08）',
    discarded_at              DATETIME     NULL COMMENT '废弃时刻（90 天清理起点）',
    is_formal                 TINYINT(1) NOT NULL DEFAULT 0 COMMENT '正式导入后置 1（REQ-28）',
    job_family                VARCHAR(50)  NULL COMMENT '岗位族归类（AI 打标，REQ-20）',
    software_category         ENUM('SOFTWARE_DEV','DATA_AI','TEST_OPS','OTHER') NULL COMMENT '软件三类+其他（REQ-20）',
    is_ai_collaborative       TINYINT(1) NULL COMMENT 'AI 协同岗位标记，不可人工修正（INV-04）',
    enterprise_track          TINYINT(1) NULL COMMENT '软数智云企业标记 1=是/0=否/NULL=未判定，不可人工修正（INV-04）',
    created_at                DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    -- 判重组合索引：普通复合索引加速批量比对，不建唯一索引（INV-01/REQ-06；发布时间缺失视为同一取值，判重在业务层执行）
    INDEX idx_dedup (cleaned_company_name, cleaned_position_name, publish_time),
    INDEX idx_record_task (task_id),
    INDEX idx_record_formal (is_formal, is_duplicate, is_discarded, city),
    INDEX idx_record_publish (publish_time),
    CONSTRAINT fk_record_task FOREIGN KEY (task_id) REFERENCES import_task (id) ON DELETE CASCADE,
    CONSTRAINT chk_salary_min CHECK (salary_min IS NULL OR salary_min >= 0),
    CONSTRAINT chk_salary_max CHECK (salary_max IS NULL OR salary_max >= 0),
    CONSTRAINT chk_salary_range CHECK (salary_min IS NULL OR salary_max IS NULL OR salary_min <= salary_max)
) ENGINE = InnoDB COMMENT = '原始招聘记录（ENTITY-10）';

-- import_field_mapping 导入字段映射（ENTITY-11，REQ-05；UNIQUE(task_id, source_field)）
CREATE TABLE import_field_mapping (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    task_id      BIGINT UNSIGNED NOT NULL,
    source_field VARCHAR(100) NOT NULL COMMENT '来源文件字段（表头）',
    target_field VARCHAR(100) NULL COMMENT '系统字段（取值限"来源字段映射规范"词表）；NULL=未映射（plan.md#3.4 翻译表）',
    match_type   ENUM('CACHE','EXACT','DICT','AI_SEMANTIC','MANUAL') NULL
                 COMMENT '缓存/完全/字典/AI 语义/人工匹配；NULL=无匹配（用户裁决 2026-11-26）',
    confidence   DECIMAL(5,2) NULL COMMENT 'AI 语义匹配置信度 0~100%',
    status       ENUM('PENDING','CONFIRMED','UNMAPPED') NOT NULL COMMENT '待确认/已确认/未映射',
    diagnostic   TEXT NULL COMMENT '行级诊断（如系统字段重复映射），显式暴露',
    created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY idx_mapping_task (task_id, source_field),
    CONSTRAINT fk_mapping_task FOREIGN KEY (task_id) REFERENCES import_task (id) ON DELETE CASCADE
) ENGINE = InnoDB COMMENT = '导入字段映射（ENTITY-11）';

-- ai_tagging_task AI 打标子任务（ENTITY-12，REQ-08、INV-09/17；UNIQUE(task_id, tag_type) 幂等重试）
CREATE TABLE ai_tagging_task (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    task_id     BIGINT UNSIGNED NOT NULL,
    tag_type    VARCHAR(30) NOT NULL COMMENT 'SKILL_EXTRACT_MAP/AI_COLLABORATIVE/ENTERPRISE_TRACK/JOB_FAMILY',
    status      VARCHAR(20) NOT NULL COMMENT 'PENDING/RUNNING/SUCCESS/FAILED（INV-09）',
    retry_count INT NOT NULL DEFAULT 0 COMMENT '重试次数（INV-17）',
    diagnostic  TEXT NULL COMMENT '失败诊断（显式暴露，INV-07）',
    started_at  DATETIME NULL COMMENT '执行开始时刻',
    finished_at DATETIME NULL COMMENT '执行结束时刻',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tagging_task_type (task_id, tag_type),
    CONSTRAINT fk_tagging_task FOREIGN KEY (task_id) REFERENCES import_task (id) ON DELETE CASCADE
) ENGINE = InnoDB COMMENT = 'AI 打标子任务（ENTITY-12）';

-- raw_skill_tag 原始技能标签（ENTITY-13，REQ-18、INV-03 按记录保存、不去重）
CREATE TABLE raw_skill_tag (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    record_id  BIGINT UNSIGNED NOT NULL COMMENT '所属原始记录',
    tag_text   VARCHAR(200) NOT NULL COMMENT '原始技能标签文本',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_raw_tag_record (record_id),
    INDEX idx_raw_tag_text (tag_text),
    CONSTRAINT fk_raw_tag_record FOREIGN KEY (record_id) REFERENCES raw_recruitment_record (id)
) ENGINE = InnoDB COMMENT = '原始技能标签（ENTITY-13）';

-- skill_tag_category 标签分类（ENTITY-15，REQ-19 五类固定）
CREATE TABLE skill_tag_category (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    category_name VARCHAR(50) NOT NULL COMMENT '分类名',
    sort_no       INT NULL COMMENT '排序号',
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_category_name (category_name)
) ENGINE = InnoDB COMMENT = '标签分类（ENTITY-15）';

-- standard_skill_tag 标准技能标签（ENTITY-14，REQ-19、INV-18 合并后停用）
CREATE TABLE standard_skill_tag (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    tag_name    VARCHAR(50) NOT NULL COMMENT '标签名',
    category_id BIGINT UNSIGNED NOT NULL,
    status      VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED（INV-18）',
    created_by  BIGINT UNSIGNED NULL COMMENT '创建人（逻辑引用 user）',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_name (tag_name),
    INDEX idx_tag_category (category_id),
    CONSTRAINT fk_tag_category FOREIGN KEY (category_id) REFERENCES skill_tag_category (id)
) ENGINE = InnoDB COMMENT = '标准技能标签（ENTITY-14）';

-- skill_tag_mapping 标签映射（ENTITY-16，多对一裁决：一原始标签只映射一标准标签）
CREATE TABLE skill_tag_mapping (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    raw_tag_id      BIGINT UNSIGNED NOT NULL,
    standard_tag_id BIGINT UNSIGNED NOT NULL,
    mapped_by       VARCHAR(10) NOT NULL DEFAULT 'AI' COMMENT 'AI/MANUAL（REQ-19）',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_mapping_raw (raw_tag_id),
    INDEX idx_tag_mapping_std (standard_tag_id),
    CONSTRAINT fk_tag_mapping_raw FOREIGN KEY (raw_tag_id) REFERENCES raw_skill_tag (id),
    CONSTRAINT fk_tag_mapping_std FOREIGN KEY (standard_tag_id) REFERENCES standard_skill_tag (id)
) ENGINE = InnoDB COMMENT = '标签映射（ENTITY-16）';

-- target_enterprise 目标企业（ENTITY-17，REQ-10；软数智云归属 AI 异步判定，INV-04/09）
CREATE TABLE target_enterprise (
    id                       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    enterprise_name          VARCHAR(200) NOT NULL COMMENT '企业名称（基础清洗后）',
    source                   ENUM('MANUAL','IMPORT') NOT NULL COMMENT '手工/导入',
    status                   VARCHAR(20) NULL COMMENT '状态',
    created_by               BIGINT UNSIGNED NULL COMMENT '维护人（逻辑引用 user）',
    is_soft_data_intel_cloud TINYINT(1) NULL
                             COMMENT 'AI 异步判定是否软数智云：1=是/0=否/NULL=未判定；不可人工修正（INV-04）',
    version                  INT NOT NULL DEFAULT 1 COMMENT '乐观锁（版本防并发覆盖，plan.md#3.3 DELETE 版本 409；文档补全 2026-12-03）',
    created_at               DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at               DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_target_enterprise (enterprise_name)
) ENGINE = InnoDB COMMENT = '目标企业（ENTITY-17）';

-- data_audit_record 数据操作审计（ENTITY-18，REQ-29/30、INV-18；无 FK，操作人删除后审计保留）
CREATE TABLE data_audit_record (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id     BIGINT UNSIGNED NULL COMMENT '操作人（逻辑引用 user，删除后审计保留）',
    username    VARCHAR(50) NULL COMMENT '操作人账号快照',
    action      VARCHAR(100) NOT NULL COMMENT '操作动作（标签合并、目标企业维护等）',
    target_type VARCHAR(50) NULL COMMENT '操作对象类型',
    target_id   BIGINT NULL COMMENT '操作对象 ID',
    detail      JSON NULL COMMENT '操作明细',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_audit_user_time (user_id, created_at),
    INDEX idx_audit_time (created_at)
) ENGINE = InnoDB COMMENT = '数据操作审计（ENTITY-18）';

-- tag_merge_order 标签合并单（ENTITY-31，REQ-19/AC-46/INV-18；plan.md#2.7 合并单持久化进度、按 mergeId 幂等）
-- 文档补全待评审（2026-12-03 用户授权）：db-design.md ENTITY-31 同步补录
CREATE TABLE tag_merge_order (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    merge_code      CHAR(20)     NOT NULL COMMENT '合并单编码（API 对外为 mergeId，幂等键）',
    source_tag_ids  VARCHAR(500) NOT NULL COMMENT '源标准技能标签 ID 清单（逗号分隔；最终提交前保持启用，INV-18）',
    target_tag_id   BIGINT UNSIGNED NOT NULL COMMENT '保留标准技能标签（逻辑引用 standard_skill_tag）',
    status          VARCHAR(20)  NOT NULL COMMENT 'PENDING/IN_PROGRESS/SUCCEEDED/FAILED（FAILED 可重试）',
    course_step     VARCHAR(20)  NOT NULL COMMENT '课程关联迁移步骤（课程服务幂等执行）：PENDING/SUCCEEDED',
    local_step      VARCHAR(20)  NOT NULL COMMENT '岗位映射迁移步骤（本地事务）：PENDING/SUCCEEDED',
    diagnostic      TEXT         NULL COMMENT '失败诊断（显式暴露，INV-07）',
    created_by      BIGINT UNSIGNED NULL COMMENT '发起人（逻辑引用 user）',
    version         INT          NOT NULL DEFAULT 1 COMMENT '乐观锁（重试接口版本，plan.md#3.3 409）',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_merge_code (merge_code)
) ENGINE = InnoDB COMMENT = '标签合并单（ENTITY-31）';

-- 最小权限账号（plan.md#4.2 数据库：独立 schema 和最小权限账号；禁止交叉连接）
-- 密码占位符 ${MYSQL_SVC_PASSWORD} 由执行器渲染（密码不写入版本库，plan.md#4.2）
CREATE USER IF NOT EXISTS 'svc_data'@'%' IDENTIFIED BY '${MYSQL_SVC_PASSWORD}';
GRANT ALL PRIVILEGES ON data_db.* TO 'svc_data'@'%';
