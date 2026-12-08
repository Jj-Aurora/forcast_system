# 原型交付清单（prototype-manifest.md）

> **地位：** 人才智库系统前端原型（PD-01~PD-10）的最终交接记录，随原型代码一并交付。
> **上游依据：** [prototype-plan.md](./prototype-plan.md)（READY，PD-01~PD-10 全 Approved）、[prototype-brief.md](./prototype-brief.md)（READY，18 SCR / 14 FLOW / 28 STATE）。
> **生成时间：** 2026-12-07（Asia/Shanghai）。
> **交付状态：** DONE_WITH_CONCERNS（见 §10 未实现项与限制）。

---

## 1. 交付概览

| 项目 | 内容 |
| --- | --- |
| 交付物 | Vue 3 单页原型（`frontend/`），Mock 数据层驱动，全虚构演示数据 |
| 执行计划 | prototype-plan.md PD-01~PD-10（全 Approved 后实施） |
| 覆盖范围 | 18 SCR / 14 FLOW / 28 STATE（浏览器验证覆盖 19 项 VP-01~19） |
| 演示入口 | `npm run dev` → http://localhost:5173（登录页为入口） |
| 构建验证 | `npm run build`（vue-tsc + vite）exit 0 |
| 演示账号 | superadmin / admin / auditor / teacher / analyst / director，密码均 `demo123`（DD-01 虚构；superadmin 为 2026-12-07 增补，见 §13） |

## 2. PD-01~PD-10 应用记录

| PD | 主题 | 应用结果 |
| --- | --- | --- |
| PD-01 | 工程基线与路由骨架 | 保留既有 Vue 3.5 / Vite 6 / vue-router 4.5 / Pinia 3 / echarts 6 工程，路由与角色守卫落地 |
| PD-02 | 登录与角色导航 | LoginView + App.vue 导航；5 角色各自功能入口与授权拒绝提示（?denied= 路径） |
| PD-03 | 导入域（FLOW-02~05） | ImportUploadView（分片上传/断点续传/超限/坏格式/大文件/超时清理/重试）+ ImportConfirmView（映射三步向导） |
| PD-04 | 可访问性与响应式基线 | lang=zh-CN、skip-link、单 h1、H1>H2>H3 层级、main landmark、aria-label 导航、role=alert/status 错误与状态反馈 |
| PD-05 | Mock 数据层 | `src/mocks/`：window.fetch 整体替换（enableMockApi），路由无 /api 前缀，未命中返回 MOCK_ROUTE_NOT_FOUND 500 |
| PD-06 | Mock 边界声明 | 文件上传/解析、AI 字段预映射、异步 AI 打标均为内存 Mock，全虚构，刷新即重置；页面显式标注「原型演示」「演示模拟」 |
| PD-07 | 分析与看板域 | SCR-06 状态与结果（打标子任务/质量指标/三态明细/分页）、看板钻取 → /analysis/course-matching |
| PD-08 | 课程/调整/审计域 | /curricula（teacher）、/adjustments（director）、/audit/logs（auditor，含导出与查询）、readonly 注记 |
| PD-09 | 运维与演示控制 | /admin（admin）：备份/恢复/模型用量；DemoFailureToggle 模拟失败开关（STATE-23 等） |
| PD-10 | 视觉布局指令 | 「页面图片模仿这样布局可以稍微不一样但大差不大」：20 张 BI 风格截图参照；App.vue + LoginView（左右双栏）先行，其余 13 视图分批委托对齐 |

## 3. 第六板块 [冲突] 裁决披露

- **冲突事实：** 既有第六板块（质量指标）与 prototype-brief.md 的板块划分存在归属冲突（质量指标口径既可挂板块六，也可挂 SCR-06 导入分析结果）。
- **裁决：** **保留 6 板块承载 REQ-27/AC-35**（六板块结构不删并、不改义）；**质量指标（有效率/重复率/废弃率/软件岗位导入占比/AI 打标成功率）落在 SCR-06（/imports/:id 结果页）** 展示。
- **理由：** 不改写上游权威文档的板块语义（spec.md > plan.md > tasks.md > 既有代码）；质量指标的业务归属是导入分析结果，页面承载与 spec 验收一致。
- **验证：** SCR-06 页面已验证 5 项质量指标展示（有效率 41.67% / 重复率 16.67% / 废弃率 41.67% / 软件岗位导入占比 40.00% / AI 打标成功率 100.00%），分母为零时 available=false 不伪造 0%（REQ-16）。

## 4. Mock 架构与清单

### 4.1 架构（PD-05/06）

- 入口：`frontend/src/mocks/mockApi.ts` → `enableMockApi()` 整体替换 `window.fetch`。
- 路由：`registerMockRoutes` 注册各域 handler；**路由 path 无 /api 前缀**（前端 client 经网关 /api 的约定在 Mock 层剥除后匹配）。
- 未命中路由：返回 500 `MOCK_ROUTE_NOT_FOUND`（显式失败，不静默）。
- 越权：handler 内 `requireRoles(req, [...])`，未授权返回显式拒绝（AC-02/AC-03）。
- 演示失败开关：`demoFailures`（mockApi.ts L104 类型 / L113 初值），页面经 `DemoFailureToggle.vue` 切换，标注「原型演示控制（模拟）…仅用于演示，不改变真实数据」。

### 4.2 demoFailures 清单

| key | 接线状态 | 演示内容 |
| --- | --- | --- |
| report-export | 已接线 | 分析报告导出失败（STATE-23） |
| audit-export | 已接线 | 审计报表导出失败 |
| audit-logs | 已接线 | 日志查询服务暂不可用 |
| model-usage | 已接线 | 模型用量查询失败显式 |
| backup | 已接线 | 手工备份整体 FAILED（备份号 1002） |
| restore | 已接线 | 逐服务恢复显式（data-service FAILED 校验和不匹配 / course-service NOT_RUN 前序失败） |
| **admin-config** | **未接线** | 类型与初值存在（mockApi.ts L104/L113），**无 handler 消费**（见 §10） |

### 4.3 演示数据集（DD-01~DD-10）

- DD-01 五角色演示账号（admin/auditor/teacher/analyst/director，密码 demo123，全虚构）。
- DD-02/03/04 导入域：种子任务 1001~1009（1009=FAILED，exceptionReason=AI 协同岗位打标失败（ai-service 调用超时））；字段映射全枚举（五匹配方式 EXACT/CACHE/DICTIONARY/AI_SEMANTIC/MANUAL + 三处理状态 PENDING_CONFIRMATION/CONFIRMED/UNMAPPED）；AI 预映射失败转人工全量映射样例；校验/判重样例 12 条（VALID 5 / DUPLICATE 2 / DISCARDED 5，缺失标记 2）。
- 上传约束：MAX_FILE_SIZE=3GB（AC-05/06）、CHUNK_SIZE=8MB、大文件阈值 500MB（AC-48）。
- 打标子任务五环节：SKILL_EXTRACTION / TAG_MAPPING / JOB_CLASSIFICATION / AI_COLLABORATION / ENTERPRISE_MARKING，主任务与子任务状态独立。

## 5. 演示账号与角色导航

| 账号 | 角色 | 登录落点 | 导航数 | 备注 |
| --- | --- | --- | --- | --- |
| superadmin | 超级管理员 | /dashboard | 全部 | 2026-12-07 增补；不受角色功能划分限制（spec.md#用户与角色），全部功能可访问可操作 |
| analyst | 数据分析师 | /imports | 7 | 导入/分析/看板等；/admin 越权 → ?denied= 提示 |
| teacher | 专业负责人 | /curricula | 6 | 课程建设 |
| director | 院系主任 | /adjustments | 6 | 专业调整建议 |
| auditor | 审计员 | /audit/logs | — | readonly-note；查询/日志/导出 anchors 完整 |
| admin | 系统管理员 | /admin | 2 | 备份/恢复/模型用量 |

- 越权提示原文：「访问被拒绝：当前角色无权访问「…」，已返回授权功能页。」（App.vue access-denied-notice）。
- 注销 → /login；skip-link「跳到主要内容」；demo-banner 顶部演示标识；reset-demo 重置入口。

## 6. 运行生命周期

| 阶段 | 事实 |
| --- | --- |
| 启动 | `npm run dev`（Vite 6.4.6，ready ~406ms，http://localhost:5173） |
| 中断 | 首个 dev server 进程（PID 28036）意外死亡（端口拒连、chrome-error 页）；后台命令 jqjjqztqvt 失效 |
| 重启 | 第二次 `npm run dev` 启动（后台命令 utmnrfeweh，PID 17032），浏览器验证全部取证基于重启后的实例 |
| 清理 | 验证完成后 `Stop-Process -Id 17032`；复核 5173 端口已释放（PORT_5173_FREE）；后台任务 utmnrfeweh 以 exit -1 退出（被终止的预期结果） |
| 当前 | **无遗留运行进程**；复现方式：`cd frontend && npm install && npm run dev` |

## 7. 浏览器验证证据汇总（VP-01~19）

viewport 约 800×707（浏览器工具无调视口能力，见 §10 限制）。逐项取证结论：

### 7.1 导入域（FLOW-02~05、STATE-04~08/16）

- **STATE-04 显式拒绝双分支：** 超限 3.2GB → 413「文件超过单文件上限（默认 3GB）：请重新选择不超过 3GB 的 .xlsx 或 .csv 文件」；坏格式 .txt → 415「文件格式不支持：…」；均含恢复方式，无静默失败。✓
- **STATE-16 大文件分批：** 800MB 样例 → 「已切割为 100 批分批读取、解析、处理、入库，全程状态可见」。✓
- **STATE-05 断点续传：** 中断会话保留 →「已上传分片：3/5」+「断点续传：仅补传缺失/失败分片」。✓
- **STATE-06 排队中：** queue-notice 可见。✓
- **STATE-08 超时清理：** 清理行含删除说明（任务/临时文件/暂存记录已删除）+「重新发起导入」入口。✓
- **FLOW-03 人工确认向导（/imports/1003）：** 三步（表头映射/记录确认/校验结果）；缓存优先提示；「已映射 7 项，未映射 1 项（未匹配字段不会被静默忽略）」；内联二次确认（「确认提交」，非启发式按钮）→「人工确认成功：任务状态已转为已处理，将自动进入分析」；校验计数（原始 12/有效 5/重复 2/废弃 5）；废弃明细 5 条（含 90 天保留说明）；缺失标记 2；重复明细 2（判重说明：后出现者标重复、原始保留）。✓
- **FLOW-05 失败重试（任务 1009）：** 失败行显式异常原因（AI 协同岗位打标失败（ai-service 调用超时））+「已有成果保留，可重试失败环节」→ 点击「重试失败环节」→ 行变「分析中 待执行」，按钮消失（幂等入口收敛）。✓

### 7.2 分析结果（SCR-06）

- /imports/1008：5 个打标子任务独立状态/进度展示；AI 标记无修改入口注记；统计标签；5 项质量指标（有效率 41.67% / 重复率 16.67% / 废弃率 41.67% / 软件岗位导入占比 40.00% / AI 打标成功率 100.00%）；岗位分页「第 1 页/共 2 页（共 12 条）」三态明细（有效/重复/废弃）。✓

### 7.3 看板钻取（NAV-06）

- 看板「查看完整课程匹配分析」→ /analysis/course-matching。✓

### 7.4 失败显式矩阵（STATE-23 / demoFailures）

- report-export：「分析报告导出失败：演示模拟失败；恢复方式：…」✓
- audit-logs：「服务暂不可用：日志不可用（恢复方式：稍后重试）」✓
- audit-export：「导出失败：审计报表导出失败（演示模拟失败，未生成文件）（恢复方式：重试或联系管理员）」✓
- model-usage 失败显式 ✓；成功态（pro / 计费周期 / 总额度 10000000 / 已用 1500000 / 剩余 8500000）✓
- backup：「整体状态：FAILED（备份号：1002）」✓
- restore 逐服务显式：data-service FAILED（备份包校验和不匹配，恢复中断（演示模拟恢复失败））/ course-service NOT_RUN（前序服务恢复失败，未执行）✓

### 7.5 五角色登录与越权（AC-02）

- analyst ✓ / teacher（/curricula、6 导航、?denied=/admin 提示、注销→/login）✓ / director（/adjustments、6 导航、?denied=/audit/logs）✓ / auditor（/audit/logs、readonly-note、查询/日志/导出 anchors）✓ / admin（/admin、2 导航）✓

### 7.6 可访问性抽查（PD-04）

- lang=zh-CN ✓；skip-link「跳到主要内容」✓；单 h1 ✓；H1>H2>H3 层级 ✓；main landmark ✓；viewport 785（约 800 宽）✓。
- **采信口径说明：** 抽查执行时页面处于已登录通用结构（App.vue 布局），证据按「已登录页面通用结构」采信；App.vue 源码含 `<aside aria-label="主导航">`，浏览器查询 `nav[aria-label]` 为空系选择器与实际元素名不匹配，非缺陷。
- **minor 观察：** 确认提交成功后 task-summary 头部状态仍显示「待处理」（成功提示为「已处理」），头部未即时刷新（见 §11）。

## 8. 工程检查

| 检查项 | 结果 |
| --- | --- |
| `npm run build`（vue-tsc + vite） | exit 0；711 模块；仅 chunk >500kB 警告（echarts 体积，预期内） |
| 类型检查（vue-tsc） | 随 build 通过（此前 TS2352 courseUpdateMock 已修复） |
| package.json / 锁文件 | 无差异（未新增依赖） |
| git 工作树范围 | 改动限于 `frontend/src/**` 与 `prototype-plan.md`，无越界改动 |
| 集成修复 | registerMockRoutes 扁平化 bug 已修复（handler 注册生效） |

## 9. 测试与验证声明

- 既有 vitest 测试在集成修复后全量通过（见工程检查记录）。
- 浏览器验证（§7）为本原型的主验证手段（VP-01~19 全部取证），对应 spec.md 验收标准（AC-02/03/05/06/07/08/10/40/41/44/45/47/48/49 等）。
- 未经验证的变更不构成交付：本清单 §7/§8 为验证证据汇总。

## 10. 未实现项与限制（DONE_WITH_CONCERNS 依据）

1. **demoFailures['admin-config'] 未接线：** mockApi.ts L104 类型含 'admin-config'、L113 初值 `false`，但**无 handler 消费该开关**（全局 Grep 确认仅此两处）。影响：/admin 的「管理员配置」失败场景无法通过演示开关触发；不影响其余功能。建议后续补 handler 或删键（需先更新对应文档口径）。
2. **浏览器 viewport 限制：** 浏览器验证工具无调整视口能力，全部取证在约 800×707 视口完成；响应式断点（PD-04）以源码 CSS 媒体查询 + 该视口实测为基线，未覆盖 375/1440 等极端宽度实测。
3. **task-summary 头部刷新（minor）：** 确认提交成功后头部状态徽标未即时从「待处理」刷新为「已处理」（成功提示与明细数据正确）。属展示层刷新时序问题，不影响数据正确性。
4. **Mock 边界（声明性限制，PD-06）：** 文件上传/解析、AI 预映射、异步 AI 打标均为内存模拟；刷新即重置；demoFailures 为演示专用开关。

## 11. 已知问题与观察

| 级别 | 问题 | 位置 | 处置 |
| --- | --- | --- | --- |
| minor | task-summary 头部状态徽标提交后未即时刷新 | ImportConfirmView 提交成功路径 | 记录在案；后续在 confirmedStatus 变更处同步刷新头部 |
| info | vite build chunk >500kB 警告 | echarts 打包体积 | 预期内，原型不做分包（极简原则） |
| info | dev server 首实例意外中断 | 运行环境 | 已重启并完成全部取证；§6 记录生命周期 |

## 12. 交接与复现指引

1. **复现运行：** `cd frontend && npm install && npm run dev` → http://localhost:5173。
2. **演示动线建议：** 登录（analyst/demo123）→ /imports 点 5 个演示样例（超限/坏格式/大文件/中断续传）→ 任务 1003 进入确认向导三步 → 任务 1009 重试失败环节 → 任务 1008 查看 SCR-06 质量指标 → 看板钻取课程匹配 → 切换 5 角色验证导航与越权 → /admin 验证备份/恢复/模型用量与失败开关。
3. **权威文档：** prototype-plan.md（不动，仅留痕本清单引用）；prototype-brief.md（上游 READY）。
4. **清理状态：** 无遗留进程（§6）；无临时文件残留；Mock 数据随刷新重置。
5. **后续建议（超出本次范围，不实施）：** 补 admin-config handler 或删键、task-summary 头部刷新、极端视口实测。

---

## 13. 2026-12-07 墨刀原型对齐改造同步记录

2026-12-07 用户裁决「操作和页面和这个（墨刀原型）保持功能一样」（视觉一律按原型），按墨刀原型 8 页（login/dashboard/analysis/curriculum/adjustments/import/reports/admin）逐页改造完成。事实变更明细（DS-01~DS-06：DD-01 六账号、课程域与标签词表 GET 只读放行三业务角色、NAV 重组与新增 /reports 路由、iconify/Tailwind 依赖由 CDN 改本地 `frontend/public/vendor/`、AdminView「4 Tab+操作日志弹窗」裁量）见 [prototype-plan.md §12](./prototype-plan.md)，自即日起覆盖本文档 §1/§4/§5 对应条目。

- **验证证据（2026-12-07）：** vitest 470/470 全绿（42 文件）、vue-tsc 0 错误；浏览器复验 3/3 PASS（superadmin /admin 四 Tab 与操作日志弹窗无 403；director /adjustments 生成链路无 403；teacher /curricula 技能标签加载无 401/403）。
- **清理状态：** `.prototype_pages/`（原型 HTML 提取临时目录）与 `DashboardChart.vue`（改造后无引用孤儿）已删除；App.vue 旧全局 CSS（.card/.btn/.kpi 等）经 Grep 确认仍被 TagAdminView/TargetEnterpriseView/AuditView/CourseUpdateView 引用，保留。
