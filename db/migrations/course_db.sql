-- Implements: [ARCH-ADR-05] tasks.md T016 — db-design.md#逻辑数据模型（course_db）、
-- plan.md#2.1 微服务职责与数据所有权（课程服务独有数据）、plan.md#4.2 数据库（独立 schema、最小权限账号、禁止交叉连接）
-- 执行方式：CREATE USER 的密码占位符 ${MYSQL_SVC_PASSWORD} 必须在执行前渲染为实际密码
-- （密码只经环境变量注入，不写入文档与版本库，plan.md#4.2）。
-- 该脚本为初装脚本（建库建表），重复执行前需先清理同名对象；幂等重建由 SchemaIsolationTest 验证。

CREATE DATABASE IF NOT EXISTS course_db DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE course_db;

-- curriculum 课程体系（ENTITY-19，REQ-21；UNIQUE(major_name, academic_year, version_no)）
CREATE TABLE curriculum (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    major_name    VARCHAR(100) NOT NULL COMMENT '专业名称',
    academic_year VARCHAR(20)  NOT NULL COMMENT '学年',
    version_no    VARCHAR(20)  NOT NULL COMMENT '版本号',
    remark        VARCHAR(500) NULL COMMENT '备注',
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' COMMENT '状态（ACTIVE=已生效，DELETED=已删除，软删除）',
    created_by    BIGINT UNSIGNED NULL COMMENT '创建人（逻辑引用 user）',
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_curriculum (major_name, academic_year, version_no)
) ENGINE = InnoDB COMMENT = '课程体系（ENTITY-19）';

-- course 课程（ENTITY-20，REQ-21）
CREATE TABLE course (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    curriculum_id  BIGINT UNSIGNED NOT NULL,
    course_name    VARCHAR(100) NOT NULL COMMENT '课程名',
    course_code    VARCHAR(50)  NOT NULL COMMENT '课程编码',
    catalog        VARCHAR(200) NULL COMMENT '目录',
    semester       VARCHAR(20)  NULL COMMENT '开课学期',
    credit         DECIMAL(3,1) NULL COMMENT '学分',
    hours          INT          NULL COMMENT '学时',
    owner_user_id  BIGINT UNSIGNED NULL COMMENT '负责人（逻辑引用 user_db.sys_user.id）',
    objective      TEXT         NULL COMMENT '课程定位与能力目标（与课程大纲分列，REQ-21）',
    syllabus       MEDIUMTEXT   NULL COMMENT '课程大纲（与课程定位与能力目标分列）',
    is_new         TINYINT(1) NOT NULL DEFAULT 0 COMMENT '新增标记（AC-34）',
    created_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_course_code (course_code),
    CONSTRAINT fk_course_curriculum FOREIGN KEY (curriculum_id) REFERENCES curriculum (id)
) ENGINE = InnoDB COMMENT = '课程（ENTITY-20）';

-- course_module 课程模块（ENTITY-21，REQ-21）
CREATE TABLE course_module (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    course_id   BIGINT UNSIGNED NOT NULL COMMENT '所属课程',
    module_name VARCHAR(100) NOT NULL COMMENT '模块名',
    sort_no     INT NULL COMMENT '排序号',
    is_new      TINYINT(1) NOT NULL DEFAULT 0 COMMENT '新增标记（AC-34）',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_module_course (course_id),
    CONSTRAINT fk_module_course FOREIGN KEY (course_id) REFERENCES course (id)
) ENGINE = InnoDB COMMENT = '课程模块（ENTITY-21）';

-- skill_knowledge_point 技能知识点（ENTITY-22，REQ-22、INV-06）
CREATE TABLE skill_knowledge_point (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    module_id        BIGINT UNSIGNED NOT NULL COMMENT '所属模块',
    skill_point_code VARCHAR(50)  NOT NULL COMMENT '技能点编码',
    name             VARCHAR(200) NOT NULL COMMENT '知识技能点名称（单字段，不拆分）',
    ability_goal     VARCHAR(500) NULL COMMENT '能力目标',
    is_new           TINYINT(1) NOT NULL DEFAULT 0 COMMENT '新增标记（AC-34）',
    created_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_skp_code (skill_point_code),
    INDEX idx_skp_module (module_id),
    CONSTRAINT fk_skp_module FOREIGN KEY (module_id) REFERENCES course_module (id)
) ENGINE = InnoDB COMMENT = '技能知识点（ENTITY-22）';

-- knowledge_point_tag_rel 知识点标签关联（ENTITY-23/REL-12，REQ-22/27、INV-06；standard_tag_id 逻辑引用 data_db）
CREATE TABLE knowledge_point_tag_rel (
    id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    knowledge_point_id BIGINT UNSIGNED NOT NULL,
    standard_tag_id    BIGINT UNSIGNED NOT NULL COMMENT '类型化逻辑引用 data_db.standard_skill_tag.id（跨服务无 FK）',
    created_at         DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_kp_tag (knowledge_point_id, standard_tag_id),
    INDEX idx_kp_tag_std (standard_tag_id),
    CONSTRAINT fk_kp_tag_skp FOREIGN KEY (knowledge_point_id) REFERENCES skill_knowledge_point (id)
) ENGINE = InnoDB COMMENT = '知识点标签关联（ENTITY-23）';

-- major_suggestion_batch 建议生成批次（ENTITY-29，REQ-24、用户裁决 2026-11-26）
CREATE TABLE major_suggestion_batch (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    batch_code      VARCHAR(30)  NOT NULL COMMENT '生成批次编码',
    curriculum_id   BIGINT UNSIGNED NOT NULL COMMENT '目标课程体系（学年+版本号）',
    analysis_period VARCHAR(20)  NOT NULL COMMENT '分析依据周期（如 2026 Q1-Q2）',
    scope           VARCHAR(100) NOT NULL COMMENT '建议范围勾选（专业方向/课程内容/知识技能点，逗号分隔组码）',
    remark          VARCHAR(500) NULL COMMENT '补充说明（生成引导语）',
    sample_count    BIGINT       NULL COMMENT '分析样本数',
    created_by      BIGINT UNSIGNED NULL COMMENT '发起人（逻辑引用 user）',
    task_status     VARCHAR(20)  NOT NULL COMMENT 'RUNNING/SUCCEEDED/FAILED（异步生成，INV-09）',
    ai_diagnostic   TEXT         NULL COMMENT '生成失败诊断（显式暴露，INV-07）',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_batch_code (batch_code),
    CONSTRAINT fk_batch_curriculum FOREIGN KEY (curriculum_id) REFERENCES curriculum (id)
) ENGINE = InnoDB COMMENT = '建议生成批次（ENTITY-29）';

-- major_adjustment_suggestion 专业调整建议（ENTITY-24，REQ-24/25、状态机裁决 2026-11-25）
CREATE TABLE major_adjustment_suggestion (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    batch_id          BIGINT UNSIGNED NOT NULL COMMENT '生成批次',
    suggestion_code   VARCHAR(30)  NULL COMMENT '建议编号（如 ADJ-2027-01）',
    recommended_type  VARCHAR(30)  NOT NULL COMMENT '建议范围（一卡一范围）：专业方向/课程内容/知识技能点',
    priority          VARCHAR(10)  NULL COMMENT 'HIGH/MEDIUM/LOW',
    title             VARCHAR(200) NOT NULL COMMENT '建议标题',
    description       TEXT         NULL COMMENT '建议描述',
    basis_summary     VARCHAR(500) NULL COMMENT '依据摘要指标（列表展示用）',
    responsible_unit  VARCHAR(100) NULL COMMENT '责任单位',
    target_grade      VARCHAR(20)  NULL COMMENT '目标年级',
    affected_desc     VARCHAR(200) NULL COMMENT '影响范围描述',
    basis_source      VARCHAR(500) NULL COMMENT '依据来源',
    ai_confidence     DECIMAL(5,2) NULL COMMENT '模型置信度（%）',
    source_import_id  BIGINT UNSIGNED NULL COMMENT '快照来源导入批次（逻辑引用 data_db.import_task.id，INV-11）',
    status            ENUM('PENDING_UPDATE','EFFECTIVE','NOT_ADOPTED') NOT NULL COMMENT '待更新/已生效/不采纳',
    snapshot_json     JSON         NULL COMMENT '依据快照（只写不查，INV-11）',
    ai_diagnostic     TEXT         NULL COMMENT 'AI 生成诊断（依据不足时显式）',
    version           INT NOT NULL DEFAULT 1 COMMENT '乐观锁（plan.md 事务表）',
    review_comment    VARCHAR(500) NULL COMMENT '采纳/不采纳意见（AC-31）',
    reviewed_by       BIGINT UNSIGNED NULL COMMENT '专业负责人（逻辑引用 user）',
    reviewed_at       DATETIME     NULL COMMENT '评审时刻',
    created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_suggestion_code (suggestion_code),
    INDEX idx_sugg_status (status),
    INDEX idx_sugg_batch (batch_id),
    CONSTRAINT fk_sugg_batch FOREIGN KEY (batch_id) REFERENCES major_suggestion_batch (id)
) ENGINE = InnoDB COMMENT = '专业调整建议（ENTITY-24）';

-- major_suggestion_item 专业调整建议项（ENTITY-25，REQ-25 明细表）
CREATE TABLE major_suggestion_item (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    suggestion_id     BIGINT UNSIGNED NOT NULL,
    target_type       VARCHAR(30) NULL COMMENT '变更对象类型',
    target_id         BIGINT      NULL COMMENT '类型化逻辑引用',
    change_payload    JSON        NULL COMMENT '变更内容',
    impact_assessment VARCHAR(1000) NULL COMMENT '调整影响（AC-30）',
    basis_ref         VARCHAR(100) NULL COMMENT '依据在快照中的定位（INV-11）',
    created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_item_sugg (suggestion_id),
    CONSTRAINT fk_msi_suggestion FOREIGN KEY (suggestion_id) REFERENCES major_adjustment_suggestion (id)
) ENGINE = InnoDB COMMENT = '专业调整建议项（ENTITY-25）';

-- course_update_suggestion 课程更新建议（ENTITY-26，REQ-26）
CREATE TABLE course_update_suggestion (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    suggestion_code VARCHAR(30)  NULL COMMENT '建议编码',
    status          VARCHAR(20)  NOT NULL COMMENT 'PENDING/EFFECTIVE/REJECTED/ABANDONED（REQ-26）',
    created_by      BIGINT UNSIGNED NULL COMMENT '提交教师（逻辑引用 user）',
    version         INT NOT NULL DEFAULT 1 COMMENT '乐观锁',
    review_comment  VARCHAR(500) NULL COMMENT '审批意见（AC-33）',
    reviewed_by     BIGINT UNSIGNED NULL COMMENT '专业负责人（逻辑引用 user）',
    reviewed_at     DATETIME     NULL COMMENT '审批时刻',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_update_suggestion_code (suggestion_code),
    INDEX idx_update_status (status),
    INDEX idx_update_creator (created_by)
) ENGINE = InnoDB COMMENT = '课程更新建议（ENTITY-26）';

-- course_update_item 课程更新变更项（ENTITY-27，REQ-26）
CREATE TABLE course_update_item (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    suggestion_id  BIGINT UNSIGNED NOT NULL,
    change_type    VARCHAR(10) NOT NULL COMMENT 'INSERT/UPDATE',
    target_type    VARCHAR(30) NOT NULL COMMENT 'CURRICULUM/COURSE/COURSE_MODULE/SKILL_KNOWLEDGE_POINT',
    target_id      BIGINT      NULL COMMENT '逻辑引用（修改时定位对象；INSERT 时为空）',
    change_payload JSON        NULL COMMENT '变更内容',
    created_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_item_sugg (suggestion_id),
    CONSTRAINT fk_cui_suggestion FOREIGN KEY (suggestion_id) REFERENCES course_update_suggestion (id)
) ENGINE = InnoDB COMMENT = '课程更新变更项（ENTITY-27）';

-- course_audit_record 课程操作审计（ENTITY-28，REQ-29/30、INV-12/15；无 FK，操作人删除后审计保留）
CREATE TABLE course_audit_record (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id     BIGINT UNSIGNED NULL COMMENT '操作人（逻辑引用 user）',
    username    VARCHAR(50) NULL COMMENT '操作人账号快照',
    action      VARCHAR(100) NOT NULL COMMENT '操作动作（采纳、审批、驳回等）',
    target_type VARCHAR(50) NULL COMMENT '操作对象类型',
    target_id   BIGINT NULL COMMENT '操作对象 ID',
    detail      JSON NULL COMMENT '操作明细',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_audit_user_time (user_id, created_at),
    INDEX idx_audit_time (created_at)
) ENGINE = InnoDB COMMENT = '课程操作审计（ENTITY-28）';

-- 最小权限账号（plan.md#4.2 数据库：独立 schema 和最小权限账号；禁止交叉连接）
-- 密码占位符 ${MYSQL_SVC_PASSWORD} 由执行器渲染（密码不写入版本库，plan.md#4.2）
CREATE USER IF NOT EXISTS 'svc_course'@'%' IDENTIFIED BY '${MYSQL_SVC_PASSWORD}';
GRANT ALL PRIVILEGES ON course_db.* TO 'svc_course'@'%';
