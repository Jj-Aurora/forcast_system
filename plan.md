﻿﻿﻿﻿﻿﻿﻿﻿﻿# 人才智库系统技术实施方案

## 文档元信息

| 项目 | 内容 |
|---|---|
| 文档状态 | 待评审 |
| 上游事实来源 | `spec.md`（2026-11-24，待评审）、`constitution.md` 3.2、`AGENTS.md` 3.2 |
| 本轮技术裁决 | **Java 8、微服务架构、TDD、传统 MVC 分层**；服务划分为网关、用户服务、AI 服务、数据服务、课程服务 |
| 方案范围 | 服务边界、传统 MVC 分层、核心 API 契约、事务与并发、非功能设计、TDD 策略、实施里程碑 |
| 不在本阶段 | 代码实现、详细表结构、完整 OpenAPI、原子任务、详细测试代码、UI 视觉稿 |
| 来源标记 | `spec`、`constitution`、`AGENTS`、`用户裁决`、`假设`、`需项目定制` |

> 本方案不反向修改业务事实。阻塞项未裁决前，只可实施不受影响的部分；任何业务口径变化须先更新并评审 `spec.md`。

---

## 1. 审查结论与架构决策

### 1.1 文档信息与上下文

- **系统定位**：单一学校内部使用的人才智库系统，以手工招聘数据导入为起点，形成“分片上传与串行解析 → 导入人工确认/校验判重 → AI 异步分析与自动发布 → 课程匹配 → 建议采纳 → 课程维护（保存即生效）”的闭环〔2026-12-11 裁决：课程更新审批裁撤〕。（spec：背景与目标）
- **核心路径**：导入任务与 AI 打标任务分离；只有有效、非重复、已正式发布的数据进入正式统计；AI 不替代导入人工确认和专业负责人采纳（课程更新审批已裁撤，2026-12-11）。（spec：SCN-02、SCN-06、SCN-07）
- **容量目标**：10 万条原始记录、20 并发用户、普通查询不超过 3 秒；单文件默认上限 3GB、大文件默认阈值 500MB，均可配置；工作时间可用。（spec：非功能需求）
- **后端技术栈（用户裁决）**：Java 8、Spring Boot 2.7.18、Spring MVC、Spring Security 5.7.x、Spring Cloud 2021.0.x、Spring Cloud Gateway 3.1.x、Spring Cloud Alibaba 2021.0.x（Nacos Discovery 2.x + Nacos Config 2.x）、Spring Cloud OpenFeign 3.1.x、Spring Data Redis（Lettuce）、MyBatis、MapStruct、Jackson、SLF4J/Logback。
- **前端技术栈**：Vue 3、TypeScript、Vite、Vue Router、Pinia、统一 API Client；ECharts / AntV G2 仅用于图表展示。
- **假设**：使用 Maven、MySQL 8.0；Nacos 作为服务注册中心与配置中心（服务发现沿用用户裁决 2026-11-26；配置中心为用户裁决 2026-12-07 变更：AI 提示词迁入 Nacos 配置中心并以 Nacos 为唯一来源，此前「不做配置中心」裁决仅对本次 AI 提示词范围被推翻，其余配置仍用 `application.yml`），服务地址 `http://127.0.0.1:8848/nacos`（用户裁决 2026-11-26，开发默认，可用环境变量覆盖），服务实例保留固定端口：开发环境网关 `:8080`，用户/数据/AI/课程服务分别为 `:8081/:8082/:8083/:8084`，服务间调用经 Nacos 服务名发现，不直连固定地址。
- **假设**：业务时区为 `Asia/Shanghai`；前端开发环境经 Vite 代理、生产环境经同源反向代理访问网关 `/api`。
- **假设（用户裁决 2026-11-26）**：Redis 6.x 单实例部署，承载登录令牌、字段映射缓存、看板/查询结果缓存与导入任务分布式锁，键前缀按服务隔离；Redis 数据可重建（令牌丢失=重新登录、映射缓存丢失=回退 AI、查询缓存丢失=回源重算），不作为业务事实存储。

### 1.2 Java 8 兼容性与降级约束

| 项目 | Java 8 适配决策 | 风险/验证 |
|---|---|---|
| Spring Boot | 使用 2.7.18，是支持 Java 8 的 2.7 最后版本；不得使用 Spring Boot 3.x | Boot 2.7 已停止常规开源维护，依赖漏洞须专项审查并评估补丁来源 |
| Spring Cloud | 使用 2021.0.x、Gateway 3.1.x、Spring Cloud OpenFeign 3.1.x 与 Spring Cloud Alibaba 2021.0.x（Nacos Discovery 2.x + Nacos Config 2.x，用户裁决 2026-12-07） | 启动测试验证与 Boot 2.7.18 的兼容组合及 Feign 注册/发现/调用链路 |
| Redis 客户端 | 使用 Spring Data Redis（Lettuce），锁定 Boot 2.7.18 兼容版本；不引入 Redisson 等额外客户端栈 | 启动与集成测试验证连接、序列化、TTL 与锁语义 |
| Jakarta 命名空间 | 使用 `javax.servlet.*`、`javax.validation.*`，禁止混入 `jakarta.*` | 编译与 API 集成测试阻断错误依赖 |
| Java 语言 | 不使用 record、sealed class、文本块、`List.of` 等 Java 9+ 语法/API | Maven `source/target=1.8` 与 CI 编译检查 |
| MyBatis / MapStruct | 选用明确支持 Java 8、Spring Boot 2.7 的稳定版本；MapStruct 只承担显式字段映射 | 首个基础任务锁定版本并做编译、映射和启动验证 |
| 测试与文件组件 | JUnit 5、Mockito、Testcontainers、Apache POI 均锁定 Java 8 兼容版本 | 禁止依赖最新版而无意引入 Java 9+ 字节码 |
| Lombok | 不作为必要条件，优先普通 POJO，降低注解处理和 IDE 兼容负担 | 若后续引入须单独说明收益与兼容性 |

### 1.3 Spec 审查结果

#### 已明确且可直接作为设计依据的信息

| 类别 | 已明确内容 | 来源 |
|---|---|---|
| 用户与权限 | 六类固定角色（含超级管理员：不受角色功能划分限制，全部功能与全校数据）；未登录不可用；管理员不审批；审计员只读；专业负责人全校范围 | REQ-01～03、INV-05/15/16 |
| 导入与发布 | 分片上传/断点续传、默认3GB上限与500MB大文件阈值、单任务串行解析、六态任务、缓存优先映射、人工确认、全部AI成功后自动发布 | REQ-04～08、REQ-28 |
| 数据保留 | 原始记录与原始标签保留；废弃数据暂存 90 天；任务进入待处理后 2 小时未确认则删除，排队/上传/解析时间不计入 | INV-02/03/08、AC-40/41 |
| AI 边界 | 模型 API 不指定供应商；失败显式暴露、保留成果、允许重试 | REQ-08、外部依赖 |
| 统计口径 | 分母、去重、基础清洗、同比/环比/PP、零基期、技能热度及缺失薪资规则 | REQ-09～17 |
| 课程闭环 | 课程体系/课程/模块/技能知识点层次；AI 建议采纳即生效，教师维护保存即生效（2026-12-11 裁决：课程更新免审批） | REQ-21～27 |
| 审计与可靠性 | 登录及关键操作留痕、日志至少 1 年、xlsx 审计报表、每日备份、RPO/RTO | REQ-03、REQ-29/30、非功能需求 |

#### 阻塞项与待补充信息

| 编号 | 缺口或歧义 | 影响 | 当前可确定部分与解除条件 |
|---|---|---|---|
| B-01（已裁决） | **判重比较范围**（2026-11-24 用户裁决）：比对当前导入任务内及历史原始记录；判重键为清洗后公司名称+岗位名称+发布时间，发布时间缺失视为同一取值；先出现者有效（同任务内按文件行序，历史以先入库者为准），后出现命中的记录标重 | REQ-06、AC-08 按此口径实施，跨期同企业同岗位的正常重复招聘不被误判为重复 | 解除条件已满足；实现遵循 spec REQ-06/INV-01/AC-08，再调整判重口径须先修订 spec |
| B-02（已裁决） | **薪资溢价口径**（2026-11-24 用户裁决）：岗位薪资代表值 =（下限+上限）÷2，仅有单边时取该边；岗位平均薪资 = 有可用薪资岗位的代表值算术平均；“其他技能岗位” = 筛选范围内该技能外全部有效岗位（含未提技能要求的岗位）；溢价 =（该技能岗位平均薪资 − 其他技能岗位平均薪资）÷ 其他技能岗位平均薪资 × 100% | REQ-12/AC-17 按此口径实施并可数值验收 | 解除条件已满足；再调整薪资口径须先修订 spec |
| B-04（已裁决） | **课程维护与数据范围**（2026-11-24 用户裁决）：教师维护全校课程体系/课程/模块/技能知识点，新建和修改均经专业负责人审批后生效；本校/长三角/公开统计按城市归属判定（长三角=城市清单表 sys_region_city（2026-11-27 裁决独立表），管理员可改）；数据分析员授权范围=职责内全部原始与治理数据，不限城市 | REQ-02、REQ-21/22、AC-03/27 按裁决实施 | 解除条件已满足；再调整授权口径须先修订 spec |
| B-05（已裁决） | **报告模板**（2026-11-24）：仅用于 REQ-09 的 Word/PDF 文档导出、不新增“报告与成果”页面；结构=封面（标题/年份/单位/密级）+元信息（版本/发布编号/摘要/覆盖范围/生成时间/评审状态）+建设成效指标卡（年度汇总报告/建议采纳执行率/课程更新完成率）+年度关键结论列表；报告内容取自以往全部导入数据汇总（可按查询条件收窄）；“实践项目成果”指标按裁决移除 | REQ-09/AC-11 按裁决实施 | 解除条件已满足 |

#### 非阻塞假设与风险

- **假设**：单学校作为固定部署边界，不建设多租户平台；微服务拆分是用户指定的技术形态，不代表多学校或外部企业接入。
- **假设**：业务账号由管理员维护，首期不提供注册、找回密码、SSO 和外部企业登录。
- **假设**：AI 服务每次部署只配置一个模型供应商；不预建多供应商路由、计费、自动 failover。
- **范围约束**：数据服务虽命名为“采集、治理、分析、预测数据”，首期采集仅指手工文件导入；不得实现自动采集、spec 外预测或新兴技能预警。
- **风险**：术语“课程未覆盖标签”与 AC-35 的岗位需求缺口方向相反；二者按 spec 各自定义实现为不同指标，禁止复用字段或 SQL。
- **风险**：标签“自动生效”与本轮“正式发布”是正交状态，必须分别表达。
- **风险**：微服务增加网络失败与数据一致性成本；跨服务操作不得伪造成本地 ACID 事务。

### 1.4 核心业务不变量的技术承接

| 不变量 | 设计守卫与验证点 |
|---|---|
| INV-01/02 | 数据服务保存不可覆盖的原始记录；基础清洗值独立保存；判重键为清洗后公司+岗位+发布时间（缺失视为同一取值），比对含当前任务与历史原始记录、先出现者有效；正式分析与 AI 查询统一排除重复记录 |
| INV-03 | 数据服务独立保存原始技能标签；标准映射只新增关联；标签生效状态与记录发布状态分离 |
| INV-04 | 数据服务与前端均不提供 AI 协同/软数智云标记人工修改入口（含目标企业软数智云归属，AI 自动判定） |
| INV-05 | 网关验证登录令牌；各服务仍执行功能权限和数据范围校验，不能只信任网关 |
| INV-06 | 课程服务保存技能知识点，数据服务维护标准技能标签；课程服务仅引用标签 ID 并保留独立对象 |
| INV-07/08 | 数据服务保存 AI 诊断和任务状态；AI 服务故障不回滚原始/人工成果；废弃记录独立标记到期时间 |
| INV-09/10 | 数据服务在人工确认后持久化并启动 AI 打标子任务；自动发布前在本地事务中重新检查全部子任务成功，任一失败或未结束均不发布；除字段预映射同步外，AI 能力均为异步任务 |
| INV-11 | 课程服务保存建议的数据快照、来源导入批次、岗位/技能/课程依据和 AI 诊断（建议分析范围仅限软数智云企业数据） |
| INV-12 | 课程服务由教师维护（保存即生效）与 AI 建议采纳用例修改正式课程（2026-12-11 裁决：课程更新审批裁撤）；未采纳建议不触碰正式内容 |
| INV-13/14 | 数据服务以纯 Java 计算器处理零基期和不同分母，前端不重算 |
| INV-15/16 | 用户服务定义固定角色权限；数据/课程服务在服务端执行，隐藏按钮不作为权限依据 |
| INV-17 | 数据服务使用任务、环节、记录/批次幂等键；发布采用数据库条件状态迁移 |
| INV-18 | 标签合并由数据服务编排，课程服务幂等迁移课程关联；全部完成后才停用源标签并报告成功，失败可重试且保留审计 |

### 1.5 核心异常分支与边界条件（Unhappy Paths）

| 边界 | 显式行为 | 来源 |
|---|---|---|
| 文件无法读取、格式/编码不支持或超过配置上限（默认3GB） | 超限上传显式拒绝；解析失败转为失败并保留诊断，不产生看似成功的空导入 | AC-05/06 |
| 分片连接中断或上传失败 | 查询已接收分片，仅续传缺失分片或幂等重试失败分片；不得要求重传完整文件 | AC-47 |
| 文件超过大文件阈值（默认500MB） | 完整文件落盘后启用后台切割与分批读取、解析、处理、入库，状态持续可见 | AC-48 |
| 多个导入任务同时待执行 | 数据服务按持久化队列串行解析，同一时刻仅一个任务持有执行权（Redis 分布式锁，多实例安全），其余保持排队中 | AC-49 |
| 映射缓存缺失且 AI 失败 | 数据服务保存诊断并展示失败，任务保持待处理，允许人工全量映射 | AC-07/44 |
| 必填缺失、格式错误、薪资异常 | 记录废弃并保留 90 天；可选字段缺失只标缺失 | AC-41 |
| AI 服务超时、非法响应或部分失败 | 对应打标子任务 FAILED，导入主任务转为失败；保留诊断与成功成果，仅重试失败/未完成项 | AC-10/42/45 |
| AI 打标长时间仍在执行 | 不设置总处理时长上限，不按耗时自动终止或判失败；持续展示真实状态，单次HTTP超时才按失败处理并允许重试 | AC-50 |
| 网关无法读取 Redis 令牌存储验令牌 | 返回 503/401 的明确策略，不得匿名放行或默认拥有权限 | REQ-01/02 |
| 任务进入待处理后 2 小时未确认 | 条件删除任务、临时文件和未发布暂存记录；排队、上传、后台解析及其他状态不适用 | AC-40 |
| 打标未结束、任一失败或重复完成回调 | 数据服务不发布并保持分析中或转为失败；重复自动发布幂等返回，不得部分发布 | AC-36/42/45 |
| 零基期、零分母、空目标清单 | 返回不可计算标记或专门空态，不返回伪 0% | AC-15/21/22 |
| 缺少发布时间、薪资、课程结构或关联 | 分别排除趋势、调整热度权重或声明依据不足 | AC-16/17/30/35 |
| 课程服务调用数据服务/AI服务失败 | 建议生成显式失败，不保存无依据的完整建议，不影响正式课程 | REQ-24/25 |
| 标签合并的跨服务步骤失败 | 合并状态为可重试失败，不报告完成；源标签在最终提交前不停用 | AC-46 |
| 目标企业软数智云 AI 判定失败 | 归属标记保持未判定，显式暴露诊断并允许重试；不影响清单保存与审计 | INV-04/07、REQ-10（2026-11-26 补充） |
| 越权导出、审计员写操作 | 服务端 403；不得只靠菜单控制 | AC-03/38/39 |
| 建议未采纳 | 正式课程不变（课程更新审批已裁撤，2026-12-11） | AC-32 |
| 任一审计分片不可用 | 审计查询/导出显式失败，不返回伪造的完整空结果 | REQ-29/30 |
| 备份、恢复或报告导出失败 | 显式失败并保留诊断，不生成成功的不完整产物 | REQ-03/09/30 |

### 1.6 合宪性承接

- **事实与追踪**：模块、接口、测试继续引用 REQ/AC/INV；技术栈变化只修改 plan，不改业务事实。
- **极简的微服务实现**：严格使用用户指定的五个部分，不继续拆分审计、报表、标签、消息等服务；不引入 Kubernetes、服务网格、MQ、分布式事务框架。
- **职责隔离**：Controller 只做 HTTP 适配，Service 承担业务规则与事务，Mapper 只持久化；前端不承担后端必须保证的规则。
- **显式失败**：本地业务冲突返回明确结果，远程调用失败保留服务、请求 ID、超时/响应摘要，不使用默认值掩盖。
- **TDD**：所有新功能与修复遵循 Red → Green → Refactor；先写 AC 对应的失败测试，再最小实现，最后重构且保持测试通过。

### 1.7 核心架构决策与显式权衡

| 决策 | 候选与取舍 | 选择与理由 | 来源 |
|---|---|---|---|
| ADR-01 微服务形态 | 模块化单体更简单但不符合最新约束；继续拆更多服务会增加运维与一致性成本 | **网关 + 用户/AI/数据/课程四服务**；保持指定边界，不再细分 | 用户裁决、constitution 极简 |
| ADR-02 Java 8 技术栈 | Boot 3.x 更现代但要求 Java 17；Boot 2.7 满足 Java 8 但已较旧 | **Boot 2.7.18 + Spring Cloud 2021.0.x**；显式记录维护与安全风险 | 用户裁决 |
| ADR-03 认证 | JWT 本地验证快但撤销/密钥复杂；不透明令牌经 Redis 校验免每请求 introspection 且注销即时 | **用户服务签发的随机不透明令牌 + Redis 令牌存储（仅存摘要，网关直读校验，免每请求 introspection）**；20 用户规模可接受 | REQ-01/02、微服务边界、用户裁决 2026-11-26 |
| ADR-04 服务通信 | MQ 解耦但新增 broker；同步 REST 直接简单但存在同步失败 | **内部 REST；MVC 服务用 OpenFeign 声明式客户端（配合 Nacos 服务发现），响应式 Gateway 用 WebClient**；固定超时，不做隐式降级 | 用户技术栈、YAGNI |
| ADR-05 数据一致性 | 分布式事务保证强一致但复杂；本地事务加可重试编排需显式中间态 | **每服务独立 schema、本地 ACID；仅标签合并采用幂等跨服务编排**；禁止 2PC 和跨库 Join | INV-17/18、极简 |
| ADR-06 分层与测试 | DDD 分层可隔离领域但不符合最新要求；传统 MVC 直接但易把规则塞入 Controller | **Controller/Service/Mapper/Entity + 纯业务计算器**；以 TDD 和包依赖规则防止贫血控制器外泄 | 用户裁决、AGENTS |

---

## 2. 领域建模与核心抽象

### 2.1 微服务职责与数据所有权

| 服务 | 业务职责 | 独有数据 | 明确不负责 |
|---|---|---|---|
| 网关层 | 路由、令牌校验（直读 Redis 令牌存储）、统一请求 ID、CORS/安全头、限流基础配置 | 不保存业务数据 | 不实现导入、统计、课程或 AI 业务规则 |
| 用户服务 | 账号、六类角色（含超级管理员）、固定权限、数据范围、登录令牌（签发/注销，存 Redis）；承接系统参数、调度协调、审计汇总 | 用户、角色分配、权限矩阵、令牌（Redis 键空间）、系统参数、登录/系统审计 | 不直接修改招聘或课程业务数据，不参与业务审批 |
| AI 服务 | 模型供应商接入、超时/响应转换、结构化结果校验、字段映射/标签/分类/建议等模型能力封装、模型用量（ModelUsage）套餐余量查询（实时透传不落库） | 技术调用日志；不持有业务主数据 | 不决定发布/审批，不保存原始招聘或课程成果，不提供默认业务标签；模型用量不落库不缓存 |
| 数据服务 | 手工采集、原始保存、映射、校验、判重、异步打标任务、标签治理、目标企业、正式分析、报告、数据质量 | 导入任务/记录、字段映射（映射缓存存 Redis）、打标任务、标签与岗位映射、企业清单、分析口径、数据操作审计 | 不直接修改课程表，不承载账号认证 |
| 课程服务 | 课程体系、课程、模块、技能知识点、专业调整建议（课程更新与最终审批已裁撤，2026-12-11） | 课程及其关联、建议/评审、课程操作审计 | 不拥有标准技能标签主数据，不直接修改招聘数据 |

- 每个业务服务使用独立 MySQL schema；禁止跨服务数据库访问、共享 Mapper、跨库 Join。
- AI 服务可以无业务数据库；调用方负责持久化业务任务、结果和诊断。
- “预测”不建立 spec 外模块；后续若启动新兴技能预警，必须先修订 spec 与服务方案。

### 2.2 核心业务对象与 MVC 归位

| 服务 | 核心 Entity/业务对象 | 纯业务组件 | Service 用例边界 |
|---|---|---|---|
| 用户服务 | User、Role、Permission、DataScope、TokenSession（Redis 令牌会话，不落关系库）、SystemConfig、AuditRecord | 固定权限矩阵、数据范围决策器 | 登录/注销、用户角色维护、参数维护、审计汇总 |
| 数据服务 | UploadSession、UploadChunk、ImportTask、RawRecruitmentRecord、ImportFieldMapping、AiTaggingTask、RawSkillTag、StandardSkillTag、TargetEnterprise | BasicNameCleaner、RecordValidator、DuplicateRecordMatcher、ComparisonCalculator、SkillHotnessCalculator | 分片上传、串行解析、人工确认、校验判重、AI编排、自动发布、看板查询、报告、标签合并、目标企业维护（含 AI 软数智云归属判定） |
| AI 服务 | 不建立业务聚合；CapabilityRequest/Response 为 DTO | 模型响应结构校验、供应商错误转换 | 字段预映射（同步任务）、技能抽取/映射、岗位分类、AI协同/企业标记、目标企业软数智云判定、建议生成（均异步任务）；模型用量查询（ModelUsage，同步实时透传，不落库不缓存） |
| 课程服务 | Curriculum、Course、CourseModule、SkillKnowledgePoint、MajorSuggestionBatch、MajorAdjustmentSuggestion（CourseUpdateSuggestion 已裁撤，2026-12-11） | 课程完整性校验、课程覆盖计算器、建议/评审状态规则 | 课程维护（保存即生效）、建议生成/采纳评审（仅基于软数智云企业分析）、课程关联迁移 |

- 大文件记录不装入 ImportTask 对象图；按任务 ID 流式分批处理。
- Entity 用于持久化，DTO 用于服务契约，ViewModel 用于页面；三者不得混用。
- 纯业务组件位于 Service 层内的 `support` 包，不依赖 Servlet、MyBatis、Feign 客户端或浏览器。

### 2.3 核心状态机与生命周期

#### 导入任务与发布（数据服务）

```mermaid
stateDiagram-v2
    [*] --> 排队中: 分片合并与文件校验成功，创建导入任务
    排队中 --> 待处理: 获得唯一执行权，解析/分批入库/预映射完成
    排队中 --> 失败: 文件解析或暂存失败并记录诊断
    待处理 --> 已处理: 人工确认、校验与判重成功
    待处理 --> 失败: 必填字段无法映射且用户放弃
    待处理 --> [*]: 进入待处理后2小时未确认，删除任务/文件/暂存记录
    已处理 --> 分析中: 自动启动异步打标与分析
    分析中 --> 已完成: 全部AI环节成功且原子自动发布
    分析中 --> 失败: 任一AI环节失败
    失败 --> 分析中: 仅重试失败或未完成的AI环节
    已完成 --> 已完成: 重复完成回调幂等返回既有结果
```

- 导入主任务只使用排队中、待处理、已处理、分析中、已完成、失败六态；字段映射自身的待确认、已确认、未映射不属于主任务状态。
- 排队中同时覆盖等待解析执行权与正在解析；任务进入待处理时记录 `pendingAt` 并释放解析执行权，等待人工确认不阻塞后续排队任务。
- AI 打标子任务独立记录执行状态与诊断；任一子任务失败时主任务转为失败，全部成功后才自动正式发布；运行时长本身不触发失败。

#### AI 打标任务（数据服务持久化，AI 服务执行模型能力）

```mermaid
stateDiagram-v2
    [*] --> 待执行
    待执行 --> 执行中: 数据服务后台批次领取
    执行中 --> 已成功: AI服务结果校验并持久化
    执行中 --> 已失败: 调用或结果校验失败
    执行中 --> 已失败: 重启发现中断
    已失败 --> 待执行: 独立重试
    已成功 --> 已成功: 幂等重试复用结果
```

#### 专业调整建议（课程服务；课程更新建议状态机随 2026-12-11 免审批裁决删除）

```mermaid
stateDiagram-v2
    [*] --> 待更新: AI生成专业调整建议并保存依据
    待更新 --> 已生效: 专业负责人采纳，直接应用正式变更
    待更新 --> 不采纳: 专业负责人不采纳
    不采纳 --> [*]
    已生效 --> [*]
```

- 专业调整建议（MajorAdjustmentSuggestion）状态：待更新、已生效、不采纳；AI 生成后未被采纳前显示“待更新”，专业负责人采纳时直接应用正式课程变更，不再经教师落实。〔2026-12-11 裁决（推翻 2026-12-04「不写课程四类实体」，原“标注待评审”落定）：采纳=专业调整决策生效，且单事务内按建议项变更载荷直接写入课程四类实体——major_suggestion_item.target_id 空=INSERT 落新行（course/course_module/skill_knowledge_point 置 is_new=1），非空=UPDATE 合并行字段（不置 is_new）；skill_knowledge_point 变更带 tagIds 时整体替换 knowledge_point_tag_rel 并经标签存在性校验；无建议项的建议采纳仅生效决策状态+审计；失败显式（400/404/422）整单回滚不生效〕
- 〔2026-12-12 裁决（方案 A，用户裁决）：建议项变更载荷由 AI 生成时直出——随建议落 `major_suggestion_item`（契约见 #3.4 专业调整建议生成提示词契约 2026-12-12 修订），采纳按上条回放课程四类实体；无变更明细（changeItems 空）的建议采纳仅生效决策状态+审计，前端显式标注“无变更明细”，不冒充课程已变更〕
- 〔2026-12-11 裁决：课程更新免审批——CourseUpdateSuggestion 状态机（待审批/已生效/已驳回/已放弃）与提交/审批/驳回/重提/放弃流程整链裁撤，教师维护（体系/课程/模块/知识点）保存即生效〕
- 新增内容采纳或保存生效后保留“新增”标记；既有课程变更不增加“已更新”业务标记〔2026-12-11：审批环节删除〕。

### 2.4 传统 MVC 包结构与依赖规则

```text
gateway/
└── route/ filter/ config/                 # Spring Cloud Gateway，非MVC业务层

user-service/ data-service/ ai-service/ course-service/
├── controller/                            # HTTP参数、校验、状态码、DTO
├── service/                               # 业务用例、事务、权限、状态机
│   ├── impl/                              # 如确实需要接口替换时使用
│   └── support/                           # 纯计算/清洗/校验组件
├── mapper/                                # MyBatis Mapper与XML
├── entity/                                # 当前服务持久化对象
├── dto/                                   # 请求、响应、内部服务契约
├── client/                                # 对其他服务的 Feign 客户端封装
├── config/                                # MVC、安全、超时、线程池配置
└── exception/                             # 显式异常与统一错误映射
```

- 基础包名 `com.jLu`（用户裁决 2026-11-26）：以上各模块包均位于 `src/main/java/com/jLu/`（测试位于 `src/test/java/com/jLu/`）之下，如 `com.jLu.controller`、`com.jLu.service.support`。
- 允许 `controller → service → mapper`；`client` 只由 Service 调用；禁止 Controller 直接访问 Mapper/Client。
- Entity 不得序列化为公共 API；MapStruct 在 Controller/Service 边界进行显式 DTO 转换。
- Service 不必为每个类机械创建接口；只有外部能力、跨服务客户端或确有替换测试需求时定义接口。
- 业务服务基于 Spring MVC；Gateway 基于 WebFlux 是 Spring Cloud Gateway 的必要技术差异，不在 Gateway 写阻塞业务逻辑。

### 2.5 关键抽象与实现边界

| 抽象 | 所在服务与职责 | 不承担的职责 |
|---|---|---|
| `AiCapabilityClient` | 数据/课程服务调用 AI 服务的 REST 客户端，传递 requestId 和超时 | 不直接访问模型供应商，不决定业务状态 |
| `ModelProviderAdapter` | AI 服务适配一个已配置供应商 | 不保存导入/课程数据，不做多供应商动态路由 |
| `FormalRecordQueryMapper` | 数据服务统一施加正式、有效、非重复条件 | 不接收前端拼接 SQL |
| `DataScopePolicy` | 用户服务提供范围，业务服务执行服务端过滤/拒绝 | 不信任前端角色或范围参数 |
| `FileStorage` | 数据服务管理导入文件存储 | 不代替业务授权，不暴露任意路径 |
| `Clock` | 各业务服务统一时间来源，支持固定时钟测试 | 不封装业务期间口径 |
| `AuditRecorder` | 用户/数据/课程服务在本地业务事务中追加审计 | 不跨服务同步写审计，不吞审计失败 |
| `ReportTemplateRenderer` / `ReportExporter` / `AuditExporter` | 数据服务按固定模板章节（封面/元信息/建设成效指标卡/年度关键结论）汇总以往全部导入数据并生成 Word/PDF；用户服务汇总并导出 xlsx | 不重新计算另一套业务口径；模板章节缺数据时显式留空并标注，不伪造数值 |

### 2.6 跨服务协作规则

| 用例 | 调用链 | 一致性策略 |
|---|---|---|
| 登录与业务访问 | 前端 → 网关 → 用户服务登录；后续网关直读 Redis 校验令牌 → 业务服务 | 网关剥离外部伪造身份头，仅注入验证后的用户/角色/范围；业务服务仍校验权限 |
| AI 预映射/打标 | 数据服务 → AI 服务 → 模型供应商 | 数据服务持久化任务和诊断；AI 服务失败不回滚已保存业务成果 |
| 课程匹配 | 前端 → 数据服务 → 课程服务获取标签覆盖快照 | 只读远程调用；失败则整个匹配结果显式不可用，不伪造完整结论 |
| 专业调整建议 | 课程服务 → 数据服务获取分析快照 → AI 服务 → 课程服务保存建议 | 快照、模型诊断与建议在课程服务本地保存；远程失败不生成完整建议 |
| 标签合并 | 数据服务创建合并单 → 课程服务幂等迁移课程关联 → 数据服务本地迁移岗位映射并停用源标签 | 最终步骤成功才报告完成；失败可重试，源标签最终提交前保持启用 |
| 审计查询/导出 | 用户服务 → 数据服务、课程服务读取本地审计 → 合并 | 任一分片失败则显式失败；不以空分片冒充完整审计 |
| 系统备份 | 用户服务协调 → 用户/数据/课程服务分别备份 → 汇总结果 | 任一失败则整体标记失败；通过维护窗口与恢复演练验证跨服务一致性 |

**身份上下文契约（用户裁决 2026-11-30 补录，承接 ADR-03 与本节"登录与业务访问"行）**

- 请求携带 `Authorization: Bearer <令牌>`；网关剥离外部传入的身份头后重建注入 `X-User-Id`（用户 ID）、`X-User-Roles`（角色，多个以英文逗号分隔）、`X-User-Scope`（数据范围）；业务服务仅信任网关注入值，且仍自校验权限。
- 令牌为用户服务签发的随机高熵不透明令牌；Redis 仅存摘要：键 `user:token:<sha256hex>`（对令牌原文 UTF-8 字节取 SHA-256，十六进制小写），值为 JSON `{"userId":…, "roles":[…], "scope":"…"}`（用户/角色/数据范围）；TTL 可配置，注销即删；网关按同一摘要规则直读校验。

### 2.7 事务边界与并发控制

| 核心操作 | 事务边界与并发策略 | 验证重点 |
|---|---|---|
| 分片上传与任务创建 | 上传会话和分片元数据持久化；同一 uploadId/chunkIndex 按校验和幂等写入；完成时校验分片数量与总大小、流式合并并创建排队中任务 | AC-05/06/47 |
| 串行解析与大文件入库 | 数据服务按创建顺序从持久化队列单消费者领取执行权；超过默认500MB阈值时后台切割并分批处理；解析、暂存和预映射完成后原子转为待处理并记录 pendingAt，最终释放执行权 | AC-05/48/49 |
| 人工确认与校验判重 | 数据服务单事务锁定待处理任务、保存映射、按行序与当前任务内及历史原始记录比对完成校验判重（先出现者有效）并转为已处理；映射缓存仅在确认成功后条件写入更新（Redis），防并发覆盖 | AC-07/08/40/41 |
| 自动启动与失败重试 | 已处理任务自动转为分析中并创建打标子任务；失败重试仅重置失败/未完成环节，成功结果保持不变 | AC-10/42/45 |
| AI 批次领取 | 数据服务条件更新领取任务，唯一幂等键防重复结果；HTTP 调用在数据库事务外 | AC-10/45 |
| 全部成功后的自动正式发布 | 数据服务单事务锁定分析中任务、重新检查全部子任务成功，原子更新正式数据与已完成状态；并发完成回调最多发布一次 | AC-09/36/42/45 |
| 待处理超时清理 | 以 pendingAt 为起点，锁定并检查任务仍为待处理，再删除任务、文件及暂存记录；与人工确认竞争时至多一方生效，清理失败显式记录并允许重试 | AC-40 |
| 标签合并 | 课程关联迁移和数据服务最终提交分别为本地事务；合并单持久化进度，接口按 mergeId 幂等 | AC-46 |
| 建议采纳与课程审批 | 课程服务单事务校验状态，采纳或审批通过时应用正式课程变更并追加审计；版本号防丢失更新 | AC-31～34 |
| 目标企业清单保存 | 数据服务单事务应用增删并写本地审计；软数智云归属由 AI 异步判定后单独更新，判定前为未判定 | AC-15 |
| 清理与备份 | 各服务清理自己的到期对象；用户服务只协调，不持有跨服务大事务 | AC-40/41、REQ-03 |

### 2.8 SOLID 与实际采用的模式

- **单一职责**：Controller、Service、Mapper、Client 各自承担一种技术职责；每个 Service 方法对应明确业务用例。
- **依赖倒置**：外部 AI、其他服务客户端、文件存储和 Clock 通过接口注入；业务测试使用 Mock。
- **接口隔离**：AI 能力按字段映射、标签、分类、建议拆分；客户端按调用方需要定义，不建立万能 Service。
- **可测试性**：清洗、校验、判重、指标计算和状态规则放入纯 Java 组件，优先表格测试。
- **实际模式**：Adapter（模型/文件）、DTO/MapStruct、有限 Strategy（固定角色权限、打标类型）、显式状态规则；不引入通用规则引擎、工作流引擎或分布式 Saga 框架。

---

## 3. 前后端边界与 API 契约

### 3.1 页面与前端架构

| 页面模块 | 核心路由建议 | 主要角色 | 页面职责 |
|---|---|---|---|
| 登录 | `/login` | 全部 | 登录、失败反馈、令牌恢复入口 |
| 产业数据看板 | `/dashboard` | 授权业务角色 | 统一筛选、四指标卡、六板块、空态/异常态 |
| 数据导入与分析 | `/imports`、`/imports/:id` | 数据分析员 | 分片上传/续传、排队与解析状态、人工确认、打标状态、失败重试、质量面板 |
| 多维查询与报告 | `/analysis/jobs`、`/analysis/reports` | 授权角色 | 组合查询、岗位分页、固定模板报告导出 |
| 标签治理 | `/skills/tags` | 数据分析员 | 标准标签新增、合并、进度/失败状态与审计反馈 |
| 目标企业清单 | `/enterprises/targets` | 数据分析员 | 手工/Excel维护、保存结果与审计反馈 |
| 课程维护 | `/curricula`、`/courses/:id` | 教师 | 全校课程层次维护与技能关联（新建/修改保存即生效，2026-12-11 免审批裁决） |
| 专业调整 | `/adjustments` | 专业负责人、教师 | 依据/影响/进度查看、采纳或不采纳与生效结果 |

| 审计 | `/audit/logs` | 审计员 | 登录/操作日志查询和 xlsx 导出 |
| 系统管理 | `/admin/*` | 系统管理员 | 用户角色、参数、学校城市、调度、备份恢复、模型接入登记、模型用量展示 |

- Store 仅保留 `authStore`、跨看板筛选和确需跨步骤共享的导入任务 ID；普通页面状态由 Composable 管理。
- 每个异步区块具有独立 `loading/error/empty`；导入、AI、跨服务合并状态分别呈现。
- 路由守卫和按钮隐藏只改善体验；网关与业务服务才是最终权限边界。
- ECharts / AntV G2 只消费数据服务已计算指标；无数据、不可计算和远程失败必须区分。
- **用户裁决 2026-12-10**：前端一律不保留无后端接口支撑的原型静态演示区块（假指标卡、假状态徽标/进度、假时间线、伪导出/演示按钮、恒空容器等），只展示真实 API 数据；对应接口缺失时直接删除该区块，不用假数据或「敬请期待」占位顶替。受影响页面（看板/分析/导入/课程/调整/报告/管理/外壳）已按此清理；AC 中依赖这些区块的可查看项（如 AC-31 调整影响评估面板）待对应后端接口落地后再恢复真实数据展示。
- **用户裁决 2026-12-10**：「报告与成果」页（ReportsView、`/reports` 路由、侧边栏导航项，差异裁决⑥ 整页）整体删除，导出入口唯一归位到分析页「报告编制」Tab（ReportPanel→`analysisClient.exportReport`，REQ-09/AC-11 不变）。
- **用户裁决 2026-12-10**：字段映射步采用「AI 先映射、失败转人工」：进入映射步后轮询等待解析队列完成缓存→AI 预映射（REQ-05/AC-05），AI 匹配结果自动呈现（五匹配方式/置信度/三处理状态），未匹配字段保留行内下拉转人工映射（AC-07 不静默忽略）；预映射失败显式诊断并允许人工全量映射（AC-44）；解析排队中显式等待态、轮询达上限显式超时+手动刷新，不渲染空映射表冒充结果；「自动匹配剩余字段」无后端接口假按钮删除（PD-11 引申），待确认警告横幅去重并移除虚构匹配结论文案。
- **用户裁决 2026-12-10**：AI 预映射把多列映射到同一系统字段（系统字段重复映射）时不判死任务，仅冲突行转人工：撞车各行全部置 UNMAPPED 并带行级诊断（"系统字段重复映射：xxx，请人工指定唯一来源字段"，落 `import_field_mapping.diagnostic` 并经任务详情回传行内展示），其余列 AI 自动匹配全部保留（承接上条 AI 先映射），任务正常进入映射步人工指定唯一来源字段；确认提交重复映射仍显式失败（`ImportConfirmationService` 行为不变，intentional rejection）。
- **用户裁决 2026-12-10**：数据校验步展示 AI 岗位标签抽取结果：`GET /imports/{id}/results` 自人工确认（已处理）起可查（PROCESSED/ANALYZING/COMPLETED；AC-43 完成后可查不变，仅提前可读；未人工确认与失败仍 409），`jobs.items` 新增 `skills`（SKILL_EXTRACT_MAP 按 jobName+jd、用 Nacos 配置提示词抽取的原文技能标签）；校验步新增岗位技能标签表（岗位名称/技能/校验），确认后轮询填充（AI 异步抽取，plan.md#2.7 自动启动）。

### 3.2 网关路由与服务归属

| 公共路径 | 目标服务 | 说明 |
|---|---|---|
| `/api/auth/**`、`/api/admin/users/**`、`/api/audit/**` | 用户服务 | 登录身份、用户角色、审计汇总 |
| `/api/admin/**` | 用户服务协调 | 系统参数、调度、备份；业务执行可转发到所属服务 |
| `/api/imports/**`、`/api/dashboard/**`、`/api/analysis/**`、`/api/reports/**`、`/api/skills/**`、`/api/enterprises/**` | 数据服务 | 导入治理、标签、企业、正式分析和报告 |
| `/api/curricula/**`、`/api/courses/**`、`/api/knowledge-points/**`、`/api/adjustments/**` | 课程服务 | 课程维护与建议评审（保存即生效，2026-12-11 免审批裁决） |
| `/api/model-usage` | AI 服务 | 模型用量查询（实时透传大模型平台套餐余量，仅系统管理员） |
| `/internal/**` | 不暴露公网/前端 | 仅服务间调用，网关不得路由外部请求到这些路径 |

### 3.3 核心公共 RESTful API 路由骨架

统一经网关 `/api`；列表默认分页，时间使用 ISO 8601，精确金额/比例使用十进制字符串或 BigDecimal 对应表示。

| 接口路径 (URL) | Method | 功能描述 | 核心 Request | 核心 Response | 异常状态码 |
|---|---|---|---|---|---|
| `/auth/login` | POST | 登录并签发不透明令牌 | username、password | token、过期时间、用户角色 | 400、401 |
| `/auth/logout` | POST | 撤销当前令牌 | Bearer token | 204 | 401 |
| `/auth/me` | GET | 获取当前身份 | 无 | 用户、角色、授权功能 | 401 |
| `/admin/users` | GET/POST | 查询/新建用户 | 查询条件或用户资料 | 用户页/用户详情 | 400、401、403、409 |
| `/admin/users/{id}` | PUT | 修改用户及固定角色分配 | 用户资料、角色、版本 | 用户详情 | 400、403、404、409 |
| `/admin/configs/{key}` | GET/PUT | 查询/更新参数或学校城市 | 参数值、版本 | 参数详情 | 400、403、404、409 |
| `/admin/jobs` | GET | 查看调度执行记录 | 类型、状态、时间 | 调度记录页 | 401、403 |
| `/admin/jobs/{type}/schedule` | PUT | 配置清理、备份等系统调度 | cron/启用状态、版本 | 调度配置 | 400、403、404、409、422 |
| `/admin/jobs/{type}/run` | POST | 手工触发允许的系统任务 | 触发原因 | 202 执行记录 | 403、404、409 |
| `/admin/backups` | GET/POST | 查看/协调所有业务服务备份 | 备份请求 | 备份汇总/202任务 | 403、409、500 |
| `/admin/backups/{id}/restore` | POST | 协调恢复并显式返回各服务结果 | 确认信息 | 202 恢复任务 | 403、404、409、500 |
| `/imports/upload-sessions` | POST | 创建分片上传会话并校验声明的文件格式与默认3GB可配置上限 | fileName、fileSize、totalChunks、contentType | ImportUploadSessionView | 400、401、403、413、415、422 |
| `/imports/upload-sessions/{uploadId}` | GET | 查询已接收分片以支持断点续传 | 无 | ImportUploadSessionView | 401、403、404 |
| `/imports/upload-sessions/{uploadId}/chunks/{chunkIndex}` | PUT | 幂等上传或自动重试单个分片 | 二进制分片、SHA-256校验和 | 已接收分片状态 | 400、401、403、404、409、413、415、422 |
| `/imports/upload-sessions/{uploadId}/completion` | POST | 校验并合并全部分片，创建排队中导入任务 | 无（按路径 uploadId 幂等） | ImportTaskView（排队中） | 400、403、404、409、413、422 |
| `/imports` | GET | 查询授权导入任务 | 六态、时间、分页 | 导入任务页 | 401、403 |
| `/imports/{id}` | GET | 查看排队、待确认数据、质量和异常摘要 | 无 | ImportTaskView | 401、403、404 |
| `/imports/{id}/confirmation` | POST | 数据分析员确认或修正映射，同步校验判重并转为已处理，随后自动启动分析 | 映射项、版本 | 已处理状态；分析任务由系统后续启动 | 400、403、404、409、422 |
| `/imports/{id}/analysis` | POST | 仅重试失败任务的失败/未完成AI环节 | 版本 | 202 打标任务集合 | 403、404、409 |
| `/imports/{id}/tagging-tasks` | GET | 独立查询各打标子任务 | 状态、类型 | 打标任务列表 | 401、403、404 |
| `/imports/{id}/results` | GET | 获取完整质量面板与岗位分页（人工确认「已处理」后可查：PROCESSED/ANALYZING/COMPLETED，未人工确认/失败 409，用户裁决 2026-12-10） | 分页 | ImportResultView（jobs.items 含 skills=AI 抽取原文技能标签；publishRange=批次有效记录发布日期范围 min/max（2026-12-11 裁决：生成建议弹窗据此自动推导分析依据周期）；analysisCompanies=批次分析范围内公司清单（软数智云企业清洗名精确去重，2026-12-11 裁决：生成建议弹窗据此提示批次覆盖公司）） | 403、404、409 |
| `/dashboard/metrics` | GET | 四个指标卡 | AnalysisFilter | DashboardMetrics | 400、401、403 |
| `/dashboard/software-trend` | GET | 近3/12个月软件岗位趋势 | filter、months | 月度、环比、分类同比 | 400、403、503 |
| `/dashboard/skill-hotness` | GET | 技能热度排行 | filter、分页 | SkillHotnessItem页 | 400、403 |
| `/dashboard/regions` | GET | 城市岗位数、本地与极差 | filter | 区域列表、极差、配置状态 | 400、403、409 |
| `/dashboard/ai-collaboration-structure` | GET | 软件岗位AI协同环形图 | filter | 数量、占比或空态 | 400、403 |
| `/analysis/jobs` | GET | 岗位精确分组明细及同比 | filter、分页 | 岗位明细页 | 400、403 |
| `/analysis/course-matching` | GET | 按标准标签分析课程覆盖与缺口 | filter、课程体系可选 | 覆盖、缺口、数据充分性 | 400、403、503 |
| `/reports` | POST | 生成固定模板报告 | filter、format=docx/pdf | 文件流 | 400、403、422、500 |
| `/skills/tags` | GET/POST | 查询/新增标准技能标签 | 分类、名称等 | 标签页/详情 | 400、403、409、422 |
| `/skills/tags/{id}` | PUT | 修改可用标准标签基础信息 | 标签资料、版本 | 标签详情 | 400、403、404、409 |
| `/skills/tags/merges` | POST | 创建跨服务标签合并单 | sourceIds、targetId | mergeId、进度状态 | 400、403、404、409、422 |
| `/skills/tags/merges/{mergeId}` | GET | 查询合并进度/失败原因 | 无 | 合并状态、诊断 | 403、404 |
| `/skills/tags/merges/{mergeId}/retry` | POST | 幂等重试未完成合并步骤 | 版本 | 202 合并状态 | 403、404、409 |
| `/skills/tags/mappings` | GET | 原始标签→标准技能标签映射追溯（含待映射） | 无 | 映射行（rawTagId、rawTagText、status、standardTagName、mappedBy=AI/MANUAL） | 403 |
| `/skills/tags/audit` | GET | 标签治理操作审计留痕 | 无 | 审计行（auditId、createdAt、operator、action、target、detail、mergeId） | 403 |
| `/enterprises/targets` | GET/POST | 查询/手工新增目标企业 | 查询或企业项 | 清单页/企业项 | 400、403、409 |
| `/enterprises/targets/{id}` | DELETE | 删除目标企业并留审计 | 版本 | 204 | 403、404、409 |
| `/enterprises/targets/imports` | POST | Excel批量维护目标企业 | multipart file | 保存结果、失败明细 | 400、403、413、415、422 |
| `/curricula` | GET/POST/DELETE | 查询/新建/删除课程体系（删除=软删除置已删除状态，仅限无课程体系，AC-52） | 专业、学年、版本等；删除按路径 id | 体系页/详情 | 400、403、404、409、422 |
| `/curricula/{id}/courses` | GET/POST | 查询/新建课程 | 课程资料 | 课程页/详情 | 400、403、404、409、422 |
| `/courses/{id}` | GET/PUT | 查看课程/维护课程（保存即生效） | 课程资料、版本 | 课程详情 | 400、403、404、409、422 |
| `/courses/{id}/modules` | GET/POST | 查询/新建课程内模块（查询供课程详情「课程模块」区，采纳后可见性） | 模块名称、顺序（POST） | 模块列表/详情 | 400、403、404、409、422 |
| `/courses/{id}/knowledge-points` | GET/POST | 查询/新建技能知识点及标签关联 | 编码、模块、单一名称、目标、tagIds | 知识点页/详情 | 400、403、404、409、422 |
| `/knowledge-points/{id}` | PUT | 修改技能知识点及关联（保存即生效） | 知识点资料、版本 | 知识点详情 | 400、403、404、409、422 |
| `/adjustments/suggestions` | GET | 查询专业调整建议及进度 | 批次、状态、类型 | 建议页、评审进度 | 401、403 |
| `/adjustments/suggestions/generation` | POST | 课程服务基于数据快照生成建议 | importId、目标课程体系、分析依据周期、建议范围、补充说明 | 202 AI任务 | 403、404、409、422、503 |
| `/adjustments/suggestions/{id}` | GET | 查看建议、依据快照及影响 | 无 | 建议详情、依据充分性 | 401、403、404 |
| `/adjustments/suggestions/{id}/review` | POST | 专业负责人采纳（单事务直接应用正式变更）或不采纳 | decision、comment、version | 已生效或不采纳状态 | 400、403、404、409 |
| `/audit/logs` | GET | 汇总查询授权登录/操作日志 | 操作者、动作、对象、时间、分页 | 审计记录页 | 400、401、403、503 |
| `/audit/logs/export` | GET | 导出与查询一致的xlsx | 与查询相同 | xlsx文件流 | 400、403、500、503 |
| `/model-usage` | GET | 查询模型用量（套餐余量，实时透传不落库不缓存，仅系统管理员） | 无 | ModelUsage | 401、403、503 |
| `/admin/models` | GET | 查询模型接入登记台账 | 无 | ModelAccessView[]（id、modelName、provider、accessMode、baseUrl、status、remark、version，**不含 API Key**） | 401、403 |
| `/admin/models` | POST | 新增模型接入登记（API Key 不入库，仅提示运维写入 ai-service 环境变量） | modelName、provider、accessMode、baseUrl、remark | ModelAccessView | 400、401、403、409 |
| `/admin/models/{id}` | PUT | 编辑模型接入登记（版本防并发覆盖） | modelName、provider、accessMode、baseUrl、remark、version | ModelAccessView | 400、401、403、404、409 |
| `/admin/models/{id}/status` | PUT | 启用/停用模型接入登记（软状态，不物理删除） | status、version | ModelAccessView | 400、401、403、404、409 |

- 分片上传完成仅创建“排队中”任务；解析与预映射完成后，前端通过 `/imports/{id}` 获取“待处理”状态及人工确认数据。预映射 AI 失败仍进入待处理并返回诊断，不用 502 抹除已创建任务。
- 分片 PUT 与完成操作按 uploadId 幂等；前端只重试缺失或失败分片，不得因网络中断重新上传完整文件。
- 课程/知识点维护端点保存即生效（2026-12-11 裁决：课程更新审批裁撤，`/course-updates` 系列接口与「课程更新建议与审批」页面删除）。
- 不提供人工修改 AI 协同/软数智云标记、新兴技能预警、自动采集或紧缺指数端点。

### 3.4 核心内部 API 骨架

| 提供方与路径 | Method | 调用方 | 用途与失败策略 |
|---|---|---|---|
| 用户服务 `/internal/configs/school-city` | GET | 数据服务 | 获取全校城市；未配置/不可用不得猜测本地城市 |
| 用户服务 `/internal/configs/region-cities` | GET | 数据服务 | 获取长三角城市清单（`{key, configured, value, version}`，value=城市名数组）；`configured=false`=清单未显式维护（value 仍为 REQ-02 默认清单）；远程不可用由调用方显式 503，不猜默认城市（文档补全待评审 2026-12-03） |
| AI 服务 `/internal/ai/field-mappings` | POST | 数据服务 | 字段预映射；失败由数据服务保存诊断并转人工 |
| AI 服务 `/internal/ai/skill-extractions`、`/tag-mappings` | POST | 数据服务 | 原始标签抽取/标准映射；结构化响应失败即任务失败 |
| AI 服务 `/internal/ai/job-classifications` | POST | 数据服务 | 岗位族、AI协同、软数智云标记；网络失败不得默认其他岗位 |
| AI 服务 `/internal/ai/adjustment-suggestions` | POST | 课程服务 | 基于调用方提供的快照生成建议；请求含分析依据周期 `analysis_period`（必填，落 `major_suggestion_batch.analysis_period`）、目标课程体系、建议范围、补充说明；不直接查询业务数据库 |
| 课程服务 `/internal/course-coverage` | POST | 数据服务 | 返回指定标准标签的课程覆盖快照与数据充分性 |
| 课程服务 `/internal/tag-merges/{mergeId}` | POST | 数据服务 | 幂等迁移课程关联并返回本步骤结果 |
| 数据服务 `/internal/analytics/adjustment-snapshot` | POST | 课程服务 | 返回建议所需的正式分析快照，不暴露数据库 |
| 数据服务 `/internal/skills/tags/existence` | POST | 课程服务 | 批量返回存在且启用的标准标签 ID 子集，供技能知识点关联的业务层存在性校验（REL-18）；不存在/已停用由调用方显式拒绝（422），标签服务不可用由调用方显式提示、不得静默保存（文档补全待评审 2026-12-04，用户裁决选项 B） |
| 数据/课程服务 `/internal/audit/logs` | GET | 用户服务 | 返回授权范围内的本地审计分片；失败不得返回空成功 |
| 数据/课程服务 `/internal/backups` | POST | 用户服务 | 触发自身备份并返回备份回执（service/status/message）；失败显式不得空成功（用户裁决 2026-12-01 客户端先行） |
| 数据/课程服务 `/internal/backups/{id}/restore` | POST | 用户服务 | 按备份号恢复自身数据并返回回执；恢复结果逐服务显式（用户裁决 2026-12-01） |
| 数据服务 `/internal/cache/invalidate` | POST | 课程服务（课程内容/建议生效时） | 失效看板/查询结果缓存（键前缀 `dash:`）；调用失败记录日志并下次查询回源，不阻断课程生效 |

#### AI 响应 DTO 词表与落库翻译规则（用户裁决 2026-11-26）

AI 响应 DTO 使用模型友好的中文词表（已映射/待映射、完全匹配/AI 语义匹配/待确认、level 置信度、高/中/低），**仅在 AI 响应契约中定义**；调用方结构校验后按下表翻译为库内取值落库，两套词表不得混用。`match_type` 的 CACHE/DICT/MANUAL 由数据服务本地判定写入，不经 AI 响应。

| AI 响应字段 | AI 取值 | 落库翻译 |
|---|---|---|
| field-mappings.matchType | 完全匹配 | `import_field_mapping.match_type` = EXACT |
| field-mappings.matchType | AI 语义匹配 | match_type = AI\_SEMANTIC，`confidence` = level（0~100%） |
| field-mappings.matchType | 待确认 | match_type = NULL（无匹配），status = UNMAPPED |
| field-mappings.status | 已映射 | status = PENDING（待人工确认；AI 映射不自动确认） |
| field-mappings.status | 待映射 | status = UNMAPPED |
| tag-mappings.status | 已映射 | 新建 `skill_tag_mapping`（mapped\_by = AI），自动生效 |
| tag-mappings.status | 待映射 | 不建映射行，留待数据分析员新增标准标签后映射（2026-12-08 裁决：新增标准标签时，说法一致（忽略大小写与首尾空格）的待映射原始标签自动建立 MANUAL 映射；语义相同但写法不同仍留待映射） |
| suggestions.level | 高优先级 / 中优先级 / 低优先级 | priority = HIGH / MEDIUM / LOW |
| suggestions.recommendedType | 专业方向 / 课程内容 / 知识技能点 | recommended\_type（枚举见 db-design.md 数据字典，一卡一范围）；响应必须携带该字段，缺失视为结构校验失败 |
| job-classifications.jobFamily | 软件研发 / 数据与 AI / 测试运维 / 其他岗位 | `raw_recruitment_record.software_category` = SOFTWARE\_DEV / DATA\_AI / TEST\_OPS / OTHER（db-design.md 数据字典；越界取值视为结构校验失败） |
| job-classifications.aiCollaborativeFlag | 1 / 0（数字） | `raw_recruitment_record.is_ai_collaborative` = 1 / 0；AI 未执行或失败保持 NULL=未判定，不以 0 冒充 |
| job-classifications.aiFlag / enterprise-markings.aiFlag | 1 / 0（数字） | `raw_recruitment_record.enterprise_track` / `target_enterprise.is_soft_data_intel_cloud` = 1 / 0；未判定保持 NULL（INV-04，无修正入口） |

#### 提示词存储（用户裁决 2026-12-07）

本节 7 个提示词（字段预映射、软数智云企业判定、专业调整建议生成、技能抽取、标签映射、AI 协同岗位判定、岗位分类）全部迁入 **Nacos 配置中心**，以 Nacos 为**唯一来源**：AI 服务不保留提示词全文本地默认值，配置键缺失或 Nacos 不可用时 **AI 服务启动失败并显式报错**，不留静默降级（失败显式原则）。此前「Nacos 仅服务发现、不做配置中心」裁决（2026-11-26）就本范围被推翻。

- **配置定位**：dataId `ai-service.yaml`，group `DEFAULT_GROUP`，type `yaml`；键为 `ai.prompts.*`（camelCase：`fieldMapping` / `skillExtraction` / `tagMapping` / `jobClassification` / `aiCollaboration` / `enterpriseMarking` / `adjustmentSuggestion`）。
- **一致性要求**：Nacos 中的提示词值必须与本节契约原文逐字一致（含 `{dynamicJson}` / `{JSON}` 占位符、`databseFieldKey`/`databseFieldValue` 原文拼写），契约修订须先改本节再同步 Nacos。
- **校验**：AI 服务启动期校验 7 个键非空且含各自占位符，任一不满足即启动失败显式报错。
- **运行约束**：AI 服务启动 JVM 必须带 `-Dfile.encoding=UTF-8`（JDK 18+ 默认即 UTF-8，可省略）。原因：SCA 配置解析层以平台默认字符集序列化 Nacos 配置内容再交 YAML 解析器按 UTF-8 解码，非 UTF-8 平台（如中文 Windows + JDK 17）下中文提示词解析失败（`MalformedInputException`），启动显式失败。同理 `spring.cloud.nacos.config.server-addr` 不得含 `/nacos` 上下文路径（SCA configdata 解析器以 `server-addr + "/" + dataId` 构造 URI 且 dataId 不允许含 `/`），上下文路径由 nacos-client 默认 `nacos` 自行拼接，配置地址与服务发现地址可取值不同。

#### 字段映射提示词契约（用户裁决 2026-11-27）

字段预映射（`POST /internal/ai/field-mappings`）使用固定提示词，响应取值词表与落库翻译见上表。提示词原文如下（`databseFieldKey`/`databseFieldValue` 拼写按原文，契约样例与代码命名不得自行改写）：

```text
你是字段映射专家。
输入：{dynamicJson}
说明：
1. databaseFields：系统标准字段字典，key是标准编码，value是编码对应的中文名称。
2. headers：外部文件表头数组，需要对每一个表头做映射匹配。

匹配规则：
1. 优先全文精确匹配表头中文和databaseFields里的value：
   - 匹配成功：matchType="完全匹配"，level="100%"，status="已映射"
2. 无精确匹配时，使用语义相似度匹配：
   - 【强制约束】语义匹配只能从 databaseFields 存在的key中选择，禁止编造不存在的databseFieldKey；
   - 找到语义最接近的标准字段：matchType="AI 语义匹配"，level输出0~100%之间合理置信百分比，status="已映射"
3. 找不到任何可匹配的标准字段：
   - matchType="待确认"，level="-"，status="待映射"

输出强制要求：
- 只返回标准JSON数组，禁止任何解释、备注、markdown、额外文字；
- 数组内每个对象固定结构：
{
    "mappingField": "外部表头",
    "databseFieldKey": "匹配到的标准编码",
    "databseFieldValue": "匹配编码对应的中文名称",
    "matchType": "",
    "level": "",
    "status": ""
}
- 每个headers里的表头必须单独生成一条，顺序保持headers顺序；
- level是字符串类型，带百分号；无匹配时固定为"-"；
- databseFieldKey、databseFieldValue必须成对来自databaseFields，不能自行构造。
```

- **`{dynamicJson}` 占位符替换**：将相关数据库表的字段与注释序列化为 `databaseFields`（key=标准编码、value=中文名称，取值域=标准系统字段词表），将外部上传文件的表头内容序列化为 `headers` 数组，一并替换占位符后调用 AI 请求接口获取响应业务数据。
- **输出契约**：严格 JSON 数组；每个表头一条且保持 headers 顺序；对象固定六字段 `mappingField / databseFieldKey / databseFieldValue / matchType / level / status`；level 为字符串（带百分号），无匹配固定 `"-"`；`databseFieldKey`/`databseFieldValue` 必须成对来自 databaseFields，编造或缺字段视为结构校验失败，显式报错不落库。
- **落库衔接**：matchType/level/status 按上表翻译落库；`mappingField` → 来源表头，`databseFieldKey` → `import_field_mapping.target_field`（取值域=标准系统字段词表，db-design 数据字典），`level` → `confidence`。

#### 软数智云企业判定提示词契约（用户裁决 2026-11-27）

软数智云企业判定（导入打标 `enterprise_track`、目标企业归属 `is_soft_data_intel_cloud` 两处 AI 判定）共用固定判定提示词。判定口径：属于【企业软件、数据服务、人工智能、云计算】相关企业 → `aiFlag = 1`（是），否则 `aiFlag = 0`（否），不区分具体赛道（spec 术语表）。

```text
你是行业分类识别助手。
输入JSON数组：{dynamicJson}
字段说明：
- id：公司编码
- companyName：公司名称

任务规则：
判断每家公司是否属于【企业软件、数据服务、人工智能、云计算】相关企业：符合则 aiFlag = 1，不符合则 aiFlag = 0。

输出硬性要求：
1. 只返回标准JSON，不要额外解释、不要markdown、不要注释；
2. 返回数组内每个对象必须保留原 id、companyName，追加 aiFlag 字段；
3. aiFlag 类型为数字（0/1），不要字符串；
4. 严格JSON格式，不能有多余逗号。
```

- **`{dynamicJson}` 占位符替换**：运行时将数据库中软数智云判定相关字段及注释（id=公司编码、companyName=公司名称）与外部上传文件的表头内容序列化为 JSON 数组（元素形状 `{"id": "id1", "companyName": "微步在线"}`）后替换占位符，调用 AI 请求接口获取响应业务数据。
- **输出契约**：响应必须为严格 JSON 数组，元素保留原 id、companyName 并追加数字型 aiFlag（0/1）；缺字段、字符串型 aiFlag、额外解释/注释视为结构校验失败，显式报错不落库。
- **落库翻译**：aiFlag → `enterprise_track` / `is_soft_data_intel_cloud`：1=是、0=否；AI 未完成或失败保持 NULL=未判定（不以 0 冒充），可重试（INV-09/10、§1.5）。

#### 专业调整建议生成提示词契约（用户裁决 2026-11-27，2026-12-12 修订：changeItems 变更明细 AI 直出、输出格式强化禁代码围栏）

专业调整建议生成（`POST /internal/ai/adjustment-suggestions`）使用固定提示词。生成规则（用户裁决 2026-11-27）：依据目标课程体系（学年+版本号）、分析依据周期（可多个季度合并分析）、建议范围（专业方向/课程内容/知识技能点，可多选）与补充说明生成 **10~14 条**建议；**不使用十类建议类型**，每条建议标注所属范围（三类之一）与高/中/低优先级。提示词原文如下：

```text
你是职业教育课程体系分析师。
输入包含一段JSON数据，JSON内包含：
1. recommendedTypes：本次分析需要产出建议的范围，可选值：专业方向、课程内容、知识技能点；
2. notes：附加补充说明，有值则分析时必须参考；
3. jobs：外部招聘岗位数据集，jobId岗位编码、jobName岗位名称、jd岗位详情、skills岗位映射的标准技能标签；
4. courseSystem：本校现有课程体系，courseSystemId体系编码、majorName专业名称、remark专业备注；courses课程列表，每门课包含courseId、courseCode课程编码、courseName、outline课程大纲、positioning课程定位、modules课程模块列表（moduleId模块编码、moduleName模块名）；skillPoints课程技能点，spId、moduleId所属模块编码、spCode技能点编码、spName技能点名、goal能力目标、skills技能标签（标准技能标签ID）。
5. tagVocabulary：期间标准技能需求词表，tagId标准技能标签ID、tagName标签名；changeItems 的 tagIds 与新增技能点的标签必须从中或 skills 中选取，禁止编造。

分析规则严格遵守：
1. 如果 recommendedTypes 包含【专业方向】：
   分析对象：courseSystem所属专业方向。
   输出建议类型：新增/调整/合并/裁撤专业方向；
   调整依据必须包含：对应岗位数量、岗位增长占比、岗位增速、现有课程体系对目标岗位的技能覆盖率；
2. 如果 recommendedTypes 包含【课程内容】：
   分析对象：courseSystem.courses 单门课程；
   优先匹配 jobs.skills 和 skillPoints.skills；
   输出建议类型：新增课程、删减课程、调整课程大纲/定位；
   调整依据必须包含：课程内容陈旧度、岗位技能匹配缺口；
3. 如果 recommendedTypes 包含【知识技能点】：
   分析对象：courseSystem.courses.skillPoints；
   优先匹配 jobs.skills 和 skillPoints.skills；
   输出建议类型：新增技能点、修改技能点能力目标、移除过时技能点；
   调整依据必须包含：建议新增/修改/移除的技能点清单、岗位技能缺口；

输出格式强制为JSON数组，不输出任何多余解释、前言、markdown、注释，只返回JSON：
禁止使用代码围栏（三个反引号）包裹输出，禁止输出任何非JSON字符；输出的首个字符必须是 [，最后一个字符必须是 ]。
数组条数强制为 10~14 条（少于 10 条或超过 14 条都不符合要求）。
数组内每一项结构：
{
    "recommendedType": "专业方向 / 课程内容 / 知识技能点",
    "level": "高优先级 / 中优先级 / 低优先级",
    "title": "建议简短标题",
    "desc": "详细建议描述，写清楚做什么、落地方式",
    "accordingTo": [
        "依据1",
        "依据2"
    ],
    "changeItems": [
        {
            "targetType": "CURRICULUM / COURSE / COURSE_MODULE / SKILL_KNOWLEDGE_POINT",
            "targetId": "修改现有对象时取输入清单中的ID字符串，新增对象时为空字符串",
            "changePayload": {
                "行字段名": "变更后的值"
            }
        }
    ]
}

changeItems 变更明细规则（每条建议的落地变更，采纳后直接写入正式课程数据，必须认真给出）：
1. 每个元素固定三字段：targetType、targetId、changePayload；
2. targetType 取值：CURRICULUM（课程体系）/ COURSE（课程）/ COURSE_MODULE（课程模块）/ SKILL_KNOWLEDGE_POINT（技能知识点）；
3. targetId 为字符串：修改现有对象时必须取输入清单中出现的ID（CURRICULUM=courseSystemId、COURSE=courseId、COURSE_MODULE=moduleId、SKILL_KNOWLEDGE_POINT=spId），禁止编造；新增对象时为空字符串；
4. changePayload 为要落库的行字段对象：
   - 新增课程（targetType=COURSE、targetId空）：curriculumId（取courseSystemId）、courseName、courseCode必填（课程编码不得与现有课程编码重复），catalog（专业核心课/专业方向课/实践课/专业选修课）、semester、credit、hours、objective课程目标、syllabus课程大纲尽量给出；
   - 修改课程（targetId=courseId）：courseName/courseCode/catalog/semester/credit/hours/objective/syllabus 给出需要修改的字段；
   - 新增课程模块（targetType=COURSE_MODULE、targetId空）：courseId、moduleName必填，sortNo可选；
   - 修改课程模块（targetId=moduleId）：moduleName/sortNo 给出需要修改的字段；
   - 新增技能点（targetType=SKILL_KNOWLEDGE_POINT、targetId空）：moduleId（挂输入清单中的现有模块）、skillPointCode（不得与现有技能点编码重复）、name、abilityGoal、tagIds必填；tagIds为非空数组，元素必须取自输入 skills 中出现的标准技能标签ID，禁止编造；
   - 修改技能点（targetId=spId）：name/abilityGoal/tagIds 给出需要修改的字段（tagIds 给出时整体替换）；
   - 修改课程体系（targetType=CURRICULUM、targetId=courseSystemId）：majorName/academicYear/versionNo/remark 给出需要修改的字段；
   - changePayload 的键只允许上述行字段名：输入数据中的 outline（课程大纲）、positioning（课程定位）、spName、goal、skills 是上下文描述字段，禁止作为 changePayload 键输出（大纲写 syllabus、课程定位与能力目标写 objective、技能点名称写 name、能力目标写 abilityGoal、技能标签写 tagIds）；
5. 每条建议的 changeItems 尽量给出至少一条可直接执行的变更；确实无法结构化落地时给空数组 []，并在 desc 写清人工落地步骤。

优先级判定规则：
高优先级：岗位缺口大、当前课程完全缺失核心技能，直接影响学生就业匹配；
中优先级：部分技能匹配不足，课程存在内容滞后，需要迭代优化；
低优先级：属于加分技能、小众岗位需求，可选增补，不强制改造。
再次强调输出格式：直接输出JSON数组原文，首个字符是 [，最后一个字符是 ]；禁止代码围栏、解释、前言或任何多余文字。
{JSON}
```

- **`{JSON}` 占位符替换**：将相关数据库表的字段与注释和外部上传文件内容（含表头）序列化为 JSON（结构即提示词输入说明：`recommendedTypes` 建议范围、`notes` 补充说明、`jobs` 外部招聘岗位数据集、`courseSystem` 本校课程体系含课程与技能点、`tagVocabulary` 期间标准技能需求词表）后替换占位符，调用 AI 请求接口获取响应业务数据。
- **分析依据必含项**（与提示词分析规则一致）：专业方向建议依据必须含对应岗位数量、岗位增长占比、岗位增速、现有课程体系对目标岗位的技能覆盖率；课程内容建议依据必须含课程内容陈旧度、岗位技能匹配缺口；知识技能点建议依据必须含建议新增/修改/移除的技能点清单、岗位技能缺口。
- **输出契约**：严格 JSON 数组，无解释/前言/markdown/代码围栏/注释（首个字符 [、末个字符 ]；2026-12-12 方案 B 提示词强化：围栏包裹曾致 parseArray 失败 502）；对象固定六字段 `recommendedType / level / title / desc / accordingTo / changeItems`；recommendedType 取三类范围之一，level 取"高优先级/中优先级/低优先级"（判定规则见提示词），accordingTo 为依据数组，changeItems 为变更明细数组（元素固定三字段 targetType/targetId/changePayload；targetId 非空必须取自输入清单 ID 且与 targetType 匹配、tagIds 必须取自输入可见标准技能标签 ID，禁止编造；允许空数组=无自动落地变更，采纳仅记录决策）；changePayload 键必须落在行字段白名单内（=规则 4 行字段名，2026-12-12 用户裁决 A：上下文字段名 outline/positioning/spName/goal/skills 不得落行字段，生成侧结构校验拦截重试，采纳侧白名单 422 整单回滚兜底）；缺字段或越界取值视为结构校验失败，显式报错不落库。
- **产出规模**：每次生成 10~14 条建议；条数不足或超范围显式暴露，不静默截断或补齐。
- **落库衔接**：recommendedType → `major_adjustment_suggestion.recommended_type`（MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT），level → `priority`（HIGH/MEDIUM/LOW），title → `title`，desc → `description`，accordingTo → 建议依据（`basis_source` 与快照 `snapshot_json`）；生成参数落 `major_suggestion_batch`（curriculum_id（学年+版本号）/analysis_period（可多季度合并）/scope/remark）；changeItems → `major_suggestion_item`（target_type/target_id/change_payload，2026-12-12 裁决：生成时随建议落库，采纳即按其回放写入课程四类实体，见 #2.3）。

#### 技能抽取提示词契约（用户裁决 2026-11-27）

技能抽取（`POST /internal/ai/skill-extractions`，数据服务按批次逐岗位调用）使用固定提示词，抽取口径与 spec REQ-18/INV-03 一致（原始标签保留原文）。提示词原文如下：

```text
你是岗位标签抽取助手。
输入JSON数组：{dynamicJson}
字段说明：
- id：岗位编码
- jobName：岗位名称
- jd：岗位详情

任务规则：
从每条岗位里挑最核心的技能相关的表达抽出来当原始标签（就三类东西：具体技能、用到的工具或框架、还有工程能力，像"分库分表""性能调优"这种也算），每条岗位抽 3 个左右（一般 2~4 个），只留岗位真正要求的核心技能，次要的、沾边的不要；
1. 标签必须是岗位名称或 jD 里逐字连续出现的原文片段，系统会逐字校验：原文怎么写就怎么存，禁止翻译、禁止改写、禁止统一大小写、禁止同义替换。jD 写的 "springboot" 就存 "springboot"，jD 写的 "Risk Analysis" 就存 "Risk Analysis"（不准翻成"风险分析"），原文长什么样就存什么样；
2. 只抽技能相关的。学历、年龄、性别、薪资、福利、公司介绍这些一概不要；
3. 同一条岗位里同一个写法反复出现的只留一条；同一个技能有多种写法的也只挑一种写法抽，别重复占位，合并归一是后面标准映射的活，这里不用管；
4. 岗位名称里带的技能也要抽（比如 "java高级开发工程师" 里的 java），jD 里没写同样算数；
5. 一条岗位里确实没有任何技能相关的内容，就返回空数组，别硬凑；核心技能不足 3 个就少抽，别为了凑数硬加。

输出硬性要求：
1. 只返回标准JSON，不要额外解释、不要markdown、不要注释；
2. 返回数组内每个对象必须保留原 id、jobName，追加 tags 字段，tags 是字符串数组；
3. 每条标签就是原文里的那个词，尽量短，别把整句职责抄进来；
4. 每个标签都必须能在该岗位的岗位名称或 jD 原文里完整连续找到，哪怕只有一条是翻译或改写来的，整批结果都会被判为无效；
5. 严格JSON格式，不能有多余逗号。
```

- **`{dynamicJson}` 占位符替换**：将相关数据库表的字段与注释和外部上传文件内容（含表头）序列化为 JSON 数组（元素 `{id: 岗位编码, jobName: 岗位名称, jd: 岗位详情}`）后替换占位符，调用 AI 请求接口获取响应业务数据。
- **抽取口径**：三类技能表达（具体技能、工具/框架、工程能力）中挑核心的抽，每条岗位 3 个左右（一般 2~4 个，宁缺毋滥不硬凑）；标签保留 JD 原始写法，不改写、不翻译、不统一大小写（INV-03）；标签必须为岗位名称或 JD 原文的连续片段（结构校验逐字比对原文）；不抽学历、年龄、性别、薪资、福利、公司介绍等非技能内容；同岗位相同写法只留一条，同一技能多种写法只抽一种（合并归一属标准标签映射）；岗位名称中的技能同样抽取；无技能内容返回空数组，不硬凑。
- **输出契约**：严格 JSON 数组，元素保留原 id、jobName 并追加 `tags`（字符串数组，标签为原文短词）；缺字段、tags 非字符串数组、多余解释/注释视为结构校验失败，显式报错不落库；标签非原文连续片段（被翻译/改写）视为结构校验失败（INV-03），显式报错不落库。
- **落库衔接**：tags[] → `raw_skill_tag`（tag_text 保留原文，不丢弃、不改写，INV-03）。

#### 标签映射提示词契约（用户裁决 2026-11-27）

标准标签映射（`POST /internal/ai/tag-mappings`）使用固定提示词，映射口径与 spec REQ-19 及多对一裁决一致（一个原始标签只映射一个标准标签）。提示词原文如下：

```text
你是标签映射专家。
输入：{dynamicJson}
说明：
1. standardTags：系统标准技能标签字典，key 是标签编码，value 是标签名称。
2. rawTags：原始技能标签数组，id 是原始标签编码，tagText 是从岗位文本里抽出来的原始写法。

匹配规则：
1. 原始标签和标准标签说法一致（忽略大小写和首尾空格）：
   - matchType="完全匹配"，level="100%"，status="已映射"
2. 说法不同但指的是同一个东西（"springboot" 对 "Spring Boot"、"k8s" 对 "Kubernetes" 这种）：
   - 【强制约束】只能从 standardTags 现有的 key 里挑，禁止编造不存在的标签编码；
   - 一个原始标签只映射一个标准标签，别整一对多；
   - 挑语义上最接近的那个：matchType="AI 语义匹配"，level 输出 0~100% 之间你觉得靠谱的置信度，status="已映射"
3. 硬是找不到说得过去的标准标签：
   - matchType="待确认"，level="-"，status="待映射"。宁可空着等人工新增标签，也不要拿一个不相干的凑数。

输出强制要求：
- 只返回标准JSON数组，禁止任何解释、备注、markdown、额外文字；
- rawTags 里每个标签必须单独一条，顺序跟输入保持一致，固定结构：
{
    "rawTagId": "原始标签编码",
    "rawTagText": "原始标签文本",
    "standardTagKey": "匹配到的标准标签编码",
    "standardTagValue": "匹配编码对应的标签名称",
    "matchType": "",
    "level": "",
    "status": ""
}
- level 是字符串类型，带百分号；没匹配上固定写 "-"；
- standardTagKey、standardTagValue 必须成对来自 standardTags，不能自行构造；没匹配上时这两个字段固定留空字符串，不要写 "无"、"N/A" 之类的占位；
- rawTagText 必须逐字照抄输入里的 tagText（原文保留，INV-03），禁止翻译、改写、统一大小写或增删字符。
```

- **`{dynamicJson}` 占位符替换**：将相关数据库表的字段与注释和外部上传文件内容（含表头）序列化为 JSON（结构即提示词输入说明：`standardTags` 标准技能标签字典（key=标签编码、value=标签名称）、`rawTags` 原始技能标签数组（id=原始标签编码、tagText=原始写法））后替换占位符，调用 AI 请求接口获取响应业务数据。
- **映射口径**：说法一致（忽略大小写与首尾空格）→ 完全匹配/100%/已映射；语义相同（如 "springboot"→"Spring Boot"）→ AI 语义匹配/0~100% 置信度/已映射，**只能从 standardTags 现有 key 选择、禁止编造**，一个原始标签只映射一个标准标签（禁止一对多，unique(raw\_tag\_id)）；找不到 → 待确认/-/待映射，宁缺毋滥不凑数（待数据分析员新增标准标签后映射）。
- **输出契约**：严格 JSON 数组；rawTags 每标签一条且保持输入顺序；对象固定七字段 `rawTagId / rawTagText / standardTagKey / standardTagValue / matchType / level / status`；level 字符串带百分号、无匹配固定 `"-"`；standardTagKey/Value 必须成对来自 standardTags，无匹配时成对留空字符串（不写占位值），编造或缺字段视为结构校验失败，显式报错不落库。
- **落库衔接**：status 已映射 → 新建 `skill_tag_mapping`（mapped\_by=AI，自动生效）；待映射 → 不建映射行（上表词表翻译）；matchType/level 为响应结构必需，**当前不落库**（`skill_tag_mapping` 无对应列）。

#### AI 协同岗位判定提示词契约（用户裁决 2026-11-27）

AI 协同岗位判定（`POST /internal/ai/job-classifications` 的 AI 协同标记能力）使用固定提示词，判定口径与 spec 术语「AI 协同岗位」/REQ-20 一致。提示词原文如下：

```text
你是岗位语义识别助手。
输入JSON数组：{dynamicJson}
字段说明：
- id：岗位编码
- jobName：岗位名称
- jd：岗位详情
- skills：岗位已经映射的标准技能标签，判断的时候可以拿来做参考

任务规则：
判断每条岗位算不算【AI 协同岗位】——干活过程中要用到 AI 工具或者 AI 辅助能力的岗位。口径先讲明白：
1. AI 协同岗位不等于 AI 算法研发岗。大模型、算法这类研发岗肯定算，但开发、测试、运维、数据这些岗位一样可能算，关键是工作里到底用不用得上 AI；
2. 算的典型情况：写代码要用 Copilot、Cursor 这类 AI 编程助手；做大模型应用、智能体、RAG 相关开发；用 AI 生成测试用例、做数据分析、写文案这类提效的活；搞提示词工程；
3. 不算的情况：只是公司做的生意跟 AI 沾边，或者 JD 里顺嘴带一句"了解人工智能"，但岗位本身干活根本用不到 AI 的；
4. 别看到一两个关键词就下结论，重点看 JD 的主要职责到底在说什么。JD 没写几句话、实在判断不出来的，按 0 算。

符合 aiCollaborativeFlag = 1，不符合 aiCollaborativeFlag = 0。

输出硬性要求：
1. 只返回标准JSON，不要额外解释、不要markdown、不要注释；
2. 返回数组内每个对象必须保留原 id、jobName，追加 aiCollaborativeFlag 字段；
3. aiCollaborativeFlag 类型为数字（0/1），不要字符串；
4. 严格JSON格式，不能有多余逗号。
```

- **`{dynamicJson}` 占位符替换**：将相关数据库表的字段与注释和外部上传文件内容（含表头）序列化为 JSON 数组（元素 `{id: 岗位编码, jobName: 岗位名称, jd: 岗位详情, skills: 已映射标准技能标签（参考）}`）后替换占位符，调用 AI 请求接口获取响应业务数据。
- **判定口径**：AI 协同岗位=工作中需使用 AI 工具或 AI 辅助能力的岗位，不等同于 AI 算法研发岗（研发岗算，开发/测试/运维/数据岗按实际是否用到 AI 判定）；典型计入：AI 编程助手（Copilot/Cursor 等）、大模型应用/智能体/RAG 开发、AI 生成测试用例/数据分析/文案等提效、提示词工程；不计入：公司业务涉 AI 或 JD 顺带提及但岗位本身用不到 AI；以 JD 主要职责为准，不看个别关键词；JD 信息不足判断不出按 0（非协同）计。
- **输出契约**：严格 JSON 数组，元素保留原 id、jobName 并追加 `aiCollaborativeFlag`（数字 0/1，非字符串）；缺字段或字符串型 flag 视为结构校验失败，显式报错不落库。
- **落库衔接**：aiCollaborativeFlag → `raw_recruitment_record.is_ai_collaborative`（1=是、0=否；AI 未执行或失败保持 NULL=未判定），自动生效、不可人工修正（INV-04）。

#### 岗位分类提示词契约（AI 起草，用户授权补录 2026-12-03）

岗位分类（`POST /internal/ai/job-classifications` 的岗位族归类能力）使用固定提示词，判定口径与 spec 术语「软件研发/数据与 AI/测试运维/其他岗位」及 REQ-20 一致。提示词原文如下：

```text
你是岗位职责分类助手。
输入JSON数组：{dynamicJson}
字段说明：
- id：岗位编码
- jobName：岗位名称
- jd：岗位详情
- skills：岗位已经映射的标准技能标签，仅供参考

任务规则：
把每条岗位归入四类岗位族之一，取值只能是：软件研发、数据与 AI、测试运维、其他岗位。
1. 软件研发：后端、前端、移动端等开发类岗位；
2. 数据与 AI：算法、大模型、数据开发、数据分析、AI应用开发等岗位；
3. 测试运维：测试、DevOps、运维、服务器或云运维等岗位；
4. 其他岗位：不属于前三类的岗位。以岗位主要职责为准，确实归不进前三类才归其他岗位。

输出硬性要求：
1. 只返回标准JSON，不要额外解释、不要markdown、不要注释；
2. 返回数组内每个对象必须保留原 id、jobName，追加 jobFamily 字段；
3. jobFamily 类型为字符串，取值只能是：软件研发、数据与 AI、测试运维、其他岗位；
4. 严格JSON格式，不能有多余逗号。
```

- **`{dynamicJson}` 占位符替换**：将相关数据库表的字段与注释和外部上传文件内容（含表头）序列化为 JSON 数组（元素 `{id: 岗位编码, jobName: 岗位名称, jd: 岗位详情, skills: 已映射标准技能标签（参考）}`）后替换占位符，调用 AI 请求接口获取响应业务数据。
- **判定口径**：四类岗位族互斥完备，前三类并集为软件相关岗位，其他岗位仅进入全岗位统计（spec REQ-20）；AI 无法归入前三类时归为其他岗位属于业务结果，网络失败不得默认其他岗位（plan.md#1.5）。
- **输出契约**：严格 JSON 数组，元素保留原 id、jobName 并追加 `jobFamily`（字符串，取值=四类词表：软件研发、数据与 AI、测试运维、其他岗位）；缺字段、越界取值或多余解释/注释视为结构校验失败，显式报错不落库。
- **落库衔接**：jobFamily → `raw_recruitment_record.software_category`（软件研发→SOFTWARE\_DEV、数据与 AI→DATA\_AI、测试运维→TEST\_OPS、其他岗位→OTHER，见 db-design.md 数据字典；AI 未执行或失败保持 NULL，不以"其他岗位"冒充未判定）。

### 3.5 核心 DTO 契约

```typescript
type Role = "SYSTEM_ADMIN" | "SUPER_ADMIN" | "AUDITOR" | "TEACHER" | "DATA_ANALYST" | "PROGRAM_DIRECTOR"; // SUPER_ADMIN=不受角色功能划分限制（spec.md#用户与角色，2026-12-07 裁决）
// 角色门总则（2026-12-08 实现口径）：各服务端点角色门（本文档各表「仅 X / 403」）一律放行 SUPER_ADMIN；
//   未登录 401 不豁免；SYSTEM_ADMIN 既有数据范围限制（仅系统配置数据）不受影响。

interface ApiError {
  code: string;
  message: string;
  requestId: string;
  service?: string;         // 网关或下游服务标识，不含内部地址/堆栈
  details?: Array<{ field?: string; reason: string }>;
}

interface Page<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}

interface ModelUsage {
  planCode: string;          // 套餐标识
  periodStart: string;       // 计费周期开始（UTC，YYYY-MM-DD HH:mm:ss）
  periodEnd: string;         // 计费周期结束（UTC，YYYY-MM-DD HH:mm:ss）
  totalCredits: number;      // 周期积分总额度（含补偿积分）
  usedCredits: number;       // 周期已用积分
  remainingCredits: number;  // 周期剩余积分 = max(0, 总额度 - 已用积分)
  autoRenew: boolean;        // 是否开启自动续费
  clawEnabled: boolean;      // 是否启用 MiMo Claw
}

interface AnalysisFilter {
  from?: string;
  to?: string;
  enterpriseNames?: string[];
  cities?: string[];
  jobNames?: string[];
  standardTagIds?: string[];
}

interface ComparisonValue {
  current: string;
  baseline?: string;
  rate?: string;
  comparisonAvailable: boolean;
}

interface ImportMappingItem {
  sourceHeader: string;
  sourceSample?: string;
  systemField?: string;
  matchMethod: "CACHE" | "EXACT" | "DICTIONARY" | "AI_SEMANTIC" | "MANUAL";
  status: "PENDING_CONFIRMATION" | "CONFIRMED" | "UNMAPPED";
  diagnostic?: string;
}

interface TaggingTaskView {
  id: string;
  type: "SKILL_EXTRACTION" | "TAG_MAPPING" | "JOB_CLASSIFICATION" | "AI_COLLABORATION" | "ENTERPRISE_MARKING";
  status: "PENDING" | "RUNNING" | "SUCCEEDED" | "FAILED";
  total: number;
  succeeded: number;
  failed: number;
  diagnostic?: string;
}

type ImportTaskStatus = "QUEUED" | "PENDING" | "PROCESSED" | "ANALYZING" | "COMPLETED" | "FAILED";

interface ImportUploadSessionView {
  uploadId: string;
  fileName: string;
  fileSize: number;
  chunkSize: number;
  totalChunks: number;
  uploadedChunkIndexes: number[];
  taskId?: string;
}

interface ImportConfirmationData {
  sourceHeaders: string[];
  firstRow?: Record<string, string>;
  rawRecordCount: number;
  mappings: ImportMappingItem[];
  diagnostic?: string;
}

interface ImportTaskView {
  id: string;
  taskCode: string;
  fileName: string;
  importerName: string;
  createdAt: string;
  pendingAt?: string;         // 进入待处理的时间，2小时超时以此为起点
  completedAt?: string;
  importStatus: ImportTaskStatus;
  taggingStatus: "NOT_STARTED" | TaggingTaskView["status"];
  exceptionReason?: string;
  confirmation?: ImportConfirmationData;
  version: number;
}

interface RatioValue {
  numerator: number;
  denominator: number;
  value?: string;
  available: boolean;
}

interface ImportResultView {
  task: ImportTaskView;
  counts: { raw: number; valid: number; duplicate: number; discarded: number; softwareRelated: number };
  rates: { valid: RatioValue; duplicate: RatioValue; discarded: RatioValue; softwareImport: RatioValue; aiTaggingSuccess: RatioValue };
  // 批次有效记录发布日期范围（2026-12-11 用户裁决）：口径=有效记录（is_duplicate=0 AND is_discarded=0）publish_time min/max，
  // 格式 yyyy-MM-dd；无有效记录或全无发布日期=null；生成建议弹窗据此自动推导分析依据周期（跨年按覆盖月份更多的一年截断，可手动调整）
  publishRange: { min: string; max: string } | null;
  // 批次分析范围内公司清单（REQ-24 分析范围仅限软数智云企业数据；2026-12-11 用户裁决，INV-11 依据可追溯）：
  // 口径=有效记录（is_duplicate=0 AND is_discarded=0）中软数智云企业（enterprise_track=1）的清洗后企业名称精确去重
  //（数据覆盖企业口径，不合并别名），按名称升序；无分析范围内公司=空数组；生成建议弹窗据此提示批次覆盖公司
  analysisCompanies: string[];
  jobs: Page<{ rawRecordId: string; enterpriseName: string; jobName: string; status: string; diagnostic?: string; skills: string[] }>;
}

interface DashboardMetrics {
  jobDemandTotal: { count: number; yearOnYear: ComparisonValue; monthOnMonth: ComparisonValue };
  skillTags: { distinctCount: number; newCount: number; courseUncoveredCount: number; monthly: Array<{ month: string; count: number }> };
  aiCollaboration: { numerator: number; denominator: number; ratio?: string; ppToLastYear?: string; comparisonAvailable: boolean };
  enterprises: { distinctCount: number; quarterlyNewCount: number; cityCount: number; targetCoverageRate?: string; targetCoverageAvailable: boolean };
}

interface SkillHotnessItem {
  tagId: string;
  tagName: string;
  frequencyScore: string;
  salaryPremiumScore?: string;
  growthScore: string;
  score: string;
  salaryFactorAvailable: boolean;
  comparabilityWeak: boolean;
}

interface CourseUpdateChange {
  // 课程更新变更项类型（独立于建议范围；十类建议类型已废止，用户裁决 2026-11-27）；课程更新变更项另按 course_update_item 的 INSERT/UPDATE × 四类对象表达
  changeType: "ADD_MAJOR_DIRECTION" | "ADJUST_MAJOR_DIRECTION" | "MERGE_MAJOR_DIRECTION" | "CANCEL_MAJOR_DIRECTION" | "NEW_COURSE" | "DELETE_COURSE" | "ADJUST_COURSE_OUTLINE" | "ADD_SKP" | "UPDATE_SKP_GOAL" | "REMOVE_SKP";
  targetId?: string;
  payload: Record<string, unknown>;
  displayMarker?: "PENDING_UPDATE" | "NEW";
}
```

- 成功响应直接返回业务 DTO，不再套通用 `Result<T>`；分页与错误结构统一。
- `courseUncoveredCount` 与 AC-35 岗位需求缺口使用不同字段和计算方向。
- 不可计算必须配 `Available=false` 或明确状态；不能用 `null` 同时表达无数据和计算失败。
- 内部 DTO 与公共 DTO 分开版本化评审；不得把内部服务契约直接暴露给前端。

### 3.6 状态码与异常响应

| 情形 | 状态码与策略 |
|---|---|
| 参数格式错误 | 400；稳定错误码与字段级 details |
| 未登录/令牌失效 | 401；前端清理认证态并跳登录 |
| 功能或数据范围越权 | 403；不得降级为空列表 |
| 对象不存在或不可见 | 404；避免泄露无权对象 |
| 状态迁移、版本冲突、重复提交 | 409；返回当前状态或阻止原因 |
| 业务字段/内容校验失败 | 422；明确字段、行号和原因 |
| 文件超限/类型不支持 | 413/415 |
| 请求超过限流阈值 | 429；携带 Retry-After |
| 下游服务不可用 | 503；携带 requestId 与服务标识，不伪装空结果 |
| AI 上游同步调用失败 | 502 或可继续人工操作的明确失败结果；不得返回伪成功 |
| 异步 AI 失败 | 任务查询 200，打标子任务 FAILED、导入主任务为失败且含诊断 |
| 本地数据库、存储、导出故障 | 500；响应不暴露堆栈、密钥或内部连接信息 |

- **稳定错误码清单**（`ApiError.code` 取值，锚定 plan.md#3.5）：`INVALID_ARGUMENT`、`UNAUTHENTICATED`、`FORBIDDEN`、`NOT_FOUND`、`CONFLICT`、`UNPROCESSABLE`、`PAYLOAD_TOO_LARGE`、`UNSUPPORTED_MEDIA_TYPE`、`RATE_LIMITED`、`BAD_GATEWAY`、`SERVICE_UNAVAILABLE`、`INTERNAL_ERROR`。（2026-11-30 用户裁决补录，收录限流 `RATE_LIMITED`）

### 3.7 前后端联动验证约束

| 约束目标 | 约束内容 | 落地与验证方式 |
|---|---|---|
| 环境与配置 | 前端只访问网关，baseURL 与代理一致 | `.env` 使用 `/api`；网关 Smoke 检查用户服务和健康端点 |
| 类型契约 | TypeScript 类型与公共 DTO 一致 | 契约样例由所属服务测试固定，前端 Service 复用样例；代码评审检查双端变更 |
| 异常拦截 | Store/Service 统一处理 API 错误 | API Client 转 `ApiError`；Composable 写入错误态，禁止未处理 Promise |
| 错误反馈 | 4xx/5xx/业务失败有用户级提示 | 401/403/409/429/503 分别处理；全局 Toast + 区块详情 |
| 契约同步 | 路由或参数变更同步前端 Service | 同一任务包含服务契约测试、前端类型与联动测试 |
| 下载一致性 | 只有完整成功响应才保存文件 | 校验状态与响应类型；失败读取 ApiError，不保存半截文件 |

### 3.8 模型映射边界

- Controller 用 Bean Validation 校验请求形状，Service 再校验业务必填、权限和状态。
- MapStruct 显式转换 DTO/Entity；未映射字段编译期暴露，禁止默认值掩盖错误。
- 前端使用独立 ViewModel；跨服务响应先在调用方 Client 转为内部 DTO，再进入 Service。
- 服务间不得直接复用 Entity 包或共享数据库模型。

---

## 4. 非功能性设计

### 4.1 防御性策略（Fail-Fast）

| 类型 | 处理方式 | 示例 |
|---|---|---|
| 可预期业务校验 | Service/纯组件返回类型化校验或资格结果；Controller 映射 400/409/422 | 薪资异常、打标未结束、审批状态冲突 |
| 可预期空结果 | 明确空集合/空态，不当作系统故障 | 无匹配岗位、空目标清单 |
| 不可计算指标 | 返回不可计算标记和本期原值 | 零基期、零分母 |
| 远程调用故障 | Client 设置连接/读取超时，抛出含服务与 requestId 的异常 | 令牌校验（Redis）、AI、课程覆盖、审计分片、模型用量（套餐余量接口） |
| Redis 不可用 | 令牌校验显式拒绝（503/401）；映射缓存回退 AI、查询缓存回源数据库、分布式锁不可得任务保持排队显式提示；不静默降级 | 登录、缓存、导入执行权 |
| 非法 AI 内容 | AI 服务结构校验失败返回错误；调用方任务 FAILED | 网络失败不得默认其他岗位 |
| 数据库/磁盘故障 | 本地事务回滚，全局错误处理记录诊断 | 保存、备份、下载、导出 |

- 不做吞错 fallback、默认权限、默认标签或伪空审计；只有 spec 明确的“AI 成功但无法分类 → 其他岗位”属于业务结果。
- 远程重试仅用于幂等操作；分片 PUT 按 uploadId/chunkIndex 幂等，非幂等 POST 不自动盲目重试，避免重复导入或重复审批。
- AI 打标不设置全任务处理时长上限；连接/读取超时只约束单次 HTTP 调用，不得用全局 watchdog 将仍在执行的长任务自动判为失败。

### 4.2 配置与环境

| 配置类别 | 方案 |
|---|---|
| 服务发现 | 各服务注册至 Nacos（server-addr `http://127.0.0.1:8848/nacos`，可用环境变量覆盖），网关路由与内部 Feign 客户端按服务名（lb://）调用，连接/读取超时显式配置；Nacos 同时作为 AI 提示词配置中心（dataId `ai-service.yaml`、group `DEFAULT_GROUP`，用户裁决 2026-12-07，仅此范围），其余配置仍用 `application.yml` + 环境变量；Nacos 不可用时启动与调用显式失败，不回退固定地址直连 |
| 数据库 | 用户/数据/课程服务分别配置独立 schema 和最小权限账号；禁止交叉连接；连接驱动 `com.mysql.cj.jdbc.Driver`；开发环境默认用户名 `root`（用户裁决 2026-11-26），密码只经环境变量 `MYSQL_PASSWORD` 注入，不写入文档与版本库 |
| AI | 仅 AI 服务持有供应商 URL、API Key、模型名和超时，以及大模型套餐余量接口的 Base URL 与 Token Plan API Key；其他服务不得保存模型密钥；模型用量不落库不缓存，每次查询实时透传。模型接入登记元数据（名称/服务商/接入方式/BaseURL/状态/备注）由用户服务入库管理（`sys_model_access`，REQ-32，用户裁决 2026-12-12），**不含密钥**；登记中的 Base URL 仅作台账参考，实际调用地址仍以 ai-service 环境变量为准 |
| 文件存储 | 数据服务配置受保护目录；启动期校验可写，上传目录不暴露为静态 Web 根目录；分片与合并文件均流式读写 |
| 导入处理 | 数据服务在配置文件中设置 `max-file-size`（默认3GB）、`large-file-threshold`（默认500MB）和分片大小；按会话声明及合并后实际大小双重校验上限，网关只限制单分片大小且不缓冲完整文件，解析消费者并发固定为1 |
| 令牌与安全 | 用户服务签发令牌并写入 Redis（仅存摘要，TTL 可配置，注销即删）；网关直读 Redis 校验，免每请求 introspection；网关剥离外部身份头，内部服务地址不公开 |
| Redis | 单实例共用，键前缀按服务隔离（`user:token:`、`data:mapping:`、`dash:`、`lock:`）；地址/密码经环境变量注入；令牌 TTL、缓存 TTL、锁超时可配置；启动期校验连通性 |
| 多环境 | `application.yml` 放公共非敏感默认值，dev/test/prod 覆盖环境差异；密钥只经环境变量注入 |
| 业务参数 | 学校城市等由用户服务统一保存并审计；业务服务通过内部 API 获取 |
| 时间 | 各服务注入 Clock；待处理超时使用 pendingAt 起算，2 小时、90 天和期间测试使用固定时钟 |

### 4.3 可观测性、审计与健康检查

- 网关生成/透传 `X-Request-Id`，所有服务写入 MDC；下游 Client 继续透传，错误响应携带同一 ID。
- 关键日志包含服务名、任务/对象 ID、操作者、下游服务和耗时；密码、令牌、密钥、完整 JD 不进入日志。
- 用户/数据/课程服务分别将关键业务审计与本地事务一并提交；审计至少保留 1 年。
- 网关只暴露必要健康信息；业务服务 readiness 检查自身数据库/存储。AI 服务不可用不影响登录和人工课程操作。
- 记录普通查询耗时、下游调用耗时、AI 成功率、积压任务、缓存命中率、Redis 可用性、审计分片失败与备份结果；不引入完整可观测性平台。

### 4.4 性能、安全与恢复

- **查询性能**：数据服务使用 MyBatis 聚合、必要索引和分页；禁止将 10 万行加载到 JVM 统计。
- **跨服务性能**：课程匹配/审计汇总使用有界分页与明确超时；20 并发下测量网关与内部调用总耗时，普通查询总响应不超过 3 秒。
- **导入性能**：分片经网关流式转发并直接落盘，不缓冲完整 3GB 文件；合并后超过默认500MB阈值即后台分批处理，CSV 按行边界切割读取，XLSX 使用 POI 事件模型按行流式解析，禁止整文件载入 JVM。解析队列同一时刻仅一个消费者（Redis 分布式锁保证多实例安全），AI 分批调用与解析执行权分离。判重以（清洗后公司名称、清洗后岗位名称、发布时间）组合索引批量比对当前任务与历史原始记录，禁止逐行全表扫描。
- **认证安全**：随机高熵不透明令牌、Redis 摘要存储（网关直读校验）、过期与注销即时撤销；网关验证失败不得匿名放行。
- **内部安全**：仅网关可接收公共流量，内部端口网络受限；所有服务剥离并重建可信身份上下文。
- **应用安全**：BCrypt、参数化 SQL、安全响应头、CORS 白名单、资源路径规范化、文件类型与内容双重校验。
- **备份恢复**：每日协调备份用户/数据/课程 schema 及文件；任一失败整体失败。通过维护窗口和恢复演练验证 RPO≤24h、RTO≤8h 及跨服务引用一致性；默认3GB文件与分片目录纳入磁盘容量和恢复演练；Redis 数据可重建（见假设），不纳入备份。
- **浏览器兼容**：支持 Chrome、Edge 最新两个大版本，前端契约与 E2E 覆盖分片续传和任务状态展示。
- **缓存策略（用户裁决 2026-11-26）**：引入 Redis 提速——字段映射缓存（Redis 单层存储，替代 `import_mapping_cache` 表，丢失或失效自动回退 AI 预映射）、看板/查询结果缓存（正式导入完成、标签新增/合并、目标企业清单保存、课程与建议生效等数据变更后立即失效重建）、登录令牌与导入执行权分布式锁；不引入本地二级缓存；缓存只影响性能不影响业务口径，命中结果必须与回源结果一致。

---

## 5. 测试驱动与验收契约（TDD）

### 5.1 强制 TDD 执行规则

- 每个任务先选择一个 REQ/AC/INV，编写**会失败且原因正确**的测试（Red），再写最小实现通过（Green），最后仅在不改变外部行为时重构（Refactor）。
- 禁止先写实现后补“走过场”测试；修复缺陷必须先添加可复现失败测试。
- 测试命名包含 AC，例如 `AC17_skillHotness_shouldReweighWhenSalaryUnavailable`；类描述同时引用 REQ。
- Mock 只用于隔离外部服务/时间，不 Mock 当前正在测试的业务组件；重构前后相同测试必须通过。

### 5.2 各层测试目标与工具

| 层级 | 目标与边界 | 工具与规则 |
|---|---|---|
| 纯业务组件测试 | 清洗、校验、判重、指标、状态规则；不启动 Spring | JUnit 5 + AssertJ；核心组合表格驱动 |
| Service 测试 | 权限、事务编排、自动发布条件、幂等重试、AI失败保留成果 | JUnit 5 + Mockito；固定 Clock |
| Mapper/存储测试 | MyBatis 口径、独立 schema、约束、分片存储/合并与文件流式解析 | MySQL 集成（开发机外部 MySQL 8.0 经环境变量直连，CI Testcontainers MySQL，用户裁决 2026-11-30）、临时目录 |
| 服务 API 测试 | MVC契约、错误码、角色、数据范围、本地事务 | `@SpringBootTest` + MockMvc + 测试数据库 |
| 跨服务契约测试 | 请求/响应、超时、非法响应、requestId、幂等合并 | WireMock/MockWebServer；提供方与调用方共享样例 |
| 网关测试 | 路由、令牌校验（直读 Redis）、身份头防伪造、下游失败 | Spring Cloud Gateway 测试 + Redis 集成（CI 用 Testcontainers Redis；无容器开发机用 RESP/TCP 兼容的内存 Redis 替身，用户裁决 2026-11-30）+ 模拟用户/业务服务 |
| 前端测试 | DTO转换、加载/空/错误态、权限导航、下载失败 | Vitest + Vue Test Utils |
| E2E | 经真实网关的跨服务核心旅程 | Playwright；AI 使用明确测试替身，不冒充生产模型 |
| 非功能 | 10万/20并发/3秒、默认3GB上限与500MB阈值、分片续传、单任务队列、AI无总时限、备份恢复、审计导出 | 固定性能脚本、可配置小边界测试与恢复演练记录 |

### 5.3 核心表格驱动测试设计

#### 基础清洗与判重（已裁决口径：三字段判重键、含历史比对、先出现者有效）

| 用例 | 记录1（公司 / 岗位 / 发布时间） | 记录2 | 预期 |
|---|---|---|---|
| 首尾与连续空白 | ` ACME  Corp` / `Java  开发` / `2026-01` | `acme corp` / `java 开发` / `2026-01` | 清洗键相同，判为重复 |
| 英文大小写 | `AcMe` / `JAVA` / `2026-01` | `aCmE` / `java` / `2026-01` | 清洗键相同，判为重复 |
| 全半角 | `ＡＣＭＥ` / `Ｊａｖａ　开发` / `2026-01` | `acme` / `java 开发` / `2026-01` | 清洗键相同，判为重复 |
| 公司不同 | `ACME` / `Java` / `2026-01` | `ACME-X` / `Java` / `2026-01` | 不重复 |
| 岗位同义而非精确相同 | `ACME` / `Java开发` / `2026-01` | `ACME` / `后端开发` / `2026-01` | 不重复、不建别名 |
| 发布时间不同 | `ACME` / `Java` / `2026-01` | `ACME` / `Java` / `2026-06` | 不重复，跨期需求独立进入趋势统计 |
| 发布时间均缺失 | `ACME` / `Java` / 缺失 | `ACME` / `Java` / 缺失 | 清洗键相同，判为重复 |
| 一个缺失一个有值 | `ACME` / `Java` / 缺失 | `ACME` / `Java` / `2026-01` | 不重复 |
| 命中历史记录 | 历史已入库 `ACME` / `Java` / `2026-01` | 新上传同键记录 | 新记录标重，历史记录保持有效 |
| 同任务内重复 | 行序1 `ACME` / `Java` / `2026-01` | 行序9同键 | 行1有效，行9标重 |
| 必填缺失 | 空公司 / `Java` | `ACME` / `Java` | 校验废弃，不静默判重 |
| 重复后续处理 | 两条原始记录已保存 | 执行统计/AI选取 | 两条保留，先出现者有效，重复项排除 |

#### 分片上传、大文件与串行队列

| 场景 | 操作 | 预期 |
|---|---|---|
| 上传中断且已有分片成功 | 查询会话并断点续传 | 仅补传缺失/失败分片，不重传完整文件 |
| 同一分片重复上传且校验和一致 | 重试同一 chunkIndex | 幂等成功，不重复保存 |
| 同一分索引出现不同校验和 | 重试同一 chunkIndex | 409，原分片不被静默覆盖 |
| 文件大小超过配置上限 | 创建会话或完成上传 | 413并明确提示，不创建成功任务 |
| 文件超过配置的大文件阈值 | 后台解析 | 切割并分批读取/解析/入库，状态从排队中到待处理，确认数据可查询 |
| 三个任务同时待执行 | 调度解析队列 | 活跃解析数始终为1，其余排队中；前一任务进入待处理并释放执行权后才处理下一任务 |
| AI 打标持续运行且未发生调用失败 | 推进固定时钟并查询 | 主任务保持分析中、子任务保持执行中，不因总耗时判失败 |

#### 数据校验与趋势适用性

| 公司/岗位 | 薪资 | 发布时间 | 预期状态 | 趋势参与 |
|---|---|---|---|---|
| 完整 | 下限≤上限且非负 | 合法 | 校验通过，等待异步分析 | 是 |
| 完整 | 缺失 | 合法 | 校验通过 + 薪资缺失 | 是 |
| 完整 | 合法 | 缺失 | 校验通过 + 发布时间缺失 | 否 |
| 公司或岗位缺失 | 任意 | 任意 | 废弃 + 90天清理时间 | 否 |
| 完整 | 负数 | 合法 | 废弃 | 否 |
| 完整 | 下限>上限 | 合法 | 废弃 | 否 |
| 完整 | 格式错误 | 合法 | 废弃 | 否 |

#### 对比、零基期与指标分母

| 场景 | 本期 / 基期 | 预期 |
|---|---|---|
| 同比正常 | 120 / 100 | 20% |
| 环比下降 | 80 / 100 | -20% |
| 零基期 | 10 / 0 | 展示10与暂无对比，rate不可用 |
| PP | 本期30% / 去年同期25% | +5个百分点 |
| AI指标卡 | AI协同20 / 全部岗位100 | 20% |
| 软件AI环形图 | 软件AI协同20 / 软件相关岗位50 | 40%，其他岗位排除 |
| 空软件岗位 | 0 / 0 | 无匹配数据，不算0% |
| 空目标企业清单 | 已覆盖0 / 清单0 | 暂无覆盖率 |

#### 技能热度归一化与缺失薪资

| 场景 | 输入摘要 | 预期 |
|---|---|---|
| 常规加权 | 三因子最大值均>0；某技能归一化均50 | 总分50 |
| 负溢价/负增速 | 原始值<0 | 因子截0，不产生负分 |
| 某因子最大值为0 | 当前范围该因子全部0 | 全部技能该因子0，不除零 |
| 无薪资 | 频次分50、增速分50、薪资不可用 | 权重5/7与2/7，总分50，标记弱可比 |
| 薪资部分缺失 | 同一技能有可用与缺失岗位 | 按B-02裁决集合计算，缺失不当0 |
| 排序同分 | 两项总分相同 | 固定次级排序键保证分页稳定 |

#### 发布、审批与跨服务异常

| 前置状态 | 操作 | 预期 |
|---|---|---|
| 至少一个打标任务非终态 | 执行自动完成检查 | 主任务保持分析中，正式数据不变 |
| 任一打标任务失败 | 执行自动完成检查 | 主任务转为失败，正式数据不变 |
| AI服务失败 | 重试分析 | 主任务重新进入分析中，仅失败/未完成环节重试 |
| 两个并发完成回调 | 同时自动发布 | 最多一次发布，数据不重复 |
| 任务进入待处理后超过2小时 | 执行超时清理 | 删除任务、文件和暂存记录；排队、上传、后台解析及其他状态不删除 |
| 课程服务或AI服务失败 | 生成调整建议 | 显式失败，不生成完整建议 |
| 未经采纳/审批 | 使正式课程生效 | 拒绝，正式课程不变 |
| 驳回后修改 | 重提或放弃 | 分别待审批或已放弃 |
| 课程关联迁移失败 | 执行标签合并 | 合并可重试失败，源标签不停用 |
| 数据服务最终提交失败 | 重试同一mergeId | 课程步骤不重复，最终只提交一次 |
| 任一审计分片失败 | 查询/导出 | 显式失败，不返回空成功 |

### 5.4 AC → 测试策略逐一映射

| AC | 验证层级与完成判据 |
|---|---|
| AC-01 | 网关/用户API + E2E：五角色仅允许授权功能 |
| AC-02 | 网关 + 前端：无令牌/错误凭证401，无业务数据 |
| AC-03 | 业务API + Mapper：按城市归属范围（本校/长三角清单）过滤、公开统计仅聚合、越权403 |
| AC-04 | 数据/课程API：管理员人工确认导入和审批课程更新均403 |
| AC-05 | 数据服务分片/API + 队列测试：默认3GB可配置上限、.xlsx/UTF-8 CSV、任务可见，解析后暂存并进入待处理且返回确认数据 |
| AC-06 | 数据服务文件/API：损坏、非.xlsx/非UTF-8 CSV、超过配置上限均明确失败，无伪成功空导入 |
| AC-07 | 数据Service + AI契约：缓存优先、AI不全转人工、枚举完整 |
| AC-08 | 表格组件 + Mapper：三字段清洗键、含历史比对、先出现者有效、保留、排除 |
| AC-09 | 数据API + E2E：人工确认后全部AI成功即自动发布并完成，无需二次确认，正式查询反映有效数据 |
| AC-10 | 数据Service + AI契约：失败保留诊断/成果，可独立重试 |
| AC-11 | 数据Mapper + 导出：筛选排除重复，docx/pdf与查询一致，含固定四章节 |
| AC-12 | 表格组件 + API：总量、同比、环比正确 |
| AC-13 | 数据API + 课程契约：去重、新增、课程未覆盖和月柱与基准一致 |
| AC-14 | 表格组件 + API：全部岗位分母、进度和PP正确 |
| AC-15 | 数据API + 审计：企业去重、季度新增、空清单和维护审计 |
| AC-16 | 数据Mapper + API：3/12月趋势，缺失时间排除趋势 |
| AC-17 | 表格组件：归一化、权重、负值、零最大值、无薪资 |
| AC-18 | 数据API + 用户服务契约：城市、本地、极差及未配置提示 |
| AC-19 | 表格组件 + API：仅软件三类进入分母 |
| AC-20 | 数据Mapper + API：精确分组、降序、同比，无别名/紧缺字段 |
| AC-21 | 表格组件 + API：软件占比排除重复，零分母不可计算 |
| AC-22 | 表格组件 + 前端：零基期暂无对比且趋势保留 |
| AC-23 | 数据Service + Mapper：原始标签生效且保留，全部AI成功前不自动发布 |
| AC-24 | API契约 + 前端：标记自动保存，无人工修正入口 |
| AC-25 | 数据Service + Mapper：映射生效、原文保留、五分类，无默认标签 |
| AC-26 | AI契约 + 数据Service：四岗位族及两标记，失败不默认其他 |
| AC-27 | 课程API + Mapper + 审批契约：教师全校维护、课程层次、单一名称、必填校验、审批后生效 |
| AC-28 | 课程API + 前端：知识点与标签不同对象，关联可追溯 |
| AC-30 | 课程Service + 数据/AI契约：范围建议（专业方向/课程内容/知识技能点三类，每次 10~14 条），失败/不足显式 |
| AC-31 | 课程API：逐项依据、影响、进度和采纳/不采纳决定完整 |
| AC-32 | 课程状态/API：未采纳/审批不改变正式课程 |
| AC-33 | 课程状态/API + Mapper：驳回不变，可重提/放弃 |
| AC-34 | 课程API + 前端：待更新/新增标记正确，无已更新标记 |
| AC-35 | 数据Service + 课程契约：岗位未覆盖标签形成缺口和依据 |
| AC-36 | 数据API + Service：未人工确认、分析中或任一失败均不能发布，首页不变 |
| AC-37 | 用户/数据/课程审计分片 + 汇总API：登录与关键操作可检索 |
| AC-38 | 各服务API：审计员写端点403，授权查询成功 |
| AC-39 | 用户服务导出：xlsx范围、字段、条件、时间一致，分片失败无成功文件 |
| AC-40 | 固定Clock + 数据存储/并发测试：以 pendingAt 起算2小时，删除任务/文件/暂存记录；排队、上传、解析和其他状态及确认竞争不误删除 |
| AC-41 | 表格组件 + 清理测试：人工确认触发校验，非法/缺失组合及90天边界正确 |
| AC-42 | 数据API + 前端：未结束保持分析中、失败主任务转为失败，均不发布且两任务状态独立 |
| AC-43 | 数据API + E2E：人工确认且全部AI成功自动发布后，质量面板字段、计数、比率、分页完整 |
| AC-44 | AI故障 + 前端：预映射失败有诊断，可人工全量映射 |
| AC-45 | 数据Service + 并发/API：部分成功重试不重复创建/发布 |
| AC-46 | 数据/课程契约 + 本地事务：迁移、停用、原文、审计及失败重试正确 |
| AC-47 | 上传API + 前端契约：中断后查询已接收分片，仅续传/重试缺失或失败分片，分片幂等 |
| AC-48 | 可配置阈值 + 解析集成测试：超过默认500MB阈值触发切割与分批读取/解析/入库，状态可见且确认数据完整 |
| AC-49 | 数据Service + 并发/恢复测试：队列按序执行，活跃解析数始终为1，其余排队中，执行权正确释放 |
| AC-50 | 固定Clock + 数据API/前端：长运行不自动超时失败，主/子任务状态持续可见，最终按实际结果更新 |

### 5.5 追踪闭环

- `tasks.md` 每项列出 `REQ/AC/INV → 服务与MVC层 → 先写测试 → 实现 → 契约/E2E验证`。
- 公共 API 契约由所属服务测试固定，前端使用相同样例；内部 API 由提供方与调用方契约共同验证。
- Done 条件：Red 证据、Green 结果、必要重构后回归、unhappy path、权限/事务/下游失败验证和文档同步全部完成。
- B 项未裁决的相关测试不得以技术假设代替业务验收。

---

## 6. 实施路径与风险限制

### 6.1 实施前置裁决

- M2 判重按已裁决口径（三字段键、含历史比对、先出现者有效）实现；技能热度按已裁决 B-02 口径（代表值=上下限均值、比较集合=该技能外全部岗位）实现。
- B-04 已裁决（教师维护全校课程且全部走审批；数据范围按城市归属；数据分析员授权范围为职责数据层全量）；B-05 报告模板已裁决（仅文档导出、三指标卡、内容=历史导入汇总，去掉实践项目成果），无遗留阻塞。
- 若裁决改变已有业务事实，先修订并评审 spec，再更新 plan 和测试。

### 6.2 端到端里程碑

| 里程碑 | 可运行、可测试的纵向范围 | 核心验收出口 |
|---|---|---|
| M1 Java 8 微服务基座与身份权限 | 网关路由/令牌校验（直读 Redis） → 用户服务登录/角色 → 用户与城市管理、模型用量查看 → 本地审计；四服务以Java 8启动 | AC-01～04、AC-51、AC-37/38已明确部分；兼容性与网关失败测试 |
| M2 数据导入、AI能力与自动发布 | 分片会话/断点续传 → 串行解析队列与大文件分批处理 → 人工确认/校验/判重 → AI异步能力 → 全部成功自动发布/失败重试 → 质量面板 | AC-05～10、AC-23～26、AC-36、AC-40～45、AC-47～50；B-01已裁决 |
| M3 正式分析、看板与报告 | 数据服务四卡/六板块 → 课程服务覆盖快照 → 岗位明细/目标企业/报告 | AC-11～22、AC-35、AC-43；10万/20并发初验；B-02已裁决 |
| M4 标签治理与跨服务合并 | 标准标签 → 课程/模块/知识点 → 课程匹配 → 幂等标签合并 | AC-27、AC-28、AC-35、AC-46；B-04已裁决 |
| M5 专业调整与课程审批闭环 | 课程服务读取数据快照 → AI服务生成 → 专业负责人采纳即生效/不采纳；教师更新建议提交 → 审批/驳回 | AC-30～34；跨服务失败与并发审批测试 |
| M6 审计汇总、备份恢复与全链路验收 | 审计分片汇总/xlsx → 调度清理 → 协调备份恢复 → 性能与浏览器回归 | AC-37～39及全部NFR；跨服务E2E和恢复演练 |

- 每个里程碑均包含前端最小页面、所属服务 MVC、数据库迁移、权限、错误态和先写测试。
- AI 测试替身仅用于确定性测试；生产联调必须验证真实模型超时、限流、非法响应和诊断。

### 6.3 技术限制与假设失效影响

| 项 | 限制或失效影响 |
|---|---|
| Java 8 / Boot 2.7 | 已停止常规开源维护，安全补丁和旧依赖是持续风险；不得无评审升级到 Boot 3，因为那会要求 Java 17 |
| Nacos 注册中心与配置中心 | 引入注册中心与 AI 提示词配置可用性依赖；Nacos 不可用时服务启动/调用显式失败，不得回退隐式直连；AI 提示词键缺失同样启动失败（用户裁决 2026-12-07）；服务发现、网关路由与提示词配置变更须重新评审网关、Client 与提示词契约 |
| Redis 依赖 | 令牌、缓存与分布式锁依赖 Redis：不可用时登录/令牌校验显式拒绝、映射缓存回退 AI、查询缓存回源数据库、锁不可得任务显式保持排队；不得匿名放行或静默降级 |
| 独立 schema | 禁止跨库Join，报表与课程匹配须通过API组合；不得为图方便重新共享数据库账号和表 |
| 本地事务 | 标签合并存在显式中间态；若业务要求全程强一致，须先修订方案并评估分布式锁/事务代价 |
| 本地文件存储 | 数据与课程文件必须纳入协调备份；默认3GB上传和分片合并要求显式磁盘容量规划，改对象存储需更新恢复和授权下载方案 |
| AI 无业务状态 | 调用方必须持久化任务/诊断；不得把 AI 服务日志当作唯一业务恢复依据 |
| 阻塞假设 | B-02裁决变化会影响数据服务计算器，判重口径若再调整会影响数据服务SQL；均须先修订 spec 并同步更新测试与文档 |

### 6.4 明确不引入的复杂设计

- 在指定五部分之外，不再拆分审计、报表、标签、调度等微服务。
- 不引入 Kubernetes、服务网格、Eureka、RabbitMQ/Kafka、2PC/XA、Seata、CQRS、Event Sourcing、BFF、微前端（服务注册发现用 Nacos，配置中心仅承载 AI 提示词、不作其他配置外置，用户裁决 2026-12-07；缓存/令牌/锁仅用 Redis，用户裁决 2026-11-26）。
- 不引入可配置 RBAC 编辑器、多租户平台、通用工作流/规则引擎、企业/岗位别名库、标签人工审核流、新兴技能预警。
- 不使用 DDD 专用分层替代用户指定的传统 MVC；仅用纯业务组件保证规则可测试。
- 不落库、不缓存模型用量（ModelUsage）：实时透传大模型平台套餐余量，仅供系统管理员查看（用户裁决 2026-11-26）。
- 不建立通用低代码报表平台；只实现固定模板 Word/PDF 和审计 xlsx。

### 6.5 交付风险与熔断条件

- 若实现需要改变判重范围、统计分母、发布门槛、审批链路或角色范围，停止该部分并提交《熔断报告》。
- 若网关身份头可被外部伪造、业务服务绕过权限或审计员可写，视为重大安全风险，停止交付。
- 若跨服务标签合并失败后源标签被提前停用或重复迁移，视为数据一致性风险，停止交付并修复幂等编排。
- 若 AI 失败导致原始记录、映射或课程成果回滚，视为可靠性缺陷，停止交付并修复事务边界。
- 若普通查询在10万数据/20并发下超过3秒，优先检查网关耗时、执行计划、索引、SQL聚合与缓存命中情况；缓存仅按既定失效规则使用，不得以扩大缓存范围或延长 TTL 掩盖慢 SQL。
- 若恢复演练不能证明 RPO/RTO 与跨服务引用一致性，或导出失败仍提示成功，该里程碑不得判 Done。
