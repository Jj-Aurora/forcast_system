# 人才智库系统数据库设计说明书

## 文档元信息

| 项目       | 内容                                                   |
| -------- | ---------------------------------------------------- |
| 文档名称     | 人才智库系统数据库设计说明书（db-design.md）                         |
| 状态       | 待评审                                                  |
| 作者       | 数据库架构师（AI Agent 起草，待用户评审确认）                          |
| 日期       | 2026-11-25                                           |
| 关联需求文档版本 | `spec.md` 2026-11-25 修订版（含"专业调整建议采纳即生效"状态机裁决，状态：待评审） |
| 关联技术文档   | `plan.md`（技术实施方案，状态：待评审）                             |
| 数据库上下文   | MySQL 8.0、关系型、按微服务独立 schema（2026-11-25 用户裁决）         |

## 设计背景与目标

### 业务背景概述

人才智库系统服务于单一学校，以手工导入企业、岗位、招聘要求和技能要求数据为起点，形成原始数据保存、数据治理、产业分析、课程匹配和专业调整闭环（spec 背景与目标）。系统按微服务划分：网关、用户服务、AI 服务、数据服务、课程服务（plan.md ADR-01）；AI 服务不持有业务数据库。

### 设计目标与原则

1. **需求一致**：实体、关系、约束严格映射 `spec.md` 的 REQ/INV/术语表，不发明业务规则。
2. **可追溯**：所有设计项标注来源（`REQ-*`/`INV-*`/`AC-*`/归纳/假设/待确认），见"追溯关系矩阵"。
3. **极简（YAGNI）**：不建物化汇总表、不建报告实体、不使用触发器；只实现已明确需要的结构。
4. **一致性边界**：服务内以主键/外键/唯一/检查约束保障完整性；跨服务仅类型化逻辑引用，一致性由业务校验、幂等编排与数据巡检替代（用户裁决，风险显式记录）。
5. **显式失败**：不以默认值掩盖缺失（如薪资/发布时间缺失单独标记，见 REQ-07/AC-41）。

## 术语表 (Glossary)

> 数据模型专用术语；业务术语以 `spec.md` 术语表为准，此处只定义建模含义。

| 术语          | 定义                                                                                                                    |
| ----------- | --------------------------------------------------------------------------------------------------------------------- |
| schema（服务库） | 一个微服务独占的 MySQL database；禁止跨 schema 外键、Join 与共享 Mapper（plan.md ADR-05）。本设计含 `user_db`、`data_db`、`course_db` 三个 schema。 |
| 逻辑引用        | 跨服务的 ID 引用列，只存数值、不建外键；以列注释标注"逻辑引用 <schema>.<表>.id"，由业务层校验目标存在性。                                                       |
| 类型化引用       | 逻辑引用的具体形式：引用值以"来源服务+实体类型"限定语义（如 `standard_tag_id` 仅指向 `data_db.standard_skill_tag.id`），避免不同服务 ID 空间混淆（第 4 轮裁决）。       |
| 判重键         | 清洗后公司名称+清洗后岗位名称+发布时间三元组；发布时间缺失视为同一取值；比对含当前任务内与历史原始记录，先出现者有效（INV-01、REQ-06）。                                           |
| 基础清洗        | 统一首尾空白、连续空白、英文大小写和全半角；不合并同义名称（REQ-06、外部约束 6）。清洗结果独立存列，原值列同时保留。                                                        |
| 依据快照        | AI 生成专业调整建议时留存的数据截面（岗位/技能/课程等依据），JSON 存储、只写不查，支撑"建议可追溯产生依据"（INV-11）。                                                  |
| 建议项 / 变更项   | 专业调整建议的逐条明细（建议项）与课程更新建议的逐条明细（变更项）；分别独立成表以支撑逐项依据/影响查看（AC-30/31）与逐项变更落地（REQ-26）。                                        |
| 正式数据        | 已通过校验、非重复、非废弃，且本轮 AI 分析全部成功后自动正式导入的记录（REQ-07/28）。                                                                     |
| 暂存记录        | 导入后未正式导入前的原始招聘记录；待处理超时未确认时随任务一并删除（INV-02）。                                                                            |
| 打标子任务       | 与导入主任务分开跟踪的 AI 环节级任务（技能抽取映射/AI 协同/软数智云企业/岗位族四类），任一失败则主任务失败（INV-09/10）。                                                |
| 新增标记        | 采纳或审批生效后对新增课程内容保留的"新增"展示标记（`is_new`）；既有内容不设置"已更新"标记（REQ-26、AC-34）。                                                    |
| 乐观锁版本号      | 建议审批/采纳并发控制用的 `version` 列，更新时条件递增防丢失更新（plan.md 事务表）。                                                                  |
| 审计分片        | 审计记录按服务分布存储（用户/数据/课程各一份）；无中央副本表，查询时跨服务汇总，任一分片不可用则显式失败（REQ-29/30 归纳）。                                                  |

## 数据库选型说明

| 项目        | 内容                                                          | 来源                             |
| --------- | ----------------------------------------------------------- | ------------------------------ |
| 数据库类型     | 关系型                                                         | 用户裁决（2026-11-25）               |
| 引擎 / 方言   | MySQL（InnoDB）                                               | 用户裁决（2026-11-25，确认 plan.md 假设） |
| 版本        | MySQL 8.0（CHECK 约束需 8.0.16+）                                | 用户裁决（2026-11-25）               |
| schema 划分 | `user_db` / `data_db` / `course_db` 按微服务独立 schema；AI 服务无业务库 | 用户裁决（2026-11-25），plan.md 2.1   |
| 字符集 / 排序  | utf8mb4（含 emoji 与生僻字容忍）                                     | 归纳                             |
| 业务时区      | Asia/Shanghai（DATETIME 存业务时间）                               | plan.md 1.1 假设                 |

采用前提与适配约束（由上游明确指定，不另行臆造选型理由）：

- 跨 schema 禁止外键与 Join；跨服务数据一致性不依赖数据库机制，替代机制=业务层校验 + 幂等编排（INV-17/18）+ 数据巡检；风险见"风险、假设与待确认项"。
- MySQL 8.0 的 CHECK 约束自 8.0.16 起强制执行，部署版本不得低于该小版本；枚举域优先用 ENUM 类型承载。
- JSON 类型仅用于依据快照等"只写不查"数据，不建立 JSON 检索路径。

## 概念数据模型 (CDM)

### 实体关系图（ERD）描述

系统分三个数据域：**身份与系统域**（用户/角色/权限/参数/审计/调度）、**数据治理域**（上传/导入/记录/映射/打标/标签/目标企业）、**课程与建议域**（课程体系/课程/模块/知识点/两类建议/审计）。域内实体以主键-外键强关联；域间仅类型化逻辑引用（知识点↔标准技能标签、建议快照↔数据服务 ID、各表↔用户 ID）。ERD 概览：

```mermaid
erDiagram
    sys_user ||--o{ sys_user_role : "N:N"
    sys_role ||--o{ sys_user_role : "N:N"
    import_task ||--o{ raw_recruitment_record : "1:N"
    raw_recruitment_record ||--o{ raw_skill_tag : "1:N"
    raw_skill_tag }o--|| standard_skill_tag : "N:1 映射"
    skill_tag_category ||--o{ standard_skill_tag : "1:N"
    skill_knowledge_point }o--o{ standard_skill_tag : "N:M 逻辑引用"
    curriculum ||--o{ course : "1:N"
    course ||--o{ course_module : "1:N"
    course_module ||--o{ skill_knowledge_point : "1:N"
    major_suggestion_batch ||--o{ major_adjustment_suggestion : "1:N"
    major_adjustment_suggestion ||--o{ major_suggestion_item : "1:N"
    course_update_suggestion ||--o{ course_update_item : "1:N"
```

### 核心实体清单（ENTITY）

| 编号        | 实体           | 表名                            | schema     | 来源                     |
| --------- | ------------ | ----------------------------- | ---------- | ---------------------- |
| ENTITY-01 | 用户           | sys\_user                     | user\_db   | REQ-01、INV-05          |
| ENTITY-02 | 角色           | sys\_role                     | user\_db   | REQ-01、INV-15/16       |
| ENTITY-03 | 权限           | sys\_permission               | user\_db   | REQ-01（plan.md 2.2 归纳） |
| ENTITY-04 | 系统参数         | sys\_system\_config           | user\_db   | REQ-03、REQ-13          |
| ENTITY-05 | 审计记录（用户服务分片） | sys\_audit\_record            | user\_db   | REQ-29/30、AC-37        |
| ENTITY-06 | 调度任务         | sys\_scheduled\_task          | user\_db   | REQ-03（归纳）             |
| ENTITY-07 | 上传会话         | upload\_session               | data\_db   | REQ-04、AC-47           |
| ENTITY-08 | 上传分片         | upload\_chunk                 | data\_db   | REQ-04、AC-47           |
| ENTITY-09 | 导入任务         | import\_task                  | data\_db   | REQ-04/07、INV-09/10    |
| ENTITY-10 | 原始招聘记录       | raw\_recruitment\_record      | data\_db   | REQ-04/06、INV-01/02    |
| ENTITY-11 | 导入字段映射       | import\_field\_mapping        | data\_db   | REQ-05                 |
| ENTITY-12 | AI 打标子任务     | ai\_tagging\_task             | data\_db   | REQ-08、INV-09/10/17    |
| ENTITY-13 | 原始技能标签       | raw\_skill\_tag               | data\_db   | REQ-18、INV-03          |
| ENTITY-14 | 标准技能标签       | standard\_skill\_tag          | data\_db   | REQ-19、INV-18          |
| ENTITY-15 | 标签分类         | skill\_tag\_category          | data\_db   | REQ-19、AC-25           |
| ENTITY-16 | 标签映射         | skill\_tag\_mapping           | data\_db   | REQ-19（多对一裁决）          |
| ENTITY-17 | 目标企业         | target\_enterprise            | data\_db   | REQ-10、外部约束 7          |
| ENTITY-18 | 数据操作审计       | data\_audit\_record           | data\_db   | REQ-29/30、INV-18       |
| ENTITY-19 | 课程体系         | curriculum                    | course\_db | REQ-21                 |
| ENTITY-20 | 课程           | course                        | course\_db | REQ-21                 |
| ENTITY-21 | 课程模块         | course\_module                | course\_db | REQ-21                 |
| ENTITY-22 | 技能知识点        | skill\_knowledge\_point       | course\_db | REQ-22、INV-06          |
| ENTITY-23 | 知识点标签关联      | knowledge\_point\_tag\_rel    | course\_db | REQ-22/27、INV-06       |
| ENTITY-24 | 专业调整建议       | major\_adjustment\_suggestion | course\_db | REQ-24/25、INV-11       |
| ENTITY-25 | 专业调整建议项      | major\_suggestion\_item       | course\_db | REQ-24、AC-30/31        |
| ENTITY-26 | 课程更新建议       | course\_update\_suggestion    | course\_db | REQ-26、AC-33           |
| ENTITY-27 | 课程更新变更项      | course\_update\_item          | course\_db | REQ-26                 |
| ENTITY-28 | 课程操作审计       | course\_audit\_record         | course\_db | REQ-29/30              |
| ENTITY-29 | 建议生成批次       | major\_suggestion\_batch     | course\_db | REQ-24/25、用户裁决 2026-11-26 |
| ENTITY-30 | 长三角城市清单      | sys\_region\_city              | user\_db   | REQ-02、REQ-13、用户裁决 2026-11-27 |
| ENTITY-31 | 标签合并单        | tag\_merge\_order              | data\_db   | REQ-19、INV-18、plan.md#2.7（文档补全待评审 2026-12-03，用户授权） |
| ENTITY-32 | 模型接入登记       | sys\_model\_access             | user\_db   | REQ-32、用户裁决 2026-12-12（API Key 不入库）  |

### 实体关系清单（REL）

| 编号     | 关系              | 基数         | 承接结构                                                                                | 来源                     |
| ------ | --------------- | ---------- | ----------------------------------------------------------------------------------- | ---------------------- |
| REL-01 | 用户 ↔ 角色         | N:N        | sys\_user\_role                                                                     | REQ-01                 |
| REL-02 | 角色 ↔ 权限         | N:N        | sys\_role\_permission                                                               | REQ-01（归纳）             |
| REL-03 | 用户 → 审计记录       | 1:N        | sys\_audit\_record.user\_id                                                         | REQ-29                 |
| REL-04 | 上传会话 → 上传分片     | 1:N        | upload\_chunk.session\_id                                                           | REQ-04、AC-47           |
| REL-05 | 上传会话 → 导入任务     | 1:1        | import\_task.upload\_session\_id                                                    | REQ-04                 |
| REL-06 | 导入任务 → 原始招聘记录   | 1:N        | raw\_recruitment\_record.task\_id                                                   | REQ-04                 |
| REL-07 | 导入任务 → 导入字段映射   | 1:N        | import\_field\_mapping.task\_id                                                     | REQ-05                 |
| REL-08 | 导入任务 → AI 打标子任务 | 1:N（每类型一条） | ai\_tagging\_task.task\_id                                                          | INV-09、REQ-08          |
| REL-09 | 原始招聘记录 → 原始技能标签 | 1:N        | raw\_skill\_tag.record\_id                                                          | INV-03、REQ-18          |
| REL-10 | 原始技能标签 → 标准技能标签 | **N:1**    | skill\_tag\_mapping（unique(raw\_tag\_id)）                                           | 第 2/3 轮裁决、REQ-19       |
| REL-11 | 标签分类 → 标准技能标签   | 1:N        | standard\_skill\_tag.category\_id                                                   | REQ-19                 |
| REL-12 | 技能知识点 ↔ 标准技能标签  | **N:M**    | knowledge\_point\_tag\_rel（逻辑引用 tag id）                                             | 第 2 轮裁决、REQ-22         |
| REL-13 | 课程体系 → 课程       | 1:N        | course.curriculum\_id                                                               | REQ-21                 |
| REL-14 | 课程 → 课程模块       | 1:N        | course\_module.course\_id                                                           | REQ-21                 |
| REL-15 | 课程模块 → 技能知识点    | 1:N        | skill\_knowledge\_point.module\_id                                                  | REQ-21/22              |
| REL-16 | 专业调整建议 → 建议项    | 1:N        | major\_suggestion\_item.suggestion\_id                                              | REQ-24/25、AC-31        |
| REL-17 | 课程更新建议 → 变更项    | 1:N        | course\_update\_item.suggestion\_id                                                 | REQ-26                 |
| REL-18 | 跨服务逻辑引用族        | 逻辑引用，无 FK  | 知识点关联.standard\_tag\_id→data\_db；审计/建议的 user\_id→user\_db；建议快照内岗位/技能 ID→data\_db | plan.md ADR-05、第 1 轮裁决 |
| REL-19 | 生成批次 → 专业调整建议   | 1:N        | major\_adjustment\_suggestion.batch\_id                                              | REQ-24/25、用户裁决 2026-11-26 |

## 逻辑数据模型 (LDM)

### 命名规范（归纳）

- schema 名 `xxx_db`；表名小写复数业务名（`sys_` 前缀为系统域表）；主键统一 `id BIGINT UNSIGNED AUTO_INCREMENT`；外键 `xxx_id`；逻辑引用列注释标注目标表。
- 状态列 `status`（ENUM）；布尔 `is_xxx TINYINT(1)`；时间 `created_at/updated_at DATETIME`；业务编码 `xxx_code`（唯一）；乐观锁 `version INT`。
- 不做软删除；物理删除随生命周期规则执行，审计留痕由审计表承担。

### 通用列约定

所有表含 `created_at`（DEFAULT CURRENT\_TIMESTAMP）、`updated_at`（ON UPDATE CURRENT\_TIMESTAMP）；下文各表不再重复列出这两列的说明（来源：归纳）。

### `user_db`（用户服务）

**sys\_user 用户**（ENTITY-01）

| 字段             | 类型              | 约束                 | 说明          | 来源         |
| -------------- | --------------- | ------------------ | ----------- | ---------- |
| id             | BIGINT UNSIGNED | PK                 |             | 归纳         |
| username       | VARCHAR(50)     | NOT NULL, UNIQUE   | 登录账号（工号/统一认证账号，单一账号字段） | REQ-01、用户补充（2026-11-26）     |
| password\_hash | VARCHAR(255)    | NOT NULL           | 仅存密码哈希，不存明文 | 假设         |
| real\_name     | VARCHAR(50)     |                    | 姓名          | 归纳、用户补充         |
| department     | VARCHAR(100)    |                    | 所属部门        | 用户补充（2026-11-26） |
| city           | VARCHAR(50)     |                    | 所在城市（用户信息展示） | 用户补充（2026-11-26） |
| status         | TINYINT         | NOT NULL DEFAULT 1 | 1 启用 / 0 停用 | REQ-03（归纳） |
| version        | INT             | NOT NULL DEFAULT 1 | 乐观锁（修改用户版本防并发覆盖） | plan.md#3.3（T406-⑦） |

> 角色（REL-01 用户-角色关联）、数据范围（sys\_role.data\_scope\_code）、权限说明（角色权限矩阵）为界面派生展示列，不冗余存储（用户裁决 2026-11-26，与 REQ-02"范围按角色定义"一致）。

**sys\_role 角色**（ENTITY-02）

| 字段                | 类型              | 约束               | 说明                                                                           | 来源     |
| ----------------- | --------------- | ---------------- | ---------------------------------------------------------------------------- | ------ |
| id                | BIGINT UNSIGNED | PK               |                                                                              | 归纳     |
| role\_code        | VARCHAR(30)     | NOT NULL, UNIQUE | SYSTEM\_ADMIN/SUPER\_ADMIN/AUDITOR/TEACHER/DATA\_ANALYST/PROGRAM\_DIRECTOR          | REQ-01 |
| role\_name        | VARCHAR(30)     | NOT NULL         | 六类固定角色名                                                                      | REQ-01 |
| data\_scope\_code | VARCHAR(30)     | NOT NULL         | 角色数据范围（SYSTEM\_ONLY/LOCAL\_PUBLIC/LOCAL\_REGION\_READONLY/AUTHORIZED/GLOBAL） | REQ-02 |

**sys\_user\_role 用户角色关联**（REL-01）

| 字段       | 类型              | 约束           | 说明 | 来源     |
| -------- | --------------- | ------------ | -- | ------ |
| id       | BIGINT UNSIGNED | PK           |    | 归纳     |
| user\_id | BIGINT UNSIGNED | FK→sys\_user |    | REQ-01 |
| role\_id | BIGINT UNSIGNED | FK→sys\_role |    | REQ-01 |

> 约束：UNIQUE(user\_id, role\_id)。基数 N:N 为**假设**（spec 未明示单/多角色，待确认项 R-A）。来源 REQ-01。

**sys\_permission 权限**（ENTITY-03）

| 字段         | 类型              | 约束             | 说明       | 来源     |
| ---------- | --------------- | -------------- | -------- | ------ |
| id         | BIGINT UNSIGNED | PK             |          | 归纳     |
| perm\_code | VARCHAR(50)     | NOT NULL, UNIQUE | 权限编码     | REQ-01 |
| perm\_name | VARCHAR(50)     | NOT NULL       | 权限名      | REQ-01 |
| perm\_type | VARCHAR(20)     | NOT NULL       | MENU/API | REQ-01 |

**sys\_role\_permission 角色权限关联**

| 字段            | 类型              | 约束                 | 说明 | 来源     |
| ------------- | --------------- | ------------------ | -- | ------ |
| id            | BIGINT UNSIGNED | PK                 |    | 归纳     |
| role\_id      | BIGINT UNSIGNED | FK→sys\_role       |    | REQ-01 |
| permission\_id | BIGINT UNSIGNED | FK→sys\_permission |    | REQ-01 |

> 约束：UNIQUE(role\_id, permission\_id)。来源 REQ-01（plan.md 2.2 归纳；六类角色权限为固定矩阵）。

**sys\_system\_config 系统参数**（ENTITY-04）

| 字段           | 类型              | 约束               | 说明                    | 来源                  |
| ------------ | --------------- | ---------------- | --------------------- | ------------------- |
| id           | BIGINT UNSIGNED | PK               |                       | 归纳                  |
| config\_key  | VARCHAR(50)     | NOT NULL, UNIQUE | 参数键                   | REQ-03              |
| config\_value | VARCHAR(500)   |                  | 参数值                   | REQ-03              |
| description  | VARCHAR(200)    |                  | 说明                    | 归纳                  |
| updated\_by  | BIGINT UNSIGNED | 无 FK             | 更新人（逻辑引用 sys\_user.id） | REQ-03              |
| version      | INT             | NOT NULL DEFAULT 1 | 乐观锁（版本防并发覆盖）          | REQ-03（用户裁决 2026-11-30） |

> 承载学校所在城市等全校统一参数（REQ-13、外部约束 8）。

**sys\_region\_city 长三角城市清单**（ENTITY-30）

| 字段          | 类型              | 约束               | 说明              | 来源     |
| ----------- | --------------- | ---------------- | --------------- | ------ |
| id          | BIGINT UNSIGNED | PK               |                 | 归纳     |
| city\_name  | VARCHAR(50)     | NOT NULL, UNIQUE | 城市名             | REQ-02 |
| is\_default | TINYINT         | DEFAULT 0        | 1=默认清单（沪苏浙皖主要城市） | REQ-02 |
| status      | TINYINT         |                  | 启用/停用           | 归纳     |

> 存储形态已裁决（用户 2026-11-27）：独立表；城市清单由系统管理员维护（REQ-02）。


**sys\_audit\_record 审计记录（用户服务分片）**（ENTITY-05）

| 字段                        | 类型                        | 约束        | 说明                               | 来源        |
| ------------------------- | ------------------------- | --------- | -------------------------------- | --------- |
| id                        | BIGINT UNSIGNED           | PK        |                                  | 归纳        |
| user\_id                  | BIGINT UNSIGNED           | NULL，无 FK | 操作人（逻辑引用 sys\_user.id，用户删除后审计保留） | REQ-29    |
| username                  | VARCHAR(50)               |           | 操作人账号快照                          | 归纳        |
| audit\_type               | ENUM                      | NOT NULL  | LOGIN/LOGOUT/SYSTEM\_OP          | REQ-29    |
| action                    | VARCHAR(100)              | NOT NULL  | 操作动作                             | REQ-29    |
| target\_type / target\_id | VARCHAR(50) / BIGINT NULL |           | 操作对象（如用户维护、参数配置）                 | 归纳        |
| detail                    | JSON                      |           | 操作明细                             | 归纳        |
| ip                        | VARCHAR(45)               |           | 登录/操作来源                          | AC-37（归纳） |

**sys\_scheduled\_task 调度任务**（ENTITY-06）

| 字段            | 类型              | 约束             | 说明   | 来源     |
| ------------- | --------------- | -------------- | ---- | ------ |
| id            | BIGINT UNSIGNED | PK             |      | 归纳     |
| task\_code    | VARCHAR(50)     | NOT NULL, UNIQUE | 调度编码 | REQ-03 |
| task\_name    | VARCHAR(100)    | NOT NULL       | 任务名  | REQ-03 |
| schedule\_expr | VARCHAR(50)    | NOT NULL       | 调度表达式 | REQ-03 |
| status        | VARCHAR(20)     | NOT NULL       | 状态   | REQ-03 |
| version       | INT             | NOT NULL DEFAULT 1 | 乐观锁（版本防并发覆盖） | REQ-03（用户裁决 2026-12-01） |

> 登记超时清理、废弃清理、备份协调等调度（归纳）。来源 REQ-03 任务调度。

**sys\_model\_access 模型接入登记**（ENTITY-32）

| 字段            | 类型              | 约束             | 说明                                       | 来源              |
| ------------- | --------------- | -------------- | ---------------------------------------- | --------------- |
| id            | BIGINT UNSIGNED | PK             |                                          | 归纳              |
| model\_name   | VARCHAR(100)    | NOT NULL, UNIQUE | 模型名称                                     | REQ-32（用户裁决 2026-12-12） |
| provider      | VARCHAR(50)     | NOT NULL       | 服务商                                      | REQ-32          |
| access\_mode  | VARCHAR(30)     | NOT NULL DEFAULT 'API' | 接入方式（API 接口）                          | REQ-32          |
| base\_url     | VARCHAR(255)    | NULL           | API Base URL（登记参考，实际调用地址仍由 ai-service 环境变量持有） | REQ-32          |
| status        | TINYINT         | NOT NULL DEFAULT 1 | 1 启用 / 0 停用                              | REQ-32          |
| remark        | VARCHAR(255)    | NULL           | 备注（用途/计费/联系人）                            | REQ-32          |
| version       | INT             | NOT NULL DEFAULT 1 | 乐观锁（版本防并发覆盖）                           | 归纳              |

> 模型接入登记元数据（用户裁决 2026-12-12）：**API Key 不入库**（plan.md#4.2 密钥仅 ai-service 环境变量持有，登记界面密钥框仅提示运维写入 .env.local）。本月调用列展示大模型套餐周期已用积分（ModelUsage.used\_credits，credits-get 接口实时透传，不落库）。停用=软状态（status=0），不物理删除。

### `data_db`（数据服务）

**upload\_session 上传会话**（ENTITY-07）

| 字段            | 类型              | 约束               | 说明                        | 来源         |
| ------------- | --------------- | ---------------- | ------------------------- | ---------- |
| id            | BIGINT UNSIGNED | PK               |                           | 归纳         |
| session\_code | CHAR(20)        | NOT NULL, UNIQUE | 会话编码                      | REQ-04     |
| file\_name    | VARCHAR(255)    | NOT NULL         | 来源文件名                     | REQ-04     |
| file\_size    | BIGINT          |                  | 文件大小（字节）                  | REQ-04     |
| chunk\_size   | INT             |                  | 分片大小                      | REQ-04（归纳） |
| total\_chunks | INT             |                  | 分片总数                      | REQ-04（归纳） |
| status        | ENUM(UPLOADING/COMPLETED/EXPIRED) | NOT NULL | 上传中 / 已完成 / 已过期       | REQ-04     |
| created\_by   | BIGINT UNSIGNED | 无 FK             | 创建人（逻辑引用 user）             | REQ-04     |

> 3GB 上限与 500MB 大文件阈值存配置文件，不入表（REQ-04）。

**upload\_chunk 上传分片**（ENTITY-08）

| 字段           | 类型              | 约束                  | 说明    | 来源     |
| ------------ | --------------- | ------------------- | ----- | ------ |
| id           | BIGINT UNSIGNED | PK                  |       | 归纳     |
| session\_id  | BIGINT UNSIGNED | FK→upload\_session  |       | REQ-04 |
| chunk\_no    | INT             | NOT NULL            | 分片序号  | REQ-04 |
| checksum     | VARCHAR(64)     | NULL                | 分片校验和 | REQ-04 |
| received\_at | DATETIME        |                     | 接收时刻  | REQ-04 |

> 约束：UNIQUE(session\_id, chunk\_no)。断点续传=查询已接收分片（AC-47）。来源 REQ-04。

**import\_task 导入任务**（ENTITY-09）

| 字段                            | 类型                          | 约束                 | 说明                                                                             | 来源            |
| ----------------------------- | --------------------------- | ------------------ | ------------------------------------------------------------------------------ | ------------- |
| id                            | BIGINT UNSIGNED             | PK                 |                                                                                | 归纳            |
| task\_code                    | CHAR(20)                    | NOT NULL, UNIQUE   | 任务编码                                                                           | REQ-07        |
| upload\_session\_id           | BIGINT UNSIGNED             | FK→upload\_session |                                                                                | REQ-04        |
| file\_name / file\_size       | VARCHAR(255) / BIGINT       |                    | 来源文件                                                                           | REQ-07        |
| status                        | ENUM                        | NOT NULL           | QUEUED/PENDING/PROCESSED/ANALYZING/COMPLETED/FAILED（排队中/待处理/已处理/分析中/已完成/失败，六态） | REQ-04、INV-10 |
| pending\_at                   | DATETIME                    | NULL               | 进入待处理的时刻，2 小时超时删除的起点                                                           | REQ-05、AC-40  |
| confirmed\_by / confirmed\_at | BIGINT NULL / DATETIME NULL |                    | 人工确认（逻辑引用 user）                                                                | REQ-05        |
| completed\_at                 | DATETIME                    | NULL               | 正式导入完成时刻                                                                       | REQ-07        |
| diagnostic                    | TEXT                        | NULL               | 失败诊断（显式暴露）                                                                     | REQ-08、INV-07 |
| version                       | INT                         | NOT NULL DEFAULT 1 | 乐观锁（版本防并发覆盖，承接 plan.md §3.5 ImportTaskView.version、确认接口"映射项+版本"409） | REQ-05/07（2026-12-01 文档先行补列） |

**raw\_recruitment\_record 原始招聘记录**（ENTITY-10）

| 字段                                       | 类型                                           | 约束                            | 说明                            | 来源               |
| ---------------------------------------- | -------------------------------------------- | ----------------------------- | ----------------------------- | ---------------- |
| id                                       | BIGINT UNSIGNED                              | PK                            |                               | 归纳               |
| task\_id                                 | BIGINT UNSIGNED                              | FK→import\_task（删除随任务级联，见约束节） |                               | REQ-04           |
| row\_no                                  | INT                                          |                               | 来源行序（同任务判重"先出现者"依据）           | REQ-06           |
| company\_name / cleaned\_company\_name   | VARCHAR(200)                                 | NOT NULL（原值）                  | 企业名称原值 / 基础清洗值                | REQ-06、外部约束 6    |
| position\_name / cleaned\_position\_name | VARCHAR(200)                                 | NOT NULL（原值）                  | 岗位名称原值 / 基础清洗值                | REQ-06           |
| publish\_time                            | DATETIME                                     | NULL                          | 发布时间；缺失=判重视为同一取值；缺失不进趋势       | REQ-06/11、外部约束 5 |
| salary\_text                               | VARCHAR(100)                                 | NULL                          | 待遇原值（解析为 salary\_min/max）            | 用户补充（2026-11-25）、归纳 |
| salary\_min / salary\_max                | DECIMAL(12,2)                                | NULL                          | 薪资下限/上限（由待遇解析：k/K/千=千位读数、其余后缀忽略、单位不换算 R-C；无数字=格式错误→废弃，空=缺失）；非负且下限≤上限（CHECK） | REQ-07/12、外部约束 4 |
| city                                     | VARCHAR(50)                                  |                               | 城市（数据范围归属、区域对比）               | REQ-02/13        |
| education / experience                   | VARCHAR(50)                                  | NULL                          | 招聘要求                          | REQ-04（归纳）       |
| jd\_text                                 | MEDIUMTEXT                                   |                               | 岗位 JD（分类与打标输入）                | REQ-20           |
| related\_company\_name                   | VARCHAR(200)                                 | NULL                          | 关联公司名称（原值，仅保留，不参与判重）            | 用户补充（2026-11-25） |
| work\_region                             | VARCHAR(100)                                 | NULL                          | 工作地点所在区域（原值，仅保留）                | 用户补充（2026-11-25） |
| department                               | VARCHAR(100)                                 | NULL                          | 所属部门（原值，仅保留）                    | 用户补充（2026-11-25） |
| welfare                                  | VARCHAR(500)                                 | NULL                          | 福利（原值，仅保留）                      | 用户补充（2026-11-25） |
| subordinate\_count                       | VARCHAR(50)                                  | NULL                          | 下属人数（原文本保留，如"10-20人"；不建枚举）        | 用户补充（2026-11-25）、待确认 R-G |
| age\_requirement / language\_requirement | VARCHAR(50) / VARCHAR(100)                   | NULL                          | 年龄要求 / 语言要求（原值，仅保留）              | 用户补充（2026-11-25） |
| job\_type                                | VARCHAR(50)                                  | NULL                          | 职位类型（原值；区别于 AI 岗位族归类 job\_family）  | 用户补充（2026-11-25）、待确认 R-G |
| major\_requirement / gender\_requirement | VARCHAR(200) / VARCHAR(20)                   | NULL                          | 专业要求 / 性别要求（原值，仅保留）              | 用户补充（2026-11-25） |
| company\_intro / company\_size / company\_address | VARCHAR(1000) / VARCHAR(50) / VARCHAR(200) | NULL                     | 公司简介 / 公司规模 / 公司地址（原值，仅保留）          | 用户补充（2026-11-26） |
| industry / job\_status / recruitment\_req | VARCHAR(100) / VARCHAR(50) / VARCHAR(500)    | NULL                          | 行业 / 职位状态 / 招聘需求（原值，仅保留）           | 用户补充（2026-11-26） |
| missing\_fields                          | VARCHAR(100)                                 | NULL                          | 缺失字段标记，取值=spec 领域词汇「薪资」「发布时间」（多值逗号分隔） | REQ-07、AC-41     |
| is\_duplicate / duplicate\_of\_id        | TINYINT DEFAULT 0 / BIGINT NULL              |                               | 重复标记 / 先出现者记录 ID（逻辑引用本表）      | INV-01、REQ-06    |
| is\_discarded / discarded\_at            | TINYINT DEFAULT 0 / DATETIME NULL            |                               | 废弃标记 / 废弃时刻（90 天清理起点）         | INV-08、AC-41     |
| is\_formal                               | TINYINT DEFAULT 0                            |                               | 正式导入后置 1（发布事务内批量置位）           | REQ-28（归纳）       |
| job\_family                              | VARCHAR(50)                                  | NULL                          | 岗位族归类（AI 打标）                  | REQ-20           |
| software\_category                       | ENUM(SOFTWARE\_DEV/DATA\_AI/TEST\_OPS/OTHER) | NULL                          | 软件三类+其他                       | REQ-20/11/14     |
| is\_ai\_collaborative                    | TINYINT                                      | NULL                          | AI 协同岗位标记，不可人工修正              | REQ-20、INV-04    |
| enterprise\_track                        | TINYINT                                      | NULL                          | 软数智云企业标记，AI 是/否判定：1=是 / 0=否 / NULL=未判定；不区分具体赛道，不可人工修正 | REQ-20、INV-04    |

**import\_field\_mapping 导入字段映射**（ENTITY-11）

| 字段            | 类型              | 约束       | 说明                                       | 来源            |
| ------------- | --------------- | -------- | ---------------------------------------- | ------------- |
| id            | BIGINT UNSIGNED | PK       |                                          | 归纳            |
| task\_id      | BIGINT UNSIGNED | FK→import\_task |                                    | REQ-05        |
| source\_field | VARCHAR(100)    | NOT NULL | 来源文件字段（表头）                               | REQ-05        |
| target\_field | VARCHAR(100)    | NULL       | 系统字段（取值限"来源字段映射规范"词表）；NULL=未映射（plan.md §3.4 翻译表"待确认→无匹配"、AC-07） | REQ-05、用户补充    |
| match\_type   | ENUM(CACHE/EXACT/DICT/AI\_SEMANTIC/MANUAL) | NULL | 缓存/完全/字典/AI 语义/人工匹配；NULL=无匹配（AI 响应"待确认"档落 NULL）     | REQ-05、用户裁决 2026-11-26 |
| confidence    | DECIMAL(5,2)    | NULL | AI 语义匹配置信度（0~100%，取 AI 响应 level）；其他匹配方式为空      | 用户裁决 2026-11-26 |
| status        | ENUM(PENDING/CONFIRMED/UNMAPPED) | NOT NULL | 待确认/已确认/未映射                    | REQ-05        |
| diagnostic    | TEXT            | NULL     | 行级诊断（如系统字段重复映射），显式暴露；映射成功/确认后为空              | 用户裁决 2026-12-10 |

> 约束：UNIQUE(task\_id, source\_field)。"来源字段映射规范"词表同时作为字典匹配（DICT）词表（用户补充，2026-11-25）。来源 REQ-05。


**ai\_tagging\_task AI 打标子任务**（ENTITY-12）

| 字段                    | 类型              | 约束       | 说明                                       | 来源        |
| --------------------- | --------------- | -------- | ---------------------------------------- | --------- |
| id                    | BIGINT UNSIGNED | PK       |                                          | 归纳        |
| task\_id              | BIGINT UNSIGNED | FK→import\_task |                                    | REQ-08    |
| tag\_type             | VARCHAR(30)     | NOT NULL | SKILL\_EXTRACT\_MAP/AI\_COLLABORATIVE/ENTERPRISE\_TRACK/JOB\_FAMILY | REQ-08    |
| status                | VARCHAR(20)     | NOT NULL | PENDING/RUNNING/SUCCESS/FAILED（枚举见数据字典）   | INV-09    |
| retry\_count          | INT             | DEFAULT 0 | 重试次数                                     | INV-17    |
| diagnostic            | TEXT            | NULL     | 失败诊断（显式暴露）                              | INV-07    |
| started\_at / finished\_at | DATETIME NULL |        | 执行起止时刻                                   | 归纳        |

> 约束：UNIQUE(task\_id, tag\_type)（粒度=环节级，归纳，支撑幂等重试）。来源 REQ-08、INV-09/10/17、AC-42/45/50。

**raw\_skill\_tag 原始技能标签**（ENTITY-13）

| 字段         | 类型              | 约束                            | 说明       | 来源     |
| ---------- | --------------- | ----------------------------- | -------- | ------ |
| id         | BIGINT UNSIGNED | PK                            |          | 归纳     |
| record\_id | BIGINT UNSIGNED | FK→raw\_recruitment\_record   | 所属原始记录   | REQ-18  |
| tag\_text  | VARCHAR(200)    | NOT NULL                      | 原始技能标签文本 | REQ-18  |

> 索引(record\_id)、索引(tag\_text) 见索引设计；按记录保存、不去重=假设④。来源 REQ-18、INV-03。

**skill\_tag\_category 标签分类**（ENTITY-15）

| 字段             | 类型              | 约束               | 说明   | 来源     |
| -------------- | --------------- | ---------------- | ---- | ------ |
| id             | BIGINT UNSIGNED | PK               |      | 归纳     |
| category\_name | VARCHAR(50)     | NOT NULL, UNIQUE | 分类名  | REQ-19 |
| sort\_no       | INT             |                  | 排序号  | 归纳     |

> 六类固定：AI 工程、软件研发、基础架构与云服务、数据工程、测试与质量、安全合规与其他（AC-25，2026-12-11 用户裁决增设「软件研发」）。来源 REQ-19。

**standard\_skill\_tag 标准技能标签**（ENTITY-14）

| 字段           | 类型              | 约束               | 说明                     | 来源     |
| ------------ | --------------- | ---------------- | ---------------------- | ------ |
| id           | BIGINT UNSIGNED | PK               |                        | 归纳     |
| tag\_name    | VARCHAR(50)     | NOT NULL, UNIQUE | 标签名                    | REQ-19 |
| category\_id | BIGINT UNSIGNED | FK→skill\_tag\_category |                  | REQ-19 |
| status       | VARCHAR(20)     | DEFAULT ACTIVE   | ACTIVE/DISABLED（合并后停用） | INV-18 |
| created\_by  | BIGINT UNSIGNED | NULL，无 FK        | 创建人（逻辑引用 user）         | 归纳     |

> 来源 REQ-19、INV-18。

**skill\_tag\_mapping 标签映射**（ENTITY-16）

| 字段                | 类型              | 约束                            | 说明                       | 来源         |
| ----------------- | --------------- | ----------------------------- | ------------------------ | ---------- |
| id                | BIGINT UNSIGNED | PK                            |                          | 归纳         |
| raw\_tag\_id      | BIGINT UNSIGNED | UNIQUE, FK→raw\_skill\_tag    | **多对一裁决**：一原始标签只映射一标准标签 | 第 2/3 轮裁决  |
| standard\_tag\_id | BIGINT UNSIGNED | FK→standard\_skill\_tag       |                          | REQ-19     |
| mapped\_by        | VARCHAR(10)     | DEFAULT AI                    | AI/MANUAL（AI 自动映射/人工校正）  | REQ-19     |

> 索引(standard\_tag\_id) 见索引设计；INV-18 合并迁移=更新 standard\_tag\_id 指向保留标签。来源 REQ-19、第 2/3 轮裁决。

**target\_enterprise 目标企业**（ENTITY-17）

| 字段               | 类型              | 约束               | 说明              | 来源     |
| ---------------- | --------------- | ---------------- | --------------- | ------ |
| id               | BIGINT UNSIGNED | PK               |                 | 归纳     |
| enterprise\_name | VARCHAR(200)    | NOT NULL, UNIQUE | 企业名称（基础清洗后）    | REQ-10 |
| source           | ENUM(MANUAL/IMPORT) | NOT NULL     | 手工 / 导入         | REQ-10 |
| status           | VARCHAR(20)     |                  | 状态              | 归纳     |
| created\_by      | BIGINT UNSIGNED | 无 FK             | 维护人（逻辑引用 user）  | REQ-10 |
| is\_soft\_data\_intel\_cloud | TINYINT(1) | NULL | AI 异步判定是否软数智云：1=是 / 0=否；NULL=未判定（AI 尚未完成，不以 0 冒充）；自动生效、不可人工修正 | 用户补充与裁决（2026-11-26）、INV-04、INV-09 |
| version       | INT          | NOT NULL DEFAULT 1 | 乐观锁（版本防并发覆盖，承接 plan.md#3.3 `DELETE /enterprises/targets/{id}`"版本"409） | plan.md#3.3（文档补全待评审 2026-12-03，用户授权） |

> 索引(enterprise\_name) 见索引设计；保存生效并保留审计记录→data\_audit\_record（外部约束 7）。软数智云归属由 AI 自动判定（用户补充 2026-11-26，spec 术语表/REQ-10 已同步）。来源 REQ-10。

**data\_audit\_record 数据操作审计**（ENTITY-18）

| 字段                        | 类型                        | 约束        | 说明                      | 来源        |
| ------------------------- | ------------------------- | --------- | ----------------------- | --------- |
| id                        | BIGINT UNSIGNED           | PK        |                         | 归纳        |
| user\_id                  | BIGINT UNSIGNED           | NULL，无 FK | 操作人（逻辑引用 user，删除后审计保留） | REQ-29    |
| username                  | VARCHAR(50)               |           | 操作人账号快照                 | 归纳        |
| action                    | VARCHAR(100)              | NOT NULL  | 操作动作（标签合并、目标企业维护等）      | REQ-29    |
| target\_type / target\_id | VARCHAR(50) / BIGINT NULL |           | 操作对象                    | 归纳        |
| detail                    | JSON                      |           | 操作明细                    | 归纳        |

> 结构同 sys\_audit\_record（含 created\_at 通用列）。来源 REQ-29/30、INV-18（标签合并审计）、AC-46。

**tag\_merge\_order 标签合并单**（ENTITY-31）

| 字段               | 类型              | 约束               | 说明                                                        | 来源                              |
| ---------------- | --------------- | ---------------- | --------------------------------------------------------- | ------------------------------- |
| id               | BIGINT UNSIGNED | PK               |                                                           | 归纳                              |
| merge\_code      | CHAR(20)        | NOT NULL, UNIQUE | 合并单编码（API 对外为 mergeId，plan.md#3.3 `/skills/tags/merges/{mergeId}` 幂等键） | plan.md#2.7、AC-46（文档补全待评审 2026-12-03） |
| source\_tag\_ids | VARCHAR(500)    | NOT NULL         | 源标准技能标签 ID 清单（逗号分隔；最终提交前保持启用）                                 | AC-46、INV-18（文档补全待评审 2026-12-03）    |
| target\_tag\_id  | BIGINT UNSIGNED | NOT NULL，逻辑引用  | 保留标准技能标签（逻辑引用 standard\_skill\_tag，业务层校验）                     | AC-46（文档补全待评审 2026-12-03）         |
| status           | VARCHAR(20)     | NOT NULL         | PENDING/IN\_PROGRESS/SUCCEEDED/FAILED（FAILED 可重试）      | plan.md#2.7（文档补全待评审 2026-12-03）   |
| course\_step     | VARCHAR(20)     | NOT NULL         | 课程关联迁移步骤（课程服务幂等执行）：PENDING/SUCCEEDED                          | plan.md#2.7、INV-18（文档补全待评审 2026-12-03） |
| local\_step      | VARCHAR(20)     | NOT NULL         | 岗位映射迁移步骤（本地事务）：PENDING/SUCCEEDED                             | plan.md#2.7、INV-18（文档补全待评审 2026-12-03） |
| diagnostic       | TEXT            | NULL             | 失败诊断（显式暴露，INV-07）                                          | plan.md#2.7（文档补全待评审 2026-12-03）   |
| created\_by      | BIGINT UNSIGNED | 无 FK              | 发起人（逻辑引用 user）                                             | 归纳（文档补全待评审 2026-12-03）           |
| version          | INT             | NOT NULL DEFAULT 1 | 乐观锁（重试接口"版本"，plan.md#3.3 409）                              | plan.md#3.3（文档补全待评审 2026-12-03）   |

> 唯一键(merge\_code) 见索引设计。合并单持久化进度、接口按 mergeId 幂等（plan.md#2.7）；课程关联迁移与最终提交分属不同本地事务，最终提交成功才停用源标签（INV-18、AC-46）；失败可重试且源标签保持启用。来源 plan.md#2.6/§2.7、AC-46。

### `course_db`（课程服务）

**curriculum 课程体系**（ENTITY-19）

| 字段             | 类型              | 约束       | 说明                | 来源             |
| -------------- | --------------- | -------- | ----------------- | -------------- |
| id             | BIGINT UNSIGNED | PK       |                   | 归纳             |
| major\_name    | VARCHAR(100)    | NOT NULL | 专业名称              | REQ-21、用户补充（必填） |
| academic\_year | VARCHAR(20)     | NOT NULL | 学年                | REQ-21、用户补充（必填） |
| version\_no    | VARCHAR(20)     | NOT NULL | 版本号               | REQ-21、用户补充（必填） |
| remark         | VARCHAR(500)    |          | 备注                | REQ-21、用户补充    |
| status         | VARCHAR(20)     | NOT NULL DEFAULT 'ACTIVE' | 状态（ACTIVE=已生效，DELETED=已删除）；删除=软删除置 DELETED，禁止物理删除 | REQ-21、AC-52、用户裁决 2026-12-11 |
| created\_by    | BIGINT UNSIGNED | 无 FK     | 创建人（逻辑引用 user）     | REQ-21         |

> 约束：UNIQUE(major\_name, academic\_year, version\_no)（唯一组合=归纳）。筛选查询：按学年+版本号切换查看（低容量维表，不建额外索引，归纳）。创建路径（R-I 裁决，用户 2026-11-25）：新建体系=CURRICULUM/INSERT 课程更新建议，专业负责人审批后成为正式体系；筛选仅显示已生效体系。删除（AC-52，用户裁决 2026-12-11）：软删除置 status=DELETED，仅限体系下无课程；数据保留可追溯；已删除行占用 uk 组合，同组合重建显式 409 不静默复活。

**course 课程**（ENTITY-20）

| 字段                   | 类型                         | 约束               | 说明                              | 来源            |
| -------------------- | -------------------------- | ---------------- | ------------------------------- | ------------- |
| id                   | BIGINT UNSIGNED            | PK               |                                 | 归纳            |
| curriculum\_id       | BIGINT UNSIGNED            | FK→curriculum    |                                 | REQ-21        |
| course\_name         | VARCHAR(100)               | NOT NULL         |                                 | REQ-21        |
| course\_code         | VARCHAR(50)                | NOT NULL, UNIQUE | 课程编码                            | REQ-21        |
| catalog              | VARCHAR(200)               |                  | 目录                              | REQ-21        |
| semester             | VARCHAR(20)                |                  | 开课学期                            | REQ-21        |
| credit               | DECIMAL(3,1)               |                  | 学分                              | REQ-21        |
| hours                | INT                        |                  | 学时                              | REQ-21        |
| owner\_user\_id      | BIGINT UNSIGNED            | 无 FK             | 负责人（逻辑引用 user\_db.sys\_user.id） | REQ-21、REL-18 |
| objective | TEXT                                 |                  | 课程定位与能力目标（UI 字段名；与"课程大纲"为两个不同字段，不合并） | REQ-21、用户补充（2026-11-25） |
| syllabus  | MEDIUMTEXT                           |                  | 课程大纲（与"课程定位与能力目标"分列）                  | REQ-21、用户补充（2026-11-25） |
| is\_new              | TINYINT NOT NULL DEFAULT 0 |                  | 新增标记（采纳/审批生效后置 1）               | REQ-26、AC-34  |

**course\_module 课程模块**（ENTITY-21）

| 字段          | 类型              | 约束        | 说明   | 来源     |
| ----------- | --------------- | --------- | ---- | ------ |
| id          | BIGINT UNSIGNED | PK        |      | 归纳     |
| course\_id  | BIGINT UNSIGNED | FK→course | 所属课程 | REQ-21 |
| module\_name | VARCHAR(100)   | NOT NULL  | 模块名  | REQ-21 |
| sort\_no    | INT             |           | 排序号  | 归纳     |
| is\_new     | TINYINT NOT NULL DEFAULT 0 |   | 新增标记 | AC-34  |

**skill\_knowledge\_point 技能知识点**（ENTITY-22）

| 字段                 | 类型                         | 约束                | 说明               | 来源     |
| ------------------ | -------------------------- | ----------------- | ---------------- | ------ |
| id                 | BIGINT UNSIGNED            | PK                |                  | 归纳     |
| module\_id         | BIGINT UNSIGNED            | FK→course\_module | 所属模块             | REQ-22 |
| skill\_point\_code | VARCHAR(50)                | NOT NULL, UNIQUE  | 技能点编码            | REQ-22 |
| name               | VARCHAR(200)               | NOT NULL          | 知识技能点名称（单字段，不拆分） | REQ-22 |
| ability\_goal      | VARCHAR(500)               |                   | 能力目标             | REQ-22 |
| 关联技能标签           | （关系，不设列）                  | 经 ENTITY-23 N:M    | 关联**标准技能标签**（多对多），存储于 knowledge\_point\_tag\_rel（REL-12），本表不冗余多值列 | REQ-22、INV-06、第 2 轮裁决 |
| is\_new            | TINYINT NOT NULL DEFAULT 0 |                   | 新增标记             | AC-34  |

**knowledge\_point\_tag\_rel 知识点标签关联**（ENTITY-23，REL-12）

| 字段                 | 类型              | 约束                            | 说明                                  | 来源     |
| ------------------ | --------------- | ----------------------------- | ----------------------------------- | ------ |
| id                 | BIGINT UNSIGNED | PK                            |                                     | 归纳     |
| knowledge\_point\_id | BIGINT UNSIGNED | FK→skill\_knowledge\_point    |                                     | REQ-22 |
| standard\_tag\_id  | BIGINT UNSIGNED | 无 FK                          | 类型化逻辑引用 data\_db.standard\_skill\_tag.id | REQ-27 |

> 约束：UNIQUE(knowledge\_point\_id, standard\_tag\_id)；索引(standard\_tag\_id) 见索引设计。多对多（第 2 轮裁决）。来源 REQ-22/27、INV-06。


**major\_suggestion\_batch 建议生成批次**（ENTITY-29）

| 字段               | 类型              | 约束               | 说明                                | 来源                |
| ---------------- | --------------- | ---------------- | --------------------------------- | ----------------- |
| id               | BIGINT UNSIGNED | PK               |                                   | 归纳                |
| batch\_code      | VARCHAR(30)     | NOT NULL, UNIQUE | 生成批次编码                            | REQ-24            |
| curriculum\_id   | BIGINT UNSIGNED | FK→curriculum    | 目标课程体系（学年+版本号）                   | 用户补充与裁决 2026-11-26 |
| analysis\_period | VARCHAR(20)     | NOT NULL         | 分析依据周期（可多个季度合并分析，如 2026 Q1-Q2）   | 用户补充与裁决 2026-11-26、2026-11-27 |
| scope            | VARCHAR(100)    | NOT NULL         | 建议范围勾选（专业方向/课程内容/知识技能点，逗号分隔组码）   | 用户补充与裁决 2026-11-26 |
| remark           | VARCHAR(500)    | NULL             | 补充说明（生成引导语）                       | 用户补充与裁决 2026-11-26 |
| sample\_count    | BIGINT          | NULL             | 分析样本数（界面展示"样本 N 条"）               | 用户补充 2026-11-26   |
| created\_by      | BIGINT UNSIGNED | 无 FK             | 发起人（逻辑引用 user）                     | 归纳                |
| task\_status     | VARCHAR(20)     | NOT NULL         | 生成任务状态：RUNNING/SUCCEEDED/FAILED（异步生成，202 AI 任务） | 用户补充 2026-11-26、INV-09 |
| ai\_diagnostic   | TEXT            | NULL             | 生成失败诊断（显式暴露）                        | INV-07、用户补充 2026-11-26 |

> 用户裁决 2026-11-26：生成弹窗批次参数独立成表；一次生成=一批次，批次 1:N 建议（REL-19）。来源 REQ-24/25。

**major\_adjustment\_suggestion 专业调整建议**（ENTITY-24）

| 字段                          | 类型                                           | 约束       | 说明                                      | 来源                      |
| --------------------------- | -------------------------------------------- | -------- | --------------------------------------- | ----------------------- |
| id                          | BIGINT UNSIGNED                              | PK       |                                         | 归纳                      |
| batch\_id                   | BIGINT UNSIGNED                              | FK→major\_suggestion\_batch | 生成批次（目标课程体系/分析周期/范围/补充说明见批次表）        | REQ-24/25、用户裁决 2026-11-26 |
| suggestion\_code            | VARCHAR(30)                                  | UNIQUE   | 建议编号（如 ADJ-2027-01）                     | 用户补充 2026-11-26        |
| recommended\_type           | VARCHAR(30)                                  | NOT NULL | 建议范围（一卡一范围）：专业方向 / 课程内容 / 知识技能点（十类建议类型已废止，用户裁决 2026-11-27） | REQ-24、用户裁决 2026-11-27 |
| priority                    | VARCHAR(10)                                  |          | 优先级（HIGH/MEDIUM/LOW）                    | 用户补充 2026-11-26        |
| title                       | VARCHAR(200)                                 | NOT NULL | 建议标题                                    | 用户补充 2026-11-26        |
| description                 | TEXT                                         |          | 建议描述                                    | 用户补充 2026-11-26        |
| basis\_summary              | VARCHAR(500)                                 | NULL     | 依据摘要指标（列表展示用）                          | 用户补充 2026-11-26        |
| responsible\_unit           | VARCHAR(100)                                 | NULL     | 责任单位                                    | 用户补充 2026-11-26        |
| target\_grade               | VARCHAR(20)                                  | NULL     | 目标年级（如 2027）                           | 用户补充 2026-11-26        |
| affected\_desc              | VARCHAR(200)                                 | NULL     | 影响范围描述（影响学生数/教学班）                       | 用户补充 2026-11-26        |
| basis\_source               | VARCHAR(500)                                 | NULL     | 依据来源                                    | 用户补充 2026-11-26        |
| ai\_confidence              | DECIMAL(5,2)                                 | NULL     | 模型置信度（%）                                | 用户补充 2026-11-26        |
| source\_import\_id          | BIGINT UNSIGNED                              | 无 FK     | 快照来源导入批次（逻辑引用 data\_db.import\_task.id） | INV-11、REL-18           |
| status                      | ENUM(PENDING\_UPDATE/EFFECTIVE/NOT\_ADOPTED) | NOT NULL | 待更新 / 已生效 / 不采纳（未采纳前显示"待更新"，采纳即生效）      | 2026-11-25 状态机裁决、REQ-25 |
| snapshot\_json              | JSON                                         |          | 依据快照（只写不查）                              | INV-11、第 2 轮裁决          |
| ai\_diagnostic              | TEXT                                         | NULL     | AI 生成诊断（依据不足时显式）                        | REQ-25、INV-07           |
| version                     | INT NOT NULL DEFAULT 1                       |          | 乐观锁，防丢失更新                               | plan.md 事务表             |
| review\_comment             | VARCHAR(500)                                 | NULL     | 采纳/不采纳意见                                | AC-31                   |
| reviewed\_by / reviewed\_at | BIGINT UNSIGNED NULL / DATETIME NULL         |          | 专业负责人（逻辑引用 user）                        | REQ-25                  |

> 建议及其依据的分析范围仅限 AI 判定为软数智云企业的岗位数据（用户裁决 2026-11-26，spec 术语/REQ-24 已同步）；snapshot\_json 口径=该范围内的分析结果。卡片范围=本表 recommended\_type（三类，一卡一范围，用户裁决 2026-11-27，十类建议类型已废止）；UI 三组筛选=recommended\_type 直接映射（专业方向/课程内容/知识技能点）；UI 卡片状态"待确认"为原型旧文案，以状态机裁决（待更新/已生效/不采纳）为准。

**major\_suggestion\_item 专业调整建议项**（ENTITY-25）

| 字段                 | 类型              | 约束       | 说明                                       | 来源     |
| ------------------ | --------------- | -------- | ---------------------------------------- | ------ |
| id                 | BIGINT UNSIGNED | PK       |                                          | 归纳     |
| suggestion\_id     | BIGINT UNSIGNED | FK→major\_adjustment\_suggestion |                    | REQ-25 |
| target\_type       | VARCHAR(30)     | NULL     | 变更对象类型                                   | REQ-25 |
| target\_id         | BIGINT          | NULL     | 类型化逻辑引用                                  | REQ-25 |
| change\_payload    | JSON            |          | 变更内容                                     | REQ-25 |
| impact\_assessment | VARCHAR(1000)   | NULL     | 调整影响                                     | AC-30  |
| basis\_ref         | VARCHAR(100)    | NULL     | 依据在快照中的定位                               | INV-11 |

> 明细表（第 2 轮裁决）；建议范围已上移至建议卡片 recommended\_type（裁决 A 2026-11-26，2026-11-27 修订为三类范围），本表只存变更内容。来源 REQ-24/25、AC-30/31。

**course\_update\_suggestion 课程更新建议**（ENTITY-26）

| 字段                        | 类型                          | 约束       | 说明                                       | 来源            |
| ------------------------- | --------------------------- | -------- | ---------------------------------------- | ------------- |
| id                        | BIGINT UNSIGNED             | PK       |                                          | 归纳            |
| suggestion\_code          | VARCHAR(30)                 | UNIQUE   | 建议编码                                     | REQ-26        |
| status                    | VARCHAR(20)                 | NOT NULL | PENDING/EFFECTIVE/REJECTED/ABANDONED（待审批/已生效/已驳回/已放弃） | REQ-26        |
| created\_by               | BIGINT UNSIGNED             | 无 FK     | 提交教师（逻辑引用 user）                          | REQ-26        |
| version                   | INT                         | DEFAULT 1 | 乐观锁                                      | plan.md 事务表   |
| review\_comment           | VARCHAR(500)                | NULL     | 审批意见                                     | AC-33         |
| reviewed\_by / reviewed\_at | BIGINT UNSIGNED NULL / DATETIME NULL | | 专业负责人（逻辑引用 user）/ 审批时刻                   | REQ-26        |

> 驳回后可重提或放弃（AC-32/33）。来源 REQ-26。

**course\_update\_item 课程更新变更项**（ENTITY-27）

| 字段              | 类型              | 约束       | 说明                                       | 来源     |
| --------------- | --------------- | -------- | ---------------------------------------- | ------ |
| id              | BIGINT UNSIGNED | PK       |                                          | 归纳     |
| suggestion\_id  | BIGINT UNSIGNED | FK→course\_update\_suggestion |                    | REQ-26 |
| change\_type    | VARCHAR(10)     | NOT NULL | INSERT/UPDATE                            | REQ-26 |
| target\_type    | VARCHAR(30)     | NOT NULL | CURRICULUM/COURSE/COURSE\_MODULE/SKILL\_KNOWLEDGE\_POINT | REQ-26 |
| target\_id      | BIGINT          | NULL     | 逻辑引用（修改时定位对象；INSERT 时为空）                | REQ-26 |
| change\_payload | JSON            |          | 变更内容                                     | REQ-26 |

**course\_audit\_record 课程操作审计**（ENTITY-28）

| 字段                        | 类型                        | 约束        | 说明                          | 来源        |
| ------------------------- | ------------------------- | --------- | --------------------------- | --------- |
| id                        | BIGINT UNSIGNED           | PK        |                             | 归纳        |
| user\_id                  | BIGINT UNSIGNED           | NULL，无 FK | 操作人（逻辑引用 user）              | REQ-29    |
| username                  | VARCHAR(50)               |           | 操作人账号快照                     | 归纳        |
| action                    | VARCHAR(100)              | NOT NULL  | 操作动作（采纳、审批、驳回等）        | REQ-29    |
| target\_type / target\_id | VARCHAR(50) / BIGINT NULL |           | 操作对象                        | 归纳        |
| detail                    | JSON                      |           | 操作明细                        | 归纳        |

> 结构同 sys\_audit\_record（含 created\_at 通用列）。INV-12/15 相关。来源 REQ-29/30。

### 索引设计

| 索引名                                          | 表                                                            | 字段                                                               | 类型   | 创建依据                                       | 来源                 |
| -------------------------------------------- | ------------------------------------------------------------ | ---------------------------------------------------------------- | ---- | ------------------------------------------ | ------------------ |
| uk\_username                                 | sys\_user                                                    | username                                                         | 唯一   | 登录唯一性                                      | REQ-01             |
| idx\_audit\_user\_time / idx\_audit\_time    | sys\_audit\_record、data\_audit\_record、course\_audit\_record | (user\_id, created\_at) / (created\_at)                          | 普通   | 审计检索与按时间导出                                 | REQ-29/30、AC-37/39 |
| idx\_chunk\_session                          | upload\_chunk                                                | (session\_id, chunk\_no)                                         | 唯一   | 断点续传查询已接收分片                                | AC-47              |
| uk\_task\_code                               | import\_task                                                 | task\_code                                                       | 唯一   | 任务编码                                       | REQ-07             |
| idx\_task\_status\_pending                   | import\_task                                                 | (status, pending\_at)                                            | 普通   | 超时清理扫描、排队/串行调度                             | AC-40/49           |
| idx\_dedup                                   | raw\_recruitment\_record                                     | (cleaned\_company\_name, cleaned\_position\_name, publish\_time) | 普通复合 | 判重比对（含历史）加速；**不建唯一**：发布时间缺失视为同一取值，判重在业务层执行 | REQ-06、INV-01      |
| idx\_record\_task                            | raw\_recruitment\_record                                     | task\_id                                                         | 普通   | 任务维度记录查询/删除                                | REQ-04、AC-40       |
| idx\_record\_formal                          | raw\_recruitment\_record                                     | (is\_formal, is\_duplicate, is\_discarded, city)                 | 普通复合 | 统计/看板按有效正式数据+城市过滤                          | REQ-09～16、REQ-02   |
| idx\_record\_publish                         | raw\_recruitment\_record                                     | publish\_time                                                    | 普通   | 趋势按发布时间逐月统计                                | REQ-11、外部约束 5      |
| idx\_mapping\_task                           | import\_field\_mapping                                       | (task\_id, source\_field)                                        | 唯一   | 映射确认                                       | REQ-05             |
| uk\_tag\_mapping\_raw                        | skill\_tag\_mapping                                          | raw\_tag\_id                                                     | 唯一   | **多对一裁决**：一原始标签只映射一标准标签                    | 第 2/3 轮裁决          |
| uk\_tagging\_task\_type                      | ai\_tagging\_task                                            | (task\_id, tag\_type)                                            | 唯一   | 幂等重试环节定位                                   | INV-17、AC-45       |
| idx\_raw\_tag\_record / idx\_raw\_tag\_text  | raw\_skill\_tag                                              | record\_id / tag\_text                                           | 普通   | 记录追溯 / 原文检索                                | INV-03             |
| uk\_tag\_name                                | standard\_skill\_tag                                         | tag\_name                                                        | 唯一   | 标签统一维护                                     | REQ-19             |
| idx\_tag\_category                           | standard\_skill\_tag                                         | category\_id                                                     | 普通   | 分类浏览                                       | REQ-19             |
| idx\_tag\_mapping\_std                       | skill\_tag\_mapping                                          | standard\_tag\_id                                                | 普通   | 合并迁移与反查                                    | INV-18             |
| uk\_tag\_merge\_code                         | tag\_merge\_order                                            | merge\_code                                                     | 唯一   | 合并单 mergeId 幂等                              | plan.md#2.7、AC-46  |
| uk\_target\_enterprise                       | target\_enterprise                                           | enterprise\_name                                                 | 唯一   | 清单去重                                       | REQ-10             |
| uk\_model\_name                              | sys\_model\_access                                           | model\_name                                                      | 唯一   | 模型登记去重                                     | REQ-32             |
| uk\_curriculum                               | curriculum                                                   | (major\_name, academic\_year, version\_no)                       | 唯一   | 课程体系版本定位                                   | REQ-21（归纳）         |
| uk\_course\_code                             | course                                                       | course\_code                                                     | 唯一   | 课程编码                                       | REQ-21             |
| idx\_module\_course / idx\_skp\_module       | course\_module / skill\_knowledge\_point                     | course\_id / module\_id                                          | 普通   | 层级遍历                                       | REQ-21/22          |
| uk\_skp\_code                                | skill\_knowledge\_point                                      | skill\_point\_code                                               | 唯一   | 技能点编码                                      | REQ-22             |
| uk\_kp\_tag                                  | knowledge\_point\_tag\_rel                                   | (knowledge\_point\_id, standard\_tag\_id)                        | 唯一   | 关联去重                                       | 第 2 轮裁决            |
| idx\_kp\_tag\_std                            | knowledge\_point\_tag\_rel                                   | standard\_tag\_id                                                | 普通   | 课程覆盖/缺口统计                                  | REQ-27、AC-35       |
| idx\_sugg\_status / idx\_sugg\_batch         | major\_adjustment\_suggestion                                | status / batch\_id                                               | 普通   | 建议列表与评审进度                                  | REQ-25             |
| uk\_batch\_code                             | major\_suggestion\_batch                                    | batch\_code                                                      | 唯一   | 生成批次编码                                      | REQ-24、用户裁决 2026-11-26 |
| idx\_item\_sugg                              | major\_suggestion\_item、course\_update\_item                 | suggestion\_id                                                   | 普通   | 明细加载                                       | AC-31              |
| idx\_update\_status / idx\_update\_creator   | course\_update\_suggestion                                   | status / created\_by                                             | 普通   | 审批列表与教师本人稿                                 | REQ-26             |

> 索引来源标注：除注明"归纳/裁决"者外，其余均直接对应所列 REQ/AC 查询路径；分页列表默认按 id 或 created\_at 排序走主键/时间索引（归纳）。

## 数据完整性约束

| 约束     | 内容                                                                                                                                                                                            | 来源                       |
| ------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------ |
| 主键约束   | 全部表 BIGINT UNSIGNED 自增主键（第 4 轮裁决：服务内自增+类型化引用）                                                                                                                                                 | 用户裁决                     |
| 外键约束   | 服务内 FK 完整保留（默认 RESTRICT；例外：raw\_recruitment\_record/import\_field\_mapping/ai\_tagging\_task → import\_task 为 CASCADE，支撑 AC-40 待处理超时"任务+未发布暂存记录"一并删除）；跨服务一律无 FK                               | 用户裁决、AC-40、INV-02        |
| 唯一约束   | 见索引设计"唯一"行（账号、任务编码、编码类字段、映射键、关联键）                                                                                                                                                             | 对应 REQ                   |
| 检查约束   | 薪资：CHECK(salary\_min IS NULL OR salary\_min >= 0)、CHECK(salary\_max IS NULL OR salary\_max >= 0)、CHECK(salary\_min IS NULL OR salary\_max IS NULL OR salary\_min <= salary\_max)；枚举域由 ENUM 承载 | REQ-07、AC-41             |
| 业务规则约束 | 判重（含历史比对、先出现者有效）在 Service 层执行，不以数据库唯一约束替代（发布时间缺失视为同一取值，NULL 语义不适配唯一索引）                                                                                                                        | REQ-06、INV-01            |
| 状态迁移约束 | 建议/任务状态机迁移在 Service 层校验（采纳即生效在单事务内校验状态+应用正式变更+追加审计+version 条件更新）                                                                                                                              | REQ-25/26/28、plan.md 事务表 |
| 发布前置约束 | 正式导入前在本地事务复核全部打标子任务 SUCCESS，任一失败或未结束不发布（幂等：条件状态迁移，重复回调返回既有结果）                                                                                                                                 | INV-10/17、AC-36/45       |
| 触发器    | 不使用；业务规则由 Service 层承载，避免隐式逻辑（plan.md 职责隔离、极简原则）                                                                                                                                               | 归纳                       |

## 数据字典

### 枚举值定义

| 枚举                                          | 值                                                                                | 含义                                        | 来源                 |
| ------------------------------------------- | -------------------------------------------------------------------------------- | ----------------------------------------- | ------------------ |
| import\_task.status                         | QUEUED / PENDING / PROCESSED / ANALYZING / COMPLETED / FAILED                    | 排队中 / 待处理 / 已处理 / 分析中 / 已完成 / 失败          | REQ-04             |
| ai\_tagging\_task.status                    | PENDING / RUNNING / SUCCESS / FAILED                                             | 待执行 / 执行中 / 已成功 / 已失败                     | INV-09、plan.md 状态机 |
| ai\_tagging\_task.tag\_type                 | SKILL\_EXTRACT\_MAP / AI\_COLLABORATIVE / ENTERPRISE\_TRACK / JOB\_FAMILY        | 技能抽取映射 / AI 协同 / 软数智云企业 / 岗位族             | REQ-18/20          |
| import\_field\_mapping.match\_type          | CACHE / EXACT / DICT / AI\_SEMANTIC / MANUAL（NULL=无匹配）                          | 缓存 / 完全 / 字典 / AI 语义 / 人工匹配；AI 响应"待确认"档落 NULL；AI 语义匹配置信度存 confidence 列 | REQ-05、用户裁决 2026-11-26 |
| import\_field\_mapping.status               | PENDING / CONFIRMED / UNMAPPED                                                   | 待确认 / 已确认 / 未映射                           | REQ-05             |
| raw\_recruitment\_record.software\_category | SOFTWARE\_DEV / DATA\_AI / TEST\_OPS / OTHER                                     | 软件研发 / 数据与 AI / 测试运维 / 其他岗位               | REQ-20             |
| standard\_skill\_tag.status                 | ACTIVE / DISABLED                                                                | 启用 / 停用（合并后停用）                            | INV-18             |
| skill\_tag\_category.category\_name         | AI 工程 / 软件研发 / 基础架构与云服务 / 数据工程 / 测试与质量 / 安全合规与其他                    | 六类固定标签分类                                  | REQ-19             |
| major\_adjustment\_suggestion.status        | PENDING\_UPDATE / EFFECTIVE / NOT\_ADOPTED                                       | 待更新（AI 出建议后未被采纳前显示）/ 已生效（采纳即生效）/ 不采纳      | 2026-11-25 状态机裁决   |
| major\_adjustment\_suggestion.recommended\_type | MAJOR\_DIRECTION / COURSE\_CONTENT / SKILL\_POINT | 专业方向 / 课程内容 / 知识技能点（一卡一范围；十类建议类型已废止，用户裁决 2026-11-27） | REQ-24、用户裁决 2026-11-27 |
| major\_adjustment\_suggestion.priority      | HIGH / MEDIUM / LOW                                              | 高 / 中 / 低优先级                                                    | 用户补充 2026-11-26   |
| major\_suggestion\_batch.task\_status       | RUNNING / SUCCEEDED / FAILED                                       | 生成任务执行中 / 已成功 / 已失败（异步）                                       | 用户补充 2026-11-26   |
| course\_update\_suggestion.status           | PENDING / EFFECTIVE / REJECTED / ABANDONED                                       | 待审批 / 已生效 / 已驳回 / 已放弃                     | REQ-26、AC-33       |
| course\_update\_item.change\_type           | INSERT / UPDATE                                                                  | 新增 / 修改                                   | REQ-26             |
| course\_update\_item.target\_type           | CURRICULUM / COURSE / COURSE\_MODULE / SKILL\_KNOWLEDGE\_POINT                   | 变更对象四类                                    | REQ-26             |
| sys\_role.data\_scope\_code                 | SYSTEM\_ONLY / LOCAL\_PUBLIC / LOCAL\_REGION\_READONLY / AUTHORIZED / GLOBAL     | 系统配置 / 本校+公开统计 / 本校+长三角只读 / 授权范围 / 全校业务数据 | REQ-02、角色表         |

### 数据格式规范

- 时间：DATETIME，业务时区 Asia/Shanghai，格式 `YYYY-MM-DD HH:MM:SS`；日期型语义（如年度）用 VARCHAR 保留原格式（归纳）。
- 金额：DECIMAL(12,2)，非负；**薪资单位随导入源字段，spec 未明示统一单位（待确认项 R-C）**。
- 文本：utf8mb4；JD 长文本 MEDIUMTEXT；诊断/大纲 TEXT/MEDIUMTEXT。
- 布尔：TINYINT(1)，1=是 0=否。
- JSON：依据快照（snapshot\_json）、审计明细（detail）、变更内容（change\_payload）；快照结构由生成时约定，只写不查。
- 业务编码：大写字母/数字（如任务编码、技能点编码），唯一约束保障。

### 来源字段映射规范（用户补充，2026-11-25）

招聘网站导出文件的来源字段与 `raw_recruitment_record` 系统字段的对应关系如下。该表为**标准系统字段词表**：`import_field_mapping.target_field` 取值以此为准，"字典匹配"（REQ-05）以此为词表，其他来源文件的表头按此映射。字段类型与长度为归纳值；"仅保留"表示原值保存、暂无查询统计口径（假设⑧）。

| 来源字段（招聘网站导出）   | 系统字段（raw\_recruitment\_record）             | 仅保留 | 说明                                     | 来源                  |
| --------------- | --------------------------------------- | --- | -------------------------------------- | ------------------- |
| 公司名称            | company\_name + cleaned\_company\_name   | 否  | 原值 + 基础清洗值（判重键）                        | 用户补充、REQ-06、INV-01  |
| 公司简介            | company\_intro                          | 是  | 原值保存，暂无查询统计口径                          | 用户补充（2026-11-26）     |
| 公司规模            | company\_size                           | 是  | 原值保存，暂无查询统计口径                          | 用户补充（2026-11-26）     |
| 公司地址            | company\_address                        | 是  | 原值保存，暂无查询统计口径                          | 用户补充（2026-11-26）     |
| 行业              | industry                                | 是  | 原值保存，暂无查询统计口径                          | 用户补充（2026-11-26）     |
| 关联公司名称          | related\_company\_name                  | 是  | 仅保留，不参与判重                              | 用户补充                |
| 工作地点            | city                                    | 否  | 取城市值（数据范围归属、区域对比判定）                    | 用户补充、REQ-02/13、归纳   |
| 工作地点所在区域        | work\_region                            | 是  | 仅保留                                    | 用户补充                |
| 岗位              | position\_name + cleaned\_position\_name | 否  | 原值 + 基础清洗值（判重键）                        | 用户补充、REQ-06、INV-01  |
| 职位描述            | jd\_text                                | 否  | 分类与打标输入                                | 用户补充、REQ-20         |
| 招聘需求            | recruitment\_req                        | 是  | 原值保存，暂无查询统计口径                          | 用户补充（2026-11-26）     |
| 职位状态            | job\_status                             | 是  | 原值保存，暂无查询统计口径                          | 用户补充（2026-11-26）     |
| 所属部门            | department                              | 是  | 仅保留                                    | 用户补充                |
| 待遇              | salary\_text → salary\_min / salary\_max | 否  | 原值保留；解析值用于薪资溢价                         | 用户补充、REQ-12、归纳     |
| 福利              | welfare                                 | 是  | 仅保留                                    | 用户补充                |
| 下属人数            | subordinate\_count                      | 是  | 原文本保留，枚举语义待确认                          | 用户补充、待确认 R-G        |
| 工作年限            | experience                              | 否  | 招聘要求（别名"经验"同义映射）                       | 用户补充、REQ-04 归纳、用户裁决 2026-11-26 |
| 年龄要求            | age\_requirement                        | 是  | 仅保留                                    | 用户补充                |
| 语言要求            | language\_requirement                   | 是  | 仅保留                                    | 用户补充                |
| 职位类型            | job\_type                               | 是  | 原始职位类型（区别于 AI 岗位族归类），枚举语义待确认            | 用户补充、待确认 R-G        |
| 学历要求            | education                               | 否  | 招聘要求（别名"学历"同义映射）                       | 用户补充、REQ-04 归纳、用户裁决 2026-11-26 |
| 专业要求            | major\_requirement                      | 是  | 仅保留                                    | 用户补充                |
| 性别要求            | gender\_requirement                     | 是  | 仅保留                                    | 用户补充                |
| 发布日期            | publish\_time                           | 否  | 判重键之一（缺失视为同一取值）、趋势口径                  | 用户补充、REQ-06/11、INV-01 |

> 别名映射（用户裁决 2026-11-26）：来源表头"经验"归一至"工作年限"（experience），"学历"归一至"学历要求"（education）；字典匹配（DICT）按别名同义命中。

### 字段说明

逐字段说明见"逻辑数据模型"各表的"说明/来源"列；未单独说明的常规列（id、created\_at、updated\_at）按"通用列约定"。

## 非功能需求

| 类别   | 数据侧要求                                                                                       | 来源             |
| ---- | ------------------------------------------------------------------------------------------- | -------------- |
| 性能   | 10 万条原始记录、20 并发、普通查询 ≤3 秒；靠索引+实时聚合满足，**不建物化汇总表**（假设②）                                       | 非功能需求性能/容量     |
| 容量   | 单文件默认上限 3GB、大文件阈值 500MB 存配置文件（不入表）；大文件分批入库不整单装入对象                                           | REQ-04、NFR     |
| 安全性  | 密码/令牌仅存哈希；数据范围在服务端按 sys\_role.data\_scope\_code 校验（INV-05）；审计员只读（INV-15）；管理员不参与业务审批（INV-16） | NFR 安全与权限      |
| 可审计性 | 登录与关键操作留痕，日志保留 ≥1 年；审计导出与查询范围一致                                                             | NFR 可审计性、AC-39 |
| 可靠性  | AI 失败不丢已存数据（诊断列显式暴露）；备份 RPO≤24h、RTO≤8h（仅记录需求边界，不涉实施方案）                                      | NFR 可靠性、REQ-03 |

## 数据生命周期管理

| 数据                  | 保留 / 删除规则                                             | 来源           |
| ------------------- | ----------------------------------------------------- | ------------ |
| 原始招聘记录（已确认进入后续流程）   | 永久保留（含重复标记记录）                                         | INV-02       |
| 未发布暂存记录 + 任务 + 临时文件 | 进入待处理后 2 小时未人工确认 → 直接删除（pending\_at 起点；排队/上传/解析时间不计入） | INV-02、AC-40 |
| 废弃数据                | 保留 90 天后清理（discarded\_at 起点，调度清理）                     | INV-08、AC-41 |
| 原始技能标签              | 永久保留，不得被映射覆盖                                          | INV-03       |
| 审计记录                | ≥1 年                                                  | NFR          |
| 登录令牌                | 存 Redis（键前缀 `user:token:`），TTL 自动失效，注销主动删除；数据可重建（重新登录），不纳入备份 | 归纳           |
| 上传分片与临时文件           | 随会话/任务生命周期清理                                          | 归纳           |
| 课程正式内容 / 建议 / 变更项   | 长期保留（驳回稿可重提或放弃，原正式课程不变）                               | INV-12、AC-33 |
| 归档                  | 暂无归档需求：报告取自以往全部导入数据汇总，数据不归档（暂无）                       | REQ-09 归纳    |
| 备份 / 恢复             | 每日备份，RPO≤24h、RTO≤8h（仅记录责任边界，不展开运维方案）                  | REQ-03       |
| 模型用量（ModelUsage）    | 不落库、不建表、不缓存；每次查看实时透传大模型平台套餐余量，仅供系统管理员查看              | REQ-31       |

## 外部依赖与集成

| 外部对象           | 数据边界 / 同步对象                                    | 一致性要求                                    | 来源                |
| -------------- | ---------------------------------------------- | ---------------------------------------- | ----------------- |
| Excel/CSV 手工文件 | 上传会话/分片→导入任务→暂存→正式；一次性入库，无反向同步                 | 文件解析失败不得产生空任务；超限显式拒绝                     | 外部约束 2            |
| AI 大模型 API     | 仅请求/响应，无持久化数据交换；AI 服务不落业务库（技术日志除外，不入业务 schema）；调用模式：**字段映射预映射=同步任务**，其余 AI 能力（打标、分类、标记、归类、目标企业软数智云判定、建议生成）=**异步任务** | 失败显式暴露+诊断保留+可重试，成果不丢；异步任务状态/诊断显式跟踪（任务表或标记列） | 外部约束 1、INV-07、INV-09（2026-11-26 修订）、用户补充 2026-11-26 |
| 内部跨服务 REST     | 逻辑引用一致性：知识点关联标签、建议快照、审计用户 ID                | 业务层校验存在性；标签合并跨服务幂等迁移（INV-18）；失败可重试、不报告完成 | plan.md ADR-04/05 |
| 大模型套餐余量接口    | 仅请求/响应查询套餐余量（ModelUsage），实时透传不落库                   | 失败显式提示，不展示空值或伪造数值                              | 外部约束 10（REQ-31） |

## 风险、假设与待确认项

### 假设（未经用户逐项确认，实施前可复核）

| 编号     | 假设                                 | 影响                         |
| ------ | ---------------------------------- | -------------------------- |
| 假设①    | 审计无中央副本表，查询时跨服务汇总，任一分片不可用显式失败      | 审计查询/导出实现方式                |
| 假设②    | 看板统计不物化汇总表，查询时实时聚合（10 万条/3 秒可满足）   | 若性能不达需补汇总表                 |
| 假设③    | 密码仅存哈希                             | 安全基线                       |
| 假设④    | 原始技能标签按记录保存、不去重                    | raw\_skill\_tag 行数=记录×标签   |
| 假设⑤    | 报告不建实体表，仅文档导出（B-05）                | 无 report 表                 |
| 假设⑥    | 标签合并审计并入 data\_audit\_record       | INV-18 审计留存                |
| 假设⑦    | AI 服务技术调用日志不入业务库                   | AI 服务无 schema              |
| 假设 R-A | 用户-角色为 N:N（支持一人多角色，取权限并集）；spec 未明示 | sys\_user\_role 结构         |
| 假设 R-B | curriculum 以（专业名称+学年+版本号）唯一        | 课程体系定位                     |
| 假设 R-C | 薪资单位随导入源字段，无统一换算                   | 溢价计算口径（REQ-12 按数值比较，隐含同单位） |
| 假设⑧    | 新增来源字段列以原文本保留，不建枚举与约束，暂不参与筛选/统计（spec 无对应口径） | 若后续需按这些字段筛选或统计，须先补口径评审再补索引     |

### 待确认项

| 编号  | 条目                   | 推荐方案                             | 影响                       |
| --- | -------------------- | -------------------------------- | ------------------------ |
| R-D | 长三角城市清单存储形态          | 独立表 sys\_region\_city（用户裁决 2026-11-27，便于成员校验与审计） | REQ-02 城市清单维护            |
| R-E | 报告生成是否留痕             | 不留痕（YAGNI，导出即产物）                 | 是否增 report\_record 表     |
| R-G | 职位类型、下属人数等来源字段是否进入筛选、统计或明细展示 | 当前仅保留原值、不建索引与枚举（spec 无查询依据）    | 索引、枚举与展示字段设计           |
| R-H（已裁决） | "生成独立的版本变更记录"（课程治理界面提示语）的承载形态      | 用户裁决 2026-11-25：不建新表，按课程体系版本聚合课程更新建议+审批记录即变更记录 | 无新增表               |
| R-I（已裁决） | 新建课程体系的生效路径 | 用户裁决 2026-11-25：创建=CURRICULUM/INSERT 课程更新建议，审批后成为正式体系（与 spec INV-12/B-04/REQ-26 一致，spec 无需修订） | curriculum 不加状态列，草稿在建议域表达 |

### 风险

| 风险               | 影响与缓解                      | 来源           |
| ---------------- | -------------------------- | ------------ |
| 跨服务无 FK，逻辑引用可能悬空 | 业务层存在性校验+幂等迁移+数据巡检；不静默容忍悬空 | ADR-05、用户裁决  |
| 判重键含可空发布时间       | 业务层判重按"缺失视为同一取值"处理，索引仅加速   | INV-01       |
| 审计分片不可用          | 审计查询/导出显式失败，不返回伪造空结果       | REQ-29/30    |
| JSON 快照不可 SQL 检索 | 只写不查的定位约束；如需检索须先评审修订       | INV-11       |
| 标签合并跨服务迁移部分失败    | 合并状态可重试失败、源标签最终提交前不停用      | INV-18、AC-46 |

## 追溯关系矩阵

### ENTITY → REQ

| ENTITY                      | REQ / INV / AC                           |
| --------------------------- | ---------------------------------------- |
| ENTITY-01～04 用户/角色/权限/参数 | REQ-01/02/03、INV-05/15/16 |
| ENTITY-30 长三角城市清单           | REQ-02/13                            |
| ENTITY-05/18/28 审计（三分片）     | REQ-29/30、AC-37～39                       |
| ENTITY-06 调度任务              | REQ-03                                   |
| ENTITY-07/08 上传会话/分片        | REQ-04、AC-47/48                          |
| ENTITY-09 导入任务              | REQ-04/05/07/28、INV-09/10、AC-40/42/49/50 |
| ENTITY-10 原始招聘记录            | REQ-04/06/07、INV-01/02、AC-41、用户补充来源字段（2026-11-25） |
| ENTITY-11 字段映射 | REQ-05、AC-07/44 |
| ENTITY-12 打标子任务             | REQ-08/28、INV-09/10/17、AC-42/45          |
| ENTITY-13/14/15/16 标签域      | REQ-18/19、INV-03/18、AC-25/46             |
| ENTITY-17 目标企业              | REQ-10、外部约束 7                            |
| ENTITY-19～22 课程域            | REQ-21/22、INV-06、AC-27/28                |
| ENTITY-23 知识点标签关联           | REQ-22/27、INV-06、AC-35                   |
| ENTITY-24/25 专业调整建议+项       | REQ-24/25、INV-11、AC-30/31/32             |
| ENTITY-29 建议生成批次            | REQ-24/25、用户裁决（2026-11-26）             |
| ENTITY-26/27 课程更新建议+项       | REQ-26、INV-12、AC-32/33/34                |

### REL → REQ

| REL             | REQ / INV / AC                |
| --------------- | ----------------------------- |
| REL-01～03 身份域关系 | REQ-01/29                     |
| REL-04/05 上传与任务 | REQ-04、AC-47                  |
| REL-06～08 导入域关系 | REQ-04/05/08、INV-09           |
| REL-09～11 标签域关系 | REQ-18/19、INV-03/18           |
| REL-12 知识点↔标签   | REQ-22/27、INV-06（第 2 轮裁决 N:M） |
| REL-13～15 课程层级  | REQ-21/22                     |
| REL-16/17 建议明细  | REQ-24/25/26、AC-31            |
| REL-19 生成批次→建议  | REQ-24/25、用户裁决（2026-11-26）       |
| REL-18 跨服务逻辑引用  | plan.md ADR-05（第 1 轮裁决）       |

### TABLE → REQ

全部表即上文 ENTITY 清单"表名"列，逐表 REQ 归属见 LDM 各表"来源"列（TABLE 与 ENTITY 一一对应，不另复制）。

### FIELD / CONSTRAINT / INDEX → REQ | 归纳 | 假设 | 待确认

| 设计项                                                                         | 类型             | 来源               |
| --------------------------------------------------------------------------- | -------------- | ---------------- |
| raw\_recruitment\_record.cleaned\_\*、判重三列与 idx\_dedup                       | FIELD/INDEX    | REQ-06、INV-01    |
| is\_duplicate/duplicate\_of\_id/is\_discarded/discarded\_at/missing\_fields | FIELD          | INV-01/08、AC-41  |
| import\_task.pending\_at 与 idx\_task\_status\_pending                       | FIELD/INDEX    | REQ-05、AC-40     |
| 薪资 CHECK 约束                                                                 | CONSTRAINT     | REQ-07、AC-41     |
| skill\_tag\_mapping.uk(raw\_tag\_id)                                        | CONSTRAINT     | 第 2/3 轮裁决（多对一）   |
| knowledge\_point\_tag\_rel.uk(kp\_id, tag\_id)                              | CONSTRAINT     | 第 2 轮裁决（N:M）     |
| major\_adjustment\_suggestion.status 枚举（待更新/已生效/不采纳）                        | FIELD          | 2026-11-25 状态机裁决 |
| snapshot\_json / change\_payload                                            | FIELD          | INV-11、第 2 轮裁决   |
| version 乐观锁列                                                                | FIELD          | plan.md 事务表      |
| is\_new 新增标记                                                                | FIELD          | REQ-26、AC-34     |
| import\_task CASCADE 删除链                                                    | CONSTRAINT     | AC-40、INV-02     |
| 跨服务无 FK、类型化引用                                                               | CONSTRAINT     | 用户裁决（ADR-05）     |
| sys\_user\_role N:N                                                         | REL/CONSTRAINT | 假设 R-A           |
| curriculum.uk(major, year, version)                                         | CONSTRAINT     | 假设 R-B           |
| 薪资单位不做换算                                                                    | FIELD          | 假设 R-C           |
| 报告留痕                                                                        | TABLE          | 待确认 R-E          |
| raw\_recruitment\_record 来源字段列（related\_company\_name、work\_region、welfare 等 11 列） | FIELD          | 用户补充（2026-11-25）；类型/长度=归纳 |
| 新增来源字段索引与枚举                                                              | INDEX          | 待确认 R-G          |
| sys\_user.department / city（工号=单一账号字段；角色/范围/权限说明派生不加列）                                | FIELD          | 用户裁决（2026-11-26） |
| target\_enterprise.is\_soft\_data\_intel\_cloud（AI 判定布尔：1=是/0=否/NULL=未判定）                          | FIELD          | 用户裁决（2026-11-26）、INV-04 |
| major\_adjustment\_suggestion 建议分析范围=软数智云企业数据                                              | FIELD/约束       | 用户裁决（2026-11-26）、REQ-24 |
| 建议卡片新列（suggestion\_code/type、priority、title、basis\_summary、责任单位/年级/影响/来源/置信度）        | FIELD | 用户补充与裁决（2026-11-26）、REQ-24/25 |
| major\_suggestion\_batch 生成批次表、batch\_id 替换 batch\_code、item\_type 上移至 suggestion\_type        | TABLE/FIELD    | 用户裁决（2026-11-26）              |
| AI 调用模式（字段映射同步；其余 AI 能力异步）+ major\_suggestion\_batch.task\_status/ai\_diagnostic       | 约束/FIELD     | 用户补充 2026-11-26、INV-07/09     |
| 版本变更记录承载（建议+审批记录聚合，不建新表）                                                 | TABLE          | R-H 裁决（用户 2026-11-25） |
| 新建课程体系=CURRICULUM/INSERT 建议，审批后生效                                            | CONSTRAINT     | R-I 裁决（用户 2026-11-25） |

### ENTITY / REL → 风险 / 假设 / 待确认

| 对象                     | 关联项                       |
| ---------------------- | ------------------------- |
| ENTITY-23、REL-18       | 风险：逻辑引用悬空（缓解：业务校验+巡检）     |
| ENTITY-10              | 风险：判重 NULL 时间语义（缓解：业务层判重） |
| ENTITY-05/18/28、REL-03 | 假设①：审计无中央副本               |
| ENTITY-13              | 假设④：不去重                   |
| ENTITY-01、REL-01       | 假设 R-A                    |
| ENTITY-19              | 假设 R-B                    |
| ENTITY-10（薪资列）         | 假设 R-C                    |
| ENTITY-10（来源字段列）       | 假设⑧、待确认 R-G               |
| ENTITY-19、REL-13       | R-H/R-I 已裁决（用户 2026-11-25）：版本变更记录不建新表；创建走课程更新建议审批后生效 |
