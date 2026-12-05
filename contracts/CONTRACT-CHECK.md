# 契约核对记录（T406 前后端联调契约补强）

> **地位：** T406 交付物。逐批登记联调缺口的核对与修复证据。
> **事实来源优先级：** constitution.md > AGENTS.md > spec.md > plan.md > tasks.md > 既有代码；
> `contracts/*.sample.json` 是前端唯一事实来源。文档与代码不一致时按文档修代码（用户裁决 2026-12-05）。

---

## 第 1 批（2026-12-05，缺口 ③②④⑥⑧）

### ③ 路由前缀不一致（经网关 404，联调硬阻断）

| 项 | 内容 |
| --- | --- |
| 事实来源 | plan.md §3.2 路由矩阵（公开路径 `/api/auth/**`、`/api/admin/**`、`/api/imports/**`、`/api/curricula/**`、`/api/model-usage`，原文均无 v1）；plan.md §3.3「统一经网关 `/api`」；plan.md §3.7「`.env` 使用 `/api`」；前端 `frontend/src/services/httpClient.ts`（baseURL `/api`）+ `authClient.ts`（`path: 'auth/login'`）→ 外部实际请求 `/api/auth/login` |
| 缺口 | 网关 `StripPrefix=1` 把 `/api/auth/login` 转发成 `/auth/login`，而服务 Controller 实际映射为 `/api/v1/auth/login`，前缀对不上 → 经网关 404（ai-service `/api/model-usage` 同样被错剥成 `/model-usage`） |
| 修复方式 | **网关侧**（按"优先网关侧、最小改动"）：user/data/course 四组路由 filters 改为 `StripPrefix=1` + `PrefixPath=/api/v1`，使外部 `/api/<资源名>`（矩阵原文）落到服务 Controller 映射 `/api/v1/<资源名>`；ai-service `/api/model-usage` 路由原文无 v1、Controller 映射即 `/api/model-usage`，去掉剥离原样转发。服务 Controller 与前端零改动 |
| 涉及文件 | `gateway/src/main/resources/application.yml`；`gateway/src/test/java/com/jLu/GatewayRouteTest.java`（断言由"每路由含 StripPrefix=1"改为按 filters 重放路径变换、逐条断言转发路径=服务 Controller 映射，18 条外部路径样例） |
| 验证证据 | gateway `mvn test` 28 用例 0 失败；红→绿证据：旧配置下断言失败"`/api/auth/login` 转发 `/auth/login`，期望 `/api/v1/auth/login`" |

**自裁（修法方向）：** 任务口径"使外部 `/api/v1/...` 原样到达服务"与文档口径冲突——plan §3.2/§3.3、§3.7 与前端 baseURL 的外部路径均为 `/api/<资源名>`（**无 v1**）。按"改动方向必须与文档一致"裁决：**外部路径保持路由矩阵原文（无 v1）**，由网关重写对齐服务侧 `/api/v1/<资源名>`。若采用"外部 /api/v1"口径，则 plan §3.2 矩阵、§3.3 路由骨架与前端 baseURL 都要改，超出本批"前端不受影响"约束。

### ② ID String 序列化

| 项 | 内容 |
| --- | --- |
| 事实来源 | plan.md §3.5 DTO 契约（`id: string` 等）+ §3.7 类型契约「TypeScript 类型与公共 DTO 一致」；前端 `authClient.ts` `LoginResult`（`userId: string`、`expiresAt: string`）、`adminClient.ts` `UserView`（`id: string`） |
| 缺口 | 登录/注册响应 `userId` 为 Long；管理端用户列表行 `id` 为 Long、`created_at` 为 LocalDateTime（时间戳数字序列化） |
| 修复方式 | 登录、注册响应 `userId` → String；管理端用户列表行 `id` → String、`created_at` → ISO_LOCAL_DATE_TIME 字符串（`AdminUserService.listUsers`）。其它对外 DTO 核查：data/course/ai 各服务 DTO 早已是 String id / String 时间戳（ImportTaskView、CourseView、KnowledgePointView 等，与契约样例一致），无需改动 |
| 涉及文件 | `user-service/.../service/AuthService.java`、`controller/AuthController.java`、`service/AdminUserService.java`；`AuthServiceTest`、`AuthControllerTest`、`AdminUserServiceTest`（新增 1 用例） |
| 验证证据 | user-service 全量 214 用例 0 失败（含 `login_validUser` 断言 `"42"`、新增 `listUsers_serializesIdAndTimestampAsString`） |

### ④ `/auth/me` 缺失

| 项 | 内容 |
| --- | --- |
| 事实来源 | plan.md §3.3 `GET /auth/me`（响应：用户、角色、授权功能；异常 401）；前端 `authClient.ts` `getCurrentUser()`（`CurrentUserView { userId: string, username, roles, functions }`，注释"调用 `GET /auth/me`"） |
| 缺口 | user-service 无 `/auth/me`，前端会话恢复404 |
| 修复方式 | 补 `GET /api/v1/auth/me`：`AuthService.currentUser(token)`（TokenStore 验证 → `SysUserMapper.findById` 取用户名；`functions` = RoleCode 固定权限矩阵并集，plan §3.3「授权功能」）；令牌缺失/失效/用户已不存在 → 显式 401（UnauthenticatedException）；未知角色 → 显式失败（IllegalStateException，权限矩阵不可动态扩展）。响应类型与登录响应一致（userId String、username、roles），另含 functions |
| 涉及文件 | `controller/AuthController.java`、`service/AuthService.java`、`mapper/SysUserMapper.java`（+findById）；`AuthControllerTest`（+3 用例）、`AuthServiceTest`（+5 用例） |
| 验证证据 | user-service 全量 214 用例 0 失败；响应形状与前端 `CurrentUserView` 逐字段一致 |

### ⑥ 审计字段命名不一致

| 项 | 内容 |
| --- | --- |
| 事实来源 | `contracts/internal-audit-logs.sample.json`（snake_case 8 字段：id/user_id/username/action/target_type/target_id/detail/created_at；用户服务消费同形）；前端 `auditClient.ts` `AuditLogView`（同 8 字段，注释"类型契约唯一事实来源：contracts/internal-audit-logs.sample.json（与用户服务消费同形）"） |
| 缺口 | `/audit/logs` items 为 camelCase 且含样例外字段 `audit_type`/`source` |
| 修复方式（选项 A：契约样例为准，未拆双视图） | `/audit/logs` items 与样例**严格同形**：snake_case 键 passthrough，删除样例外字段 `audit_type`、`source` 及 camelCase 改名；导出列（`AuditExporter.COLUMNS`）同步为同 8 键，保持"导出与查询范围一致"。**未拆双视图**：前端已声明公共视图与内部消费同形，另立 `audit-log-view.sample.json` 反而制造两处形状并存 |
| 涉及文件 | `service/AuditService.java`（viewOf 同形化、排序键 createdAt→created_at、collectShard 去 source 参数并清理孤儿常量）、`service/support/AuditExporter.java`；`AuditServiceTest`（新增同形断言直接比对样例键集；`source` 断言随字段下线删除，替换为更强的键集=样例断言） |
| 验证证据 | user-service 全量 214 用例 0 失败（新增 `auditView_shouldMatchContractSampleShape` 读取样例逐键比对）；`contracts/*.sample.json` 零改动 |

**自裁（ID 形态）：** 审计视图 `id/user_id/target_id` 按样例保留**数字**（样例 `"id": 1` 等）。前端已显式声明"契约样例 ID 为数字，按 plan.md#3.7 归一为 String"（`AuditLogRow: string | number` 边界归一），改样例会波及 data/course `/internal/audit/logs` 同形契约与同形断言。若需审计 ID 全链路 String，属**契约变更**，建议单列任务裁决（见遗留 2）。

### ⑧ 错误体不统一

| 项 | 内容 |
| --- | --- |
| 事实来源 | `contracts/api-error.sample.json`（code/message/requestId/service/details）；plan.md §3.5 `ApiError` DTO、§3.6 状态码与稳定错误码清单；前端 `types/api.ts` `ApiError.fromResponse`（仅接受契约键，`{error:msg}` 被拒 → "请求失败：HTTP n"，即"无效标签 ID 等文案不可见"症状） |
| 缺口 | 约 30 个控制器局部返回 `{error: message}`、AuthFilter 401 同病，非 ApiError 契约体 |
| 修复方式 | 每服务新增 `com.jLu.exception.ApiErrors`（与既有网关 `com.jLu.filter.ApiErrors` 同构：`code`=plan §3.6 稳定码按状态映射、`message`、`requestId` 与 GlobalExceptionHandler 同规则、`service`=服务标识；details 空省略，与 `@JsonInclude(NON_EMPTY)` 一致）。所有局部 `{error:msg}` 体改为契约体投影（含 `/internal/**` 内部端点，统一避免两处不一致并存；其消费方仅按 HTTP 状态处理，无 body 键解析，安全）；AuthFilter 401、user-service 登出 400 空体同步为契约体。**状态码逐一保持原值不漂移**（400/401/403/404/409/422/500/503 均未改），GlobalExceptionHandler 既有映射未动 |
| 涉及文件 | 新增 `user-service`/`data-service`/`course-service`/`ai-service` 各 `exception/ApiErrors.java`；修改 user-service 5 控制器+AuthFilter、data-service 21 控制器、course-service 7 控制器、ai-service 1 控制器；受影响测试 16 个文件（`error` 键断言 → 契约 `message`/键集断言，无测试删除） |
| 验证证据 | 四模块全量 0 失败（数据见下）；`ModelUsageControllerTest` 负向断言改为"错误响应只含 ApiError 契约字段"（含 code/message/requestId/service） |

---

## 测试证据汇总（2026-12-05，串行运行）

| 模块 | 基线 | 本批后 | 结果 |
| --- | --- | --- | --- |
| gateway | 28 | 28 | 0 失败（GatewayRouteTest 断言随口径重写） |
| user-service | 204 | **214**（+10 新用例） | 0 失败 |
| data-service | 569 | 569 | 0 失败（断言更新不减覆盖） |
| course-service | 195 | 195 | 0 失败 |
| ai-service | 158 | 158 | 0 失败 |

契约样例 `contracts/*.sample.json` **零改动**（无契约变更）。前端未改动（其声明契约被后端对齐，方向一致）。

## 遗留登记（待后续批次裁决）

1. plan.md §3.7 无"ID/时间戳 String 序列化"字面条款（口径散见于 §3.5 DTO `id: string` 与 §3.7"类型契约"行；前端注释统一引 §3.7）。建议在 §3.7 补一行明文，避免再次争议。
2. 审计视图 ID 数字形态（⑥ 自裁）：如需全链路 String，须同步改 `internal-audit-logs.sample.json` 与 data/course `/internal/audit/logs` 产出及同形断言，属契约变更，单列任务。
3. plan.md §3.3 `/auth/logout` 异常状态码为 401，现实行为 400（缺失/非法 Bearer 头）——既有行为，不属本批 5 项且 ⑧ 要求状态码不漂移，未动；建议裁决是否改 401（改则属状态码语义变更）。
4. `AuthService.jsonOf` 审计 detail 序列化兜底 `{"error":"detail serialization failed"}` 是记录 detail 内嵌 JSON 的本地兜底，非 API 错误体，未纳入 ⑧；其"吞错换文案"倾向与失败显式原则相悖，建议后续处理。
5. 缺口 ①（role 词汇映射）、⑤（分片客户端带快照 fallback）、⑦（AdminUserController 缺 POST/PUT、region-cities 形状、UserView roles/version）属后续批次，本批未触碰。
   **→ 已闭环（2026-12-05 第 2 批）：①⑤⑦ 见下；"分片客户端带快照 fallback"经复核不成立（T406 起点数据：前端 httpClient 每次按整文件对服务端重传校验，无本地快照可断言，不属后端缺口）。**

---

## 第 2 批（2026-12-05，缺口 ①⑤⑦，用户裁决"按文档为准全修"）

### ⑤ 人工确认端点交互模型不一致（记录级 confirm/* 与 plan.md#3.3 POST /imports/{id}/confirmation 冲突）

| 项 | 内容 |
| --- | --- |
| 事实来源 | plan.md §3.3 `POST /imports/{id}/confirmation`（原文："数据分析员确认或修正映射，同步校验判重并转为已处理，随后自动启动分析"；请求=映射项、版本；响应=已处理状态；分析任务由系统后续启动；400、403、404、409、422）；plan.md §2.3 状态机"待处理→失败：必填字段无法映射且用户放弃"；spec.md REQ-05（人工确认=确认或修正映射后提交，确认动作内同步校验判重）、REQ-07（公司、岗位必填）、AC-41/AC-43、INV-10（重复/废弃/正式为系统自动归类，不存在人工记录级归类动作）；tasks.md T071 备注"controller 三端点与 plan.md#3.3 POST /imports/{id}/confirmation 交互模型一致性"=本缺口登记；前端 `frontend/src/services/importClient.ts`（ConfirmImportInput{mappings, version}→ConfirmImportResult{importStatus}，路径 imports/{id}/confirmation）已按 plan 实现 |
| 缺口 | 旧 `POST /api/v1/import/tasks/{taskId}/confirm/{formal\|duplicates\|discarded}`（记录级 recordId/ids）实现了一个 spec 不存在的业务动作（人工记录级归类），且 confirmAsFormal 含 TODO 烂代码；与 plan §3.3 端点、前端契约均不一致 |
| 方向判定（自裁：任务选项 1） | 同一业务动作=「映射确认」（spec SCN-02 步骤 3"确认或修正映射后提交"）；重复/废弃/正式均为系统自动（REQ-06/AC-41/INV-10）。故按 plan §3.3 重构端点，删除记录级三端点 |
| 修复方式 | 重写 `ImportConfirmationController`=`POST /api/v1/imports/{id}/confirmation`（请求 `ImportConfirmationRequest{mappings, version}`——version 沿 T074/T098 先例接受不强校验；响应 `{"importStatus":"PROCESSED"}`，确认成功后 `AiTaggingOrchestrationService.startAnalysis` 即 plan"随后自动启动分析"）；服务层新增四参端点包装（表头=预映射落库顺序回读 `ImportFieldMappingMapper ORDER BY id`；映射缓存版本内部解析=当前 entry.version 或 null，防"同格式二次确认 SETNX 冲突"假失败）；角色门仅 DATA_ANALYST（401/403，2026-12-01 裁决）；错误矩阵 400/401/403/404/409/422 |
| 自裁（必填放弃 422） | REQ-07"公司、岗位必填"+plan §2.3"待处理→失败"落定为：最终映射缺 company_name/position_name → 任务转失败并**随事务正常提交**后按结果报 422（不抛异常以免回滚 markFailed；FOR UPDATE 锁内无并发覆写）。备选"422+任务留 PENDING 可重交"未选：plan §2.3 明确状态边为待处理→失败 |
| 自裁（校验异常口径） | "映射项重复来源/表外来源/与文件表头不一致/系统字段词表外/系统字段重复映射"改抛 IllegalArgumentException→400（矩阵 400 明细口径；staging 路径诊断文案不变） |
| 涉及文件 | data-service：`controller/ImportConfirmationController.java`（重写）、`dto/ImportConfirmationRequest.java`（新增）、`service/ImportConfirmationService.java`（四参包装+ConfirmationOutcome+必填放弃检查；删孤儿 confirmAsFormal/markBatchDuplicate/markBatchDiscarded）、`service/FieldMappingService.java`（+resolveSourceHeaders/currentCacheVersion）、`service/support/ImportRecordProjector.java`（2 处校验异常→IAE）、`mapper/RawRecruitmentRecordMapper.java`（删孤儿 markAsFormal/markBatchAsDuplicate/markBatchAsDiscarded）、`mapper/ImportTaskMapper.java`（删孤儿 updateStatusAfterHumanConfirm）；测试 `ImportConfirmationControllerTest.java`（重写 9 用例：happy+时序/400×2/401/403/404/409×2/422+ApiError 键集）、`ImportConfirmationServiceTest.java`（+2：必填放弃转失败、端点包装缓存版本解析） |
| 验证证据 | 红（旧契约断言失败"confirmAsFormal 未定义"/新契约编译不过）→绿：ImportConfirmationControllerTest 9/9、ImportConfirmationServiceTest 25/25；data-service 全量 **570 用例 0 失败**（569 基线 −10 旧控制器 +9 新控制器 +2 服务新增） |

### ① 角色词表与权限矩阵漂移（RoleCode ≠ plan.md#3.5 Role 词表）

| 项 | 内容 |
| --- | --- |
| 事实来源 | plan.md §3.5 `type Role = "SYSTEM_ADMIN" \| "AUDITOR" \| "TEACHER" \| "DATA_ANALYST" \| "PROGRAM_DIRECTOR"`；spec.md#用户与角色 职责表+数据范围表；前端 authClient/adminClient/权限 guard 已用五词表（adminClient.test.ts 显式断言 `toRole('ADMIN')` 抛"词表外取值"） |
| 缺口 | `RoleCode`=ADMIN/USER/HEAD/AUDITOR/DATA_MAINTENANCE（旧词，含中文名"普通用户/数据维护员"）；权限矩阵锚定旧职责（TEACHER 类含 DATA_IMPORT_UPLOAD、系统管理员类含业务权限），与 spec 职责表不符 |
| 修复方式 | RoleCode 五常量=plan §3.5 逐字：ADMIN→SYSTEM_ADMIN（系统管理员）、USER→TEACHER（教师，排除法+职责）、HEAD→PROGRAM_DIRECTOR（专业负责人）、DATA_MAINTENANCE→DATA_ANALYST（数据分析员）、AUDITOR→AUDITOR；权限矩阵按 spec#用户与角色 逐角色重锚（SYSTEM_ADMIN=用户与角色/参数+城市配置/调度/备份/模型用量，不含任何业务审批（INV-16）；TEACHER=技能趋势查询+课程体系维护+提交课程更新建议，无导入；DATA_ANALYST=导入/映射/质量管理/人工确认/标签合并/目标企业/报告；PROGRAM_DIRECTOR=全校数据+采纳/不采纳+课程更新审批；AUDITOR=AUDIT_VIEW 只读+导出（INV-15））；DataScopePolicy 角色→数据范围同步重锚；`db/migrations/user_db.sql` 与 `db-design.md` 注释 MAJOR_OWNER→PROGRAM_DIRECTOR（术语逐字=PROGRAM_DIRECTOR），并补五类固定角色种子（REQ-01 五类固定角色，data_scope_code 按 spec 数据范围词表）；sys_user DDL+version 列（见 ⑦） |
| 自裁（词表映射） | 旧"DATA_MAINTENANCE（导入+标签合并）"→DATA_ANALYST、旧"HEAD（专业负责人）"→PROGRAM_DIRECTOR 按职责归位；新增权限码 SYS_USER_MANAGE/SYS_CONFIG_MANAGE/SYS_JOB_MANAGE/SYS_BACKUP_MANAGE/COURSE_UPDATE_SUBMIT/TARGET_ENTERPRISE_MANAGE 以表达 spec 职责（spec 无权限码词表，码名直译职责） |
| 涉及文件 | user-service：`entity/RoleCode.java`（重写）、`entity/PermissionCode.java`（+6 码）、`service/support/DataScopePolicy.java`、`controller/AdminJobBackupController.java`/`AdminConfigController.java`（角色门常量）；`db/migrations/user_db.sql`、`db-design.md`；测试 `RolePermissionEnumTest`（6→9，矩阵逐角色 containsExactlyInAnyOrder 断言）、`DataScopePolicyTest`、`AuthServiceTest`（functions 断言随矩阵更新）、`AuthControllerTest`、`AdminConfigControllerTest`、`AdminJobBackupControllerTest`、`AuditControllerTest`、`TokenStoreTest` |
| 验证证据 | 红（`RoleCode.SYSTEM_ADMIN 找不到符号`编译失败）→绿：user-service 全量 **237 用例 0 失败**（214 基线 +23，无删测试）；全仓 grep 旧词零残留（data/course/ai/gateway/frontend 本就使用 spec 五角色 X-User-Roles，改后逐字一致） |

### ⑦ 管理端契约缺口（AdminUser 缺 POST/PUT、UserView 缺 roles/version、region-cities 形状不一）

| 项 | 内容 |
| --- | --- |
| 事实来源 | plan.md §3.3 `POST /admin/users`（新建用户，400/401/403/409）、`PUT /admin/users/{id}`（修改用户及固定角色分配：用户资料、角色、版本→用户详情，400/403/404/409）、`GET/PUT /admin/configs/{key}`（参数值、版本→参数详情，400/403/404/409）；plan.md §3.4 region-cities 内部契约 `{key, configured, value, version}`（value=城市名数组；configured=false=未显式维护，value 仍为 REQ-02 默认清单）；前端 `adminClient.ts` UserSaveRequest{username,roles}、UserUpdateRequest{username,roles,version}、UserView{id,username,roles,version}、SystemConfigView{key,configured,value: string\|string[],version}、SystemConfigUpdateRequest{value,version} |
| 缺口 | AdminUserController 仅 GET 列表+PATCH status（POST/PUT 缺失，T052/T053 声称完成但代码漂移）；列表/详情缺 roles、version（前端更新用户要回传 row.version）；region-cities 管理端用 `{key, cities, version}`（请求字段 cities），与内部契约/前端 SystemConfigView 形状不一 |
| 修复方式 | AdminUserController 补 `POST /admin/users`、`PUT /admin/users/{id}`（角色门仅 SYSTEM_ADMIN：未登录 401、越权 403；400=参数校验；409=用户名重复/版本冲突；404=用户不存在；响应=用户详情，列表行同步补 roles+version，ID/时间戳 String 形态保持 T406-②）；AdminUserService.createUser/updateUser（角色分配仅限五类词表、整体替换、版本 CAS 防覆盖、审计 USER_CREATE/USER_UPDATE）；SysUserMapper（findById/findPage +version、+updateUserVersioned CAS）、SysRoleMapper（+findRoleIdByCode/deleteUserRoles/insertUserRole）；sys_user DDL +version 列（db-design.md 同步补行）；region-cities 管理端 GET/PUT 形状统一 `{key, configured, value, version}`（与内部契约及前端同形），PUT 请求字段 cities→value（plan"参数值"），删除孤儿 regionCitiesView/effectiveCityNames |
| 自裁（口令供给，需决策） | plan §3.3 请求=用户资料、无口令字段，plan §1.5"账号由管理员维护、无注册/找回密码"未定义口令供给，而 password_hash NOT NULL：现以随机口令哈希占位（满足 NOT NULL 且不赋可用凭据，不发明业务规则）。**口令供给待人类裁决（见遗留 6）** |
| 自裁（角色门范围） | 矩阵 401/403 随 `GET/POST /admin/users` 行；GET 为既有行为、非缺口列表项，按外科手术未顺手加门（PATCH /{id}/status 不在 plan §3.3 矩阵，同保留遗留 7） |
| 契约样例 | admin 端点在 contracts/ 无 *.sample.json（前端 TS 类型即声明契约）；未新建样例文件，形状已与 plan §3.3/§3.4、internal-configs-region-cities.sample.json、adminClient.ts 逐键核对一致 |
| 涉及文件 | user-service：`controller/AdminUserController.java`、`service/AdminUserService.java`、`mapper/SysUserMapper.java`、`mapper/SysRoleMapper.java`、`service/SystemConfigService.java`、`controller/AdminConfigController.java`；`db/migrations/user_db.sql`、`db-design.md`；测试 `AdminUserControllerTest`（8→20，+12 覆盖 POST/PUT 全矩阵+ApiError 键集）、`AdminUserServiceTest`（1→8，+7：词表校验/409/404/CAS/角色替换/roles+version）、`AdminConfigControllerTest`（region-cities 形状/请求字段更新）、`SystemConfigServiceTest`（参数详情形态断言） |
| 验证证据 | 红（编译失败"singleErr 无法转 ResponseEntity"等）→绿：user-service 全量 **237 用例 0 失败**；前端 AdminView.test.ts 的 createUser/updateUser/updateSystemConfig 消费形状与实现逐字段一致（前端零改动） |

---

## 测试证据汇总（2026-12-05 第 2 批后，串行回归 user→data→course→ai→gateway）

| 模块 | 基线 | 本批后 | 结果 |
| --- | --- | --- | --- |
| user-service | 214 | **237**（+23：⑦ +19、① +4，无删测试） | 0 失败 0 错误 |
| data-service | 569 | **570**（⑤：−10 旧控制器 +9 新契约 +2 服务） | 0 失败 0 错误 |
| course-service | 195 | 195 | 0 失败 0 错误 |
| ai-service | 158 | 158 | 0 失败 0 错误 |
| gateway | 28 | 28 | 0 失败 0 错误 |

契约样例 `contracts/*.sample.json` 零改动（无契约变更）。前端零改动（其声明契约被后端对齐，方向一致）。

## 遗留登记（第 2 批，待后续批次裁决）

6. **新建用户口令供给无文档依据（需决策）**：plan §3.3 POST /admin/users 请求=用户资料（无口令字段，前端亦无）、plan §1.5 无找回密码，而 password_hash NOT NULL → 现以随机口令哈希占位，新建账号暂不可口令登录。选项 A：请求增加初始口令字段（需改前端建号表单，属契约变更）；选项 B：建号后走独立口令设置流程（需新任务定义，涉 plan §1.5 边界）。
7. `PATCH /admin/users/{id}/status` 不在 plan §3.3 路由矩阵（既有漂移端点），本批保留未动；建议裁决纳入矩阵或下线。
8. tasks.md 历史行（旧任务记录）仍含 DATA_MAINTENANCE/MAJOR_OWNER 旧词，属历史执行记录未改写；如需词表归一建议仅加作废注记。
9. ⑤ 端点 401 未列入 plan §3.3 confirmation 行状态码（矩阵为 400、403、404、409、422），实现保留 401（未登录显式失败，沿 2026-12-01 角色门裁决与 ImportQueryController 先例）；如需矩阵逐字一致属状态码语义变更，单列裁决。
