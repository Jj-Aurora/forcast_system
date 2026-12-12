# 我需要先查看项目中的这些文件才能生成任务清单。请问这些文件是否已经存在于项目中？或者我需要先帮您创建

> **Workspace:** d:\daima\forcast_system

---

**User**

你是一名精通测试驱动开发 (TDD) 和规范驱动开发 (SDD) 的资深架构师。
你的任务是基于现有的 `spec.md`（需求规范）、`plan.md`（实施计划）与 `constitution.md` `AGENTS.md`（项目工程规约），生成一份**详尽、原子化、有依赖关系、可直接执行** 的 Web 项目 `tasks.md`。

目标不是写“开发建议”，而是输出一份能直接指导 AI 编程助手或开发者逐步实施的任务清单。

---

## 一、上下文与输入

请仔细阅读以下文件：

- `spec.md`：业务需求与验收标准（已注入）
- `plan.md`：Web 架构设计与阶段性实施计划（已注入）
- `constitution.md`：项目宪法（已注入）
- `AGENTS.md`：技术栈、目录结构与工程代理规范（已注入）

**项目技术栈**：请严格以 `plan.md` 中定义的技术栈为准。

---

## 二、任务目标

生成的 `tasks.md` 必须满足：

- **边界清晰**：每个任务尽量只涉及一个主要改动点（单一职责）。
- **依赖明确**：任务之间必须有严格的先后顺序和依赖关系。
- **阶段落地**：能承接 `plan.md` 的分阶段实施策略。
- **测试驱动**：严格支持 TDD 顺序，测试用例先于实现。
- **前后端协同**：任务拆解必须体现后端契约、前端 API 接入、页面交互与联调顺序。

---

## 三、严格规则

### 1. 强追踪与反幻觉

任务必须**100% 来源于** `spec.md` 和 `plan.md`。

- 不得脱离现有文档臆造业务功能。
- 若某项需求在 `plan.md` 中被标记为“假设”或“待确认”，不得直接展开为正式实现任务，除非计划已明确决定先按假设落地。
- 不要把“未来演进建议”或“可选增强项”拆成当前必须任务，可将其放入“后续/待确认任务”板块。

### 2. 强制 TDD 顺序 (包含边界与异常)

若某功能、规则、接口、页面逻辑需要测试验证，任务顺序**必须**体现：

1. **先测试设计 / 测试骨架**（必须包含 Happy Path 及 `spec.md` 中定义的异常流/边界条件）。
2. **再实现代码**。实现代码 Task 紧随测试 Task 之后。
3. **最后补充集成 / 端到端验证**。

**TDD 落地原则**：

- 领域规则：先单元测试，后实现。
- 应用服务：先单元测试或服务级测试，后实现。
- API：先契约/集成测试，再实现或完善实现。
- 前端 API Client / Store：先联动测试设计或 Mock 交互测试，再实现。
- 前端关键交互：先组件/页面测试设计，再实现。
- **测试任务追踪**：凡是测试设计、单元测试、集成测试、契约测试、E2E 测试任务，**必须**携带对应的 `AC-*` 标签；必要时可同时附带 `SCN-*` / `REQ-*` 作为补充追踪。
- 基础设施与配置：Phase 1 的纯配置或骨架搭建任务可豁免 TDD。
- **严禁**把“先实现、后补测试”作为默认顺序。

### 3. 任务原子化与复杂度控制 (Sizing)

每条任务应尽量做到“原子化”，即：

- 一个明确动作 + 一个主要目标 + 一组紧密相关文件。
- **任务粒度**：要求你对每个任务评估复杂度（S/M/L）。**不得输出 [Size: L] 的任务**，如果发现某个任务过大，必须将其拆分为多个 [Size: S] 或 [Size: M] 的子任务。
- 可独立完成且可独立验证。

### 4. 阶段化实施顺序

任务必须按阶段组织，推荐（但不限于）以下顺序：

- **Phase 1**：基础骨架与公共约束（配置、目录、公共异常处理、统一错误响应、基础脚手架）
- **Phase 2**：核心领域模型与领域测试（实体、值对象、聚合、领域规则验证）
- **Phase 3**：应用层与后端主链路（用例、事务控制、API 契约、DTO、控制器/处理器）
- **Phase 4**：前端 API 接入层与 Mock（API Client、类型定义、Mock、Store/Service）
- **Phase 5**：前端主链路页面与交互（页面、组件、表单状态、加载态、错误态）
- **Phase 6**：联调、鉴权、异常与契约补强（跨层异常处理、权限、类型与契约同步、日志）
- **Phase 7**：E2E 测试、可观测性与收尾（端到端回归、健康检查、文档与发布前检查）

*注：若项目较小可合并阶段，但必须保持整体顺序合理，不得前后颠倒。*

### 5. 依赖关系必须明确

- 必须标注前置依赖（如 `依赖：T003`）。
- 可并行的任务尽量连续排列，并标注 `[P]`。
- 严禁制造循环依赖。
- 前端 API 对接任务，必须排在后端 API 契约定义或 Mock 任务之后。
- 页面交互任务，必须排在对应 API Client / Store 任务之后。
- E2E 任务必须排在核心主链路任务之后。

---

## 四、输出格式要求

### 1. 前置预检报告 (Pre-flight Check)

在输出任务列表前，请先输出一段简短的预检报告：

- **一致性检查**：`plan.md` 与 `spec.md` 是否有明显冲突或缺失？
- **技术栈确认**：识别到的核心技术栈是什么？
- **工作目录确认**：明确后续所有任务的相对路径所基于的**项目根目录**。若 `plan.md` 未显式提供，则必须标记为 `[待确认]`，不得自行推断或创建目录结构。
- **前后端边界确认**：识别后端、前端、共享类型或 Mock 所在目录；若 `plan.md` 未显式提供，则标记 `[待确认]`。
- *若发现 `spec.md` / `plan.md` 存在重大缺失、冲突或无法支持可验收拆解，必须输出《熔断报告》并停止正式任务生成；此时只允许输出“待确认项 / 阻塞项”清单，不得继续展开正式任务列表。*

### 2. 任务列表格式

每条任务必须尽量包含以下信息，推荐使用 Markdown 待办列表格式：

- 任务完成状态（初始生成时统一为 `[ ]`，后续由执行 Agent 负责标记为 `[x]`）
- 任务编号（如 `T001`）
- 需求追踪标签（至少支持 `[SCN-*]` / `[REQ-*]` / `[AC-*]` / `[ARCH-*]`；必须对应 `spec.md` 或 `plan.md` 中的标识符。测试类任务**必须**携带 `[AC-*]` 标签；架构类任务使用 `[ARCH-*]` 追溯至 `plan.md` 的架构决策、约束或阶段设计）
- 所属阶段（如 `[Phase 1]`）
- 复杂度预估（`[Size: S/M]`）
- 并行标记（可选，`[P]`）
- 明确动作描述（动词开头，说明要做什么以及验收标准）
- 主要输出文件路径（必须是基于上述**项目根目录**的**完整相对路径**，防止生成或修改在错误位置）
- 前置依赖
- 验证（说明如何验证该任务完成，如运行何种测试、检查何种输出或人工核对什么结果）
- 完成判据（写明 Done 的客观标准，避免“完成实现”这类不可验证描述）
- 来源（必须标注对应 `spec.md` / `plan.md` 的章节、标题或编号）

示例格式（注意 TDD 的成对体现）：
- [ ] T001 [REQ-01] [AC-01] [Phase 3] [Size: S] 编写用户登录 API 的契约/集成测试（覆盖 Happy Path 与密码错误异常）。 依赖：无。 文件：`backend/src/test/.../LoginApiTest.java`。 验证：执行 API 测试并确认成功路径与 401 异常路径均被断言。 完成判据：测试直接覆盖 AC-01，且请求/响应/状态码断言清晰。 来源：`spec.md#REQ-01, AC-01`; `plan.md#3 前后端边界与 API 契约`
- [ ] T002 [REQ-01] [AC-01] [Phase 3] [Size: S] 实现用户登录 API 逻辑以通过 T001 测试。 依赖：T001。 文件：`backend/src/main/.../LoginController.java`、`backend/src/main/.../LoginService.java`。 验证：执行 T001 并全部通过。 完成判据：实现满足 AC-01，且异常响应符合 plan 约定。 来源：`spec.md#REQ-01, AC-01`; `plan.md#3 前后端边界与 API 契约`
- [ ] T003 [REQ-01] [AC-01] [Phase 4] [Size: S] 编写前端登录 API Client 与 Store 的交互测试，验证成功登录与错误提示展示。 依赖：T002。 文件：`frontend/src/services/loginClient.test.ts`、`frontend/src/stores/loginStore.test.ts`。 验证：执行前端测试并确认成功态与错误态均覆盖。 完成判据：测试显式覆盖 AC-01 与后端错误映射规则。 来源：`spec.md#REQ-01, AC-01`; `plan.md#3 前后端边界与 API 契约`; `plan.md#5 测试驱动与验收契约`
- [ ] T004 [REQ-01] [AC-01] [Phase 4] [Size: S] 实现前端登录 API Client 与 Store 逻辑以通过 T003 测试。 依赖：T003, T002。 文件：`frontend/src/services/loginClient.ts`、`frontend/src/stores/loginStore.ts`。 验证：执行 T003 并通过与后端联调 smoke check。 完成判据：前端类型、错误映射与后端 DTO 保持一致。 来源：`spec.md#REQ-01, AC-01`; `plan.md#3 前后端边界与 API 契约`

**Assistant**

Let me check memory and read the key documents: spec.md, plan.md. This is a large task - generating tasks.md from spec.md + plan.md. First, let me look at the workspace files.

Let me read spec.md and plan.md. These are likely large. Let me check their sizes first, then read.

spec.md is 387 lines (72KB - long lines), plan.md is 738 lines (76KB). Both readable. Let me read spec.md first, then plan.md. These are big but I need to read them to generate tasks.md. I'll read them in full.

Read in chunks. 387 lines but 72KB, so lines are long. Read with limit ~130 lines at a time.

The file is large. Reading the entire spec.md (387 lines but long lines) and plan.md (738 lines) will consume a lot of context. This is a big generation task. Strategy: read spec.md fully in chunks (it's 72KB total — too much to fully ingest? Actually 72KB ≈ 25-35K tokens Chinese... hmm, Chinese chars ~1 token each roughly. 72KB of UTF-8 Chinese ≈ 24K chars ≈ maybe 25K tokens. plan.md 76KB similar. That's 50K+ tokens. Plus generating a big tasks.md. Might be feasible but heavy.

Alternative: delegate exploration to subagents to extract structured summaries. But for generating a precise tasks.md with 100% traceability to REQ/AC IDs, I need the actual identifiers and details. A subagent summary may lose IDs.

Better approach: read spec.md in chunks but skip verbose parts? The spec has REQ-* and AC-* identifiers which are essential. Let me continue reading spec.md — it's the primary source. 387 lines total; read remaining in ~3 chunks of ~100 lines. Long lines may hit64KB limits per read though. The first 100 lines were fine.

Then plan.md 738 lines. Read in ~4 chunks.

Total context maybe 60-70K tokens plus output tasks.md (~20-30K tokens). The context window compresses automatically, so it should be okay.

Actually, maybe a more efficient approach: delegate to a general-purpose agent to draft tasks.md? But the instruction quality requires deep consistency; and the deliverable is big. The rules say subagents protect context but "never delegate understanding". Given the complexity and traceability requirements, I should read the docs myself. But 70K tokens of reading + 30K output... The system says conversation is not limited by context window (auto-compression). So proceed.

Let me continue reading spec.md.

Continue reading spec.md.

Continue reading spec.md from line 300 to 387.

Now spec.md is fully read (387 lines but the file reports387 lines... wait, "387" was the line count from earlier, but I'm now at line 390. Whatever - the file ends around line 391). Let me read the last bit.

Actually the Measure-Object said 387 lines but reads show line 390. Minor. Let me read the tail quickly.

There's more (REQ→AC matrix continues). Read the last chunk.

Now reading `plan.md`.

Continue reading plan.md. Next chunk 120-260.

Continue reading plan.md 240-380.

Continue reading plan.md 370-500.

Continue reading plan.md 500-640.

Continue reading plan.md 640-738.

Read the last chunk 738-... actually the file has 738 lines total per Measure-Object, but I'm seeing content beyond. The measure might have been wrong (it counts differently). Let me read from 740.

Read the remaining tail of plan.md.

Now I have both spec.md and plan.md read. I also need to check db-design.md briefly for table names / paths? The user said inputs are spec.md, plan.md, constitution.md, AGENTS.md. db-design.md exists but wasn't listed as input. For file paths in tasks, I need "工作目录确认" — plan.md's directory structure section (2.4) gives `gateway/`, `user-service/`, `data-service/`, `ai-service/`, `course-service/` package structure. Frontend? plan.md mentions frontend tech stack (Vue3, TS, Vite) and routes, but does it give a frontend directory? Let me search plan.md for frontend directory. Section 2.4 only shows backend structure. Let me grep for "frontend" or "前端工程" in plan.md.

Also the memory says "后端采用标准分层架构：Domain / Application / Infrastructure / Interfaces(Web)" — but that's older project memory; plan.md now says 传统 MVC (Controller/Service/Mapper/Entity). plan.md is authoritative (recently updated). Note memory also says microservices with MySQL schemas (user_db, data_db, course_db) — consistent.

Let me check for frontend directory path in plan.md and db-design.md naming. Quick grep.

Before generating, let me skim `db-design.md` for table names (plan.md references it) and check for a frontend layout mention.

db-design.md is quite comprehensive and contains table definitions for user_db, data_db, course_db. This is the schema design. Table names matter for entity/mapper tasks. Let me get the table names list quickly - grep for table headers in the LDM sections. The tables are probably like `user`, `role`, `import_task`, etc. Let me grep for lines that look like table names (e.g., `### xxx表` or table definitions with table name column).

Table names are in the ENTITY list at line 92. Let me read that section (lines 90-152) to get entity/table names, which will inform entity class naming in tasks.

文件较大，将分段写入。

Now append Phase 2 via Edit replacing the marker.

Now Phase 3. This is the biggest. Split into 3a (user-service), 3b (data-service import), 3c (AI + publish), 3d (dashboard/analysis/reports/tags/enterprises), 3e (course service), 3f (adjustments/audit). Keep each edit moderate.

Phase 3B: data-service import chain. Tasks: db mappers tests (upload), upload sessions API (4), queue parser, field mapping, confirmation, timeout cleanup, quality panel, internal audit. Then AI service, tagging orchestration, publish.

Let me continue.

Phase 3C: AI service + tagging orchestration + publish + results panel. Then Phase 3D: dashboard/analysis/reports/tags/enterprises. Then Phase 3E: course service + adjustments + course updates. Continue.

Phase 3D: dashboard/analysis/reports/tags/enterprises (data service), plus internal endpoints for course coverage/adjustment-snapshot/tag-merges. Then Phase 3E: course service maintenance + resources + adjustments + course updates + internal audit. Let me continue.

Now Phase 3E: course service (curricula/courses/modules/knowledge points, resources), adjustments (generation, review), course updates (submit, approve), course matching API, internal ai adjustment-suggestions. Then Phase 4/5 frontend. Then Phase 6/7. Then 待确认 + 追溯表.

Now Phase 4 (frontend API layer + mocks), Phase 5 (pages). Then Phase 6, Phase 7, 待确认, 追溯表. Keep frontend tasks moderately sized; group per plan.md route modules. Frontend dir is [待确认] with `frontend/` placeholder.

Now Phase 5 (frontend pages). Keep ~14 tasks. Then Phase 6, Phase 7, 待确认, 追溯表.

Now Phase 6 (联调、鉴权、异常与契约补强) and Phase 7 (E2E、NFR、收尾), then 待确认任务 + 追溯表.

最后做一致性自检。

208 matches? That seems too many — I wrote about 100 tasks. Wait, Select-String counts lines matching; T001-T510 + W001-W004... Let me recount: Phase1: 18 (T001-T018), Phase2: 30 (T020-T049), Phase3A: 14 (T050-T063), Phase3B: 19 (T064-T082), Phase3C: 22 (T083-T103), Phase3D: 27 (T104-T130), Phase3E: 20 (T131-T150), Phase4: 21 (T201-T221), Phase5: 20 (T301-T320), Phase6: 8 (T401-T408), Phase7: 10 (T501-T510), W: 4. Total = 18+30+14+19+22+27+20+21+20+8+10+4 = 213? Hmm roughly 200+. Actually let me not worry; but wait — Select-String pattern '^- \[ \] T\d+' matched 208 lines. But my numbering went up to T510 with gaps. The count is plausible given all phases. Actually let me recount Phase 2: T020-T049 = 30 tasks. Phase 3A: T050-T063 = 14. Phase 3B: T064-T082 = 19. Phase 3C: T083-T103 = 21. Phase 3D: T104-T130 = 27. Phase 3E: T131-T150 = 20. Sum: 18+30+14+19+21+27+20 = 149 backend, +21 +20 +8 +10 = 208, +4 W = 212. Hmm 208 vs 212 — close; maybe some numbers were skipped. Fine — but wait, that suggests roughly 208 tasks... that's a LOT more than I thought I was writing. Actually no — I did write that many; each phase had15-30 tasks. OK.

Hmm, but hold on — did the file get duplicated somehow? 208 matches. Let me verify there's no duplication by checking a unique task id appears once. Also confirm "Size: L" count = 0 ✓. Let me quickly check T001 count and total line count.

`tasks.md` 已生成完毕（[tasks.md](file:///d:\daima\forcast_system\tasks.md)），共 **208 条正式任务 + 4 条待确认任务**，全部为 [Size: S/M]，无 L 级任务。

## 预检结论摘要

- **一致性**：`spec.md` 与 `plan.md` 无重大冲突，B-01/B-02/B-04/B-05 均已裁决，可直接展开；唯一条件性阻塞为 **REQ-23 项目资源**（需补齐项目主数据/负责人关系），已按规放入"后续/待确认任务" W001，未展开为正式任务。
- **技术栈**：Java 8 + Boot 2.7.18 + 微服务五部分（网关/用户/AI/数据/课程）、MySQL 8.0 三 schema、Vue 3 + TS 前端，严格按 plan.md。
- **工作目录**：`[待确认]` —— plan.md 只给出服务级目录名，未给出仓库根目录；前端与共享契约目录同标 `[待确认]`（暂以 `frontend/`、`contracts/` 占位），执行前需人工确认后统一套用。
- **补充来源**：任务表结构引用了工作区既有的 `db-design.md`（plan.md §3.4 显式引用其数据字典），并落实"判重不建唯一索引"等项目裁决。

## 任务结构

| 阶段 | 内容 | 任务 |
|---|---|---|
| Phase 1 | 骨架、Java 8 基线、网关、错误契约、Clock、schema 迁移 | T001–T018 |
| Phase 2 | 纯业务组件表格驱动测试+实现（判重/校验/热度/状态机/权限矩阵） | T020–T049 |
| Phase 3A–E | 后端主链路（用户/导入/AI 打标/自动发布/看板报告/标签治理/课程建议闭环/跨服务契约） | T050–T150 |
| Phase 4 | 前端 API Client / Store 测试先行 + Mock 交互 | T201–T221 |
| Phase 5 | 前端页面与交互（登录/导入/看板/课程/审批/审计） | T301–T320 |
| Phase 6 | 跨层鉴权、数据范围、并发与契约补强 | T401–T408 |
| Phase 7 | E2E、NFR 性能/备份演练/兼容回归、文档同步核对 | T501–T510 |

关键保障：每条测试任务带 `[AC-*]` 追溯标签并严格先于实现任务；判重、技能热度、零基期等核心口径均落为 plan.md §5.3 的表格驱动测试任务；文末附 **REQ/AC 覆盖追踪表**，30 条 REQ 与 AC-01～50 全部可追溯到任务编号。

---

**User**

包名改为com.jLu

**Assistant**

The user says "包名改为com.jLu" — change package name to com.jLu. This refers to tasks.md which mentions Java package structure. In tasks.md, paths are like `user-service/src/main/java/.../exception/GlobalExceptionHandler.java` — I used `...` as placeholder for package. Do I need to update tasks.md to specify base package `com.jLu`? Let me check what's in tasks.md regarding package names.

The plan.md §2.4 defines package structure like `controller/ service/ mapper/` etc. but no base package. The user wants the base package to be `com.jLu`. I should update tasks.md to reflect this — probably in the预检 section (Maven 标准布局 assumption) and/or task file paths.

Let me grep tasks.md for "src/main/java" to see how paths are written.

The tasks.md uses `...` as the package placeholder in paths like `src/main/java/.../service/...`. The user wants the base package to be `com.jLu`. The cleanest surgical fix: update the预检 §1.3 assumption line to state the base package is `com.jLu`（用户裁决）, and replace the `...` placeholder in paths with `com/jLu` (module-specific sub-package? e.g. `com/jLu/user/...` or `com/jLu/...`?).

The user just said "包名改为com.jLu" — base package com.jLu. Simplest interpretation: all Java packages rooted at `com.jLu`. The per-service differentiation would come naturally since each service is a separate module. So paths like `user-service/src/main/java/com/jLu/controller/...`? Or `com/jLu/user/controller`? Ambiguous. Given极简 principle, the simplest is base package `com.jLu` + the existing sub-packages from plan.md §2.4 (`controller/ service/ mapper/ ...`). So `src/main/java/com/jLu/controller/AuthController.java` for user-service.

Hmm, but do we need per-service distinction? Each service is its own Maven module, so `com.jLu` alone works without collision. But conventionally people use `com.jLu.user`, `com.jLu.data` etc. The user said just "com.jLu". Don't over-engineer — apply `com.jLu` as the base package, i.e., replace `/.../` with `/com/jLu/` in the file paths.

But wait — should I also consider whether this affects plan.md §2.4? The user's instruction "包名改为com.jLu" most likely refers to tasks.md that I just generated (the paths with `...`). But plan.md §2.4 shows package structure without a base package too. Per constitution, business-rule changes need doc sync, but this is a technical convention. Actually the user might want the package name documented in plan.md too? The minimal surgical change: update tasks.md where `...` placeholders appear.

Actually, there's a question: should paths become `com/jLu/...` (keeping `...` for the module sub-package)? E.g. `user-service/src/main/java/com/jLu/user/service/...`? Hmm. Let me think about what's cleanest: replace `src/main/java/.../` with `src/main/java/com/jLu/` — resulting in `data-service/src/main/java/com/jLu/service/support/BasicNameCleaner.java`. That's consistent with plan.md §2.4 which says packages are `controller/ service/ mapper/ ...` directly. But then all services share `com.jLu` — fine for separate modules, but if someone opens all modules in one IDE there could be same-package split across modules (only a warning, and they're separate artifacts).

Given ambiguity, the simplest reading: base package `com.jLu`. To keep services distinct and avoid split packages, one might use `com.jLu.<service>`. But user explicitly said the package name is `com.jLu` — I shouldn't invent `com.jLu.user` etc. Actually, hold on — plan.md §2.4 structure shows `user-service/ data-service/ ...` then `├── controller/ ...` — implying package dirs under each service directly. With a base package, it becomes `com/jLu/controller/` per module. That's the minimal interpretation of "包名改为com.jLu".

Hmm, but "改为" (change to) implies there was an existing package name somewhere. Let me search tasks.md and other docs for an existing package name like `com.xxx`. In tasks.md I used `...` placeholders. Maybe in plan.md? Let me grep for "com\." in the docs.

文档中此前未定义包名，`tasks.md` 路径中以 `...` 占位。将基础包名统一落实为 `com.jLu`。

Now update the预检 §1.3 in tasks.md to declare the base package, and update plan.md §2.4 to record the base package (source of truth for technical scheme). Read tasks.md lines around 30-40 to edit precisely.

同步 `plan.md` §2.4 的包结构事实来源。

Verify: quick grep to confirm no remaining `...` java placeholders and that com/jLu appears consistently. Also check tasks.md T002 which mentions package skeleton — should it mention com.jLu? T002 says "创建 `controller/service...` 包结构" — fine, the预检 covers base package. Quick verify.

The count mode output "170" then "Found 0 total occurrence"? Confusing — seems the count shows 170 matches for the combined pattern (mostly `com/jLu`), and 0 for `java/.../`? The output format is odd. Let me verify separately: pattern `java/\.\.\./` alone should be 0.

包名已统一为 `com.jLu`，完成两处同步：

1. **[tasks.md](file:///d:\daima\forcast_system\tasks.md)**：全部 170 处 Java 源码/测试路径的占位符已替换为 `src/main/java/com/jLu/…`、`src/test/java/com/jLu/…`；预检 §1.3 新增"基础包名（用户裁决 2026-11-26）：`com.jLu`"条目，服务内子包仍按 plan.md §2.4（controller/service/mapper/entity/dto/client/config/exception）组织。
2. **[plan.md](file:///d:\daima\forcast_system\plan.md#L244-L245)**（技术方案事实来源）：§2.4 包结构规则下补充基础包名约定，如 `com.jLu.controller`、`com.jLu.service.support`，保证文档与任务清单一致。

已核查无残留的 `java/.../` 旧占位路径。

---

# 编写岗位标签与AI协作预测文档

> **Workspace:** d:\daima\forcast_system



**User**

补充一点需要获取消耗大模型用量可以不落库,前端需要展示
ModelUsage模型用量的获取，参照API文档：
`https://mimo.mi.com/docs/zh-CN/api/asset/credits-get`
修改相对应的文档

**Assistant**

我先获取 API 文档了解 ModelUsage 接口契约，再修改相应文档。

API 契约已明确（MiMo Token Plan 套餐余量查询）。现在查看 spec.md 现有结构，确定 REQ/AC/角色归属落点。

Let me look at spec.md more closely — particularly SCN-04 (AI 标签抽取与岗位分类治理) which likely has AI service related REQs, the AC list numbering (to find the next free AC number), REQ numbering (to find next free REQ number), the glossary, external dependencies, and the traceability matrices. Also check where "AI服务" appears as a term or external dependency.

Now let me see the rest of spec.md: AC table ending (to find the max AC number), NFR, external dependencies, traceability matrices. Also look at SCN-01/REQ-03 (系统管理) — maybe model usage display belongs to 系统管理员 (参数配置/任务调度). Actually "前端需要展示 ModelUsage 模型用量" — who sees it? Probably 系统管理员 (operations concern: how much quota of the AI provider has been consumed). This fits under 系统管理 REQ-03 or a new requirement. Let me read the AC list and NFR/external dependencies.

Now let me see the rest of spec.md — external deps continuation, risks/assumptions, and traceability matrices (SCN→REQ, REQ→AC).

API 契约已明确。按协议先做记忆快速检索与关键澄清，再动文档。

无先例裁决。有两个影响验收与权限设计的不确定性需要先裁决。

裁决明确：仅系统管理员可见、实时透传不缓存、不落库。执行计划：spec.md（术语+REQ-31+AC-51+外部依赖+追溯）→ plan.md（AI 服务职责+公共 API+配置+异常）→ db-design.md（不落库注记）→ tasks.md（TDD 任务）→ 一致性校验。

先读 plan.md 与 tasks.md 的相关落点。

Read the relevant plan.md sections: §3.1 页面与前端架构 (L305-325), §3.3 公共 API 路由骨架 (L336-404), §4.1 异常表 (L610-625), §4.2 配置表 (L626-640), §4.3 可观测 (L641-648). Also §2.1 AI service row already seen (L149). Let me read these.

Now read §4.1-4.3 (L610-662) to see 异常表、配置表、可观测表 for edit points. I already saw part of 4.1/4.2/4.4 from earlier (L652-658). Let me read L608-662.

现在查看 tasks.md 中系统管理任务段与 Phase 4 前端段，确定任务编号与插入点。

The output is truncated at 80. I need to see the rest of task numbers to find free ones and Phase 3A structure (T050-T063 user service), Phase 4 frontend tasks, and the end (T4xx/T5xx). Let me grep for specific ranges. Actually simpler: grep all task IDs to find which are used. Let me grep with just the T number part and count.

I still need to see T152+ area (Phase 3E end), Phase 4 remaining (T214+...T2xx), Phase 5, 6, 7 task numbers and the appendix. From the earlier full read (previous session), the structure was: Phase 1 (T001-T019), Phase 2 (T020-T049?), Phase 3A-3E (T050-T151), Phase 4 (T201-T2xx), Phase 5 (T301+), Phase 6 (T401+), Phase 7 (T501+), then 后续/待确认 + tracking table.

Let me see what remains: lines 247-320 of tasks.md (Phase 4 rest, Phase 5/6/7). Let me read from line 247 to the end — but earlier I read 282+ and 312+. The appendix is at 305+. Let me just read 247-310.

plan.md 落点已明确。再看 §3.5 DTO 契约与 §6.4 不引入清单的格式。

落点全部明确。开始修改 spec.md（真理优先级最高）。

补 spec.md 追溯矩阵三处。

现在修改 plan.md。先微调 spec 术语使 DTO 全量映射口径对齐，再改 plan 各节。

继续 plan.md：DTO 契约、异常、配置、不引入清单、里程碑。

db-design.md 注记 + 读取 tasks.md Phase 3C 开头确认 AI 服务基建任务号。

tasks.md Phase 3C 结构确认（T084 = ModelProviderAdapter 供应商适配）。先定位 db-design 生命周期表精确文本。

The lifecycle table is at L750-760+. Let me read L750-775 to see the current table content (it seems shorter than before — earlier it had ~20 rows up to L778; but that was before my earlier edits which only changed one row's text, not deleted rows. The grep shows "合并请求" not found?! That means the table doesn't contain 合并请求 row... wait, earlier read at L778 showed `| 合并请求 | 成功后保留记录用于审计和幂等重试，不物理删除 | 归纳 |`. But grep for 合并请求 finds nothing now? Odd. Unless the earlier read was from the pre-edit state and the file changed... no, my edits didn't touch that. Let me just read the region.

The table is different from what the handoff summary said (no合并请求 row — that summary was about an earlier version). Current table ends with 备份/恢复 row at L763. Also外部依赖与集成 table at L765-771 has "AI 大模型 API" row — the ModelUsage余量接口 could be added there too or as a new row.Plan for db-design:

1. Add lifecycle row after 备份/恢复 (L763): `| 模型用量（ModelUsage） | 不落库、不建表、不缓存；每次查看实时透传大模型平台套餐余量，仅供系统管理员查看 | REQ-31 |`
2. Optionally add 外部依赖 row: `| 大模型套餐余量接口 | 仅查询套餐余量（ModelUsage），实时透传不落库 | 调用失败显式提示，不展示伪造数值 | 外部约束 10 |` — this keeps the 外部依赖 table aligned with spec item 10. Good for consistency.

Then tasks.md. Let me do db-design edits now.

现在改 tasks.md。先插入 T152/T153（Phase 3 末尾），再读末尾追踪表。

补 tasks.md 五个任务扩展与追踪表行。

全部编辑完成。最终一致性校验。

校验通过，四文档口径一致。

模型用量 ModelUsage 需求已按裁决（**仅系统管理员可见、实时透传不落库、不缓存**）同步到四份权威文档，API 契约按参考文档（Token Plan 套餐余量接口）建模。

## 各文档改动

### [spec.md](file:///d:/daima/forcast_system/spec.md)

- **术语表**：新增「模型用量」——套餐标识、计费周期、周期积分总额度/已用/剩余及套餐属性（自动续费、MiMo Claw）；不落库、不缓存，失败显式不伪造。
- **REQ-31 模型用量查看**（SCN-01 系统管理下）+ **AC-51** 验收标准（展示五要素、非管理员拒绝、失败显式）。
- 系统管理员职责、In Scope 第 2 条补「模型用量查看」。
- 外部依赖新增第 10 条（套餐余量接口，含 API 文档链接）；追溯矩阵 SCN-01→REQ-31、REQ-31→AC-51→R-06。

### [plan.md](file:///d:/daima/forcast_system/plan.md)

- **归属**：AI 服务负责（模型供应商接入方），§2.1/§2.2 职责补「ModelUsage 套餐余量查询（同步实时透传）」。
- **API 契约**：网关路由 `/api/model-usage` → AI 服务；公共 API `GET /api/model-usage`（401/403/503）；§3.5 新增 `ModelUsage` DTO（8 字段完整映射 Token Plan 响应，含注释）。
- **配置**：AI 服务独占套餐余量 Base URL 与 Token Plan API Key（`tp-`），不落库不缓存。
- **异常**：套餐余量接口故障归入「远程调用故障」行，503 显式；§6.4 不引入清单明确「不落库、不缓存模型用量」裁决；M1 里程碑纳入模型用量查看（出口含 AC-51）。

### [db-design.md](file:///d:/daima/forcast_system/db-design.md)

- 生命周期表新增「模型用量」行：**不落库、不建表、不缓存**；外部依赖表新增套餐余量接口行。

### [tasks.md](file:///d:/daima/forcast_system/tasks.md)

- **新增 T152**（契约测试：WireMock 模拟接口、8 字段映射、403/503、无落库无缓存断言）+ **T153**（实现 `TokenPlanClient` + `ModelUsageController`），TDD 先测后码。
- **扩展既有任务**（外科式，前端挂入系统管理页）：T220/T221（adminClient 加模型用量查询）、T319/T320（AdminView 加模型用量展示）、T401（鉴权矩阵加「非系统管理员访问 `/api/model-usage` 403」）。
- 追踪表新增 REQ-31 / AC-51 行。

一致性校验通过：REQ-31、AC-51、`ModelUsage`、`model-usage` 在四文档中口径一致，无遗漏。

一点说明：T015/T016 的网关路由矩阵测试按 plan §3.2 逐条断言，已自动覆盖新路由 `/api/model-usage`，无需改任务。

---

**User**

`d:\daima\forcast_system\tasks.md`项目根目录为forcast_system

**Assistant**

我来定位 tasks.md 中「1.3 工作目录确认」处并填入项目根目录。

The tasks.md has grown/changed since my earlier read — there's now a §1.3 工作目录确认 section (L31-33) and a table with `[待确认]` items (L43-45), plus L235 前端根目录待确认. This must be content that existed in parts I read as "[Omitted long matching line]" or the file changed. Anyway, the user says: 项目根目录为 forcast_system (i.e., `d:\daima\forcast_system`).

The user's instruction: "项目根目录为forcast_system" — fill in the 项目根目录 `[待确认]` with forcast_system.

What about the other `[待确认]` items (前端目录、共享类型 contracts/、Mock 目录)? The user only confirmed the project root directory. The root directory being `forcast_system` — that's the workspace root `d:\daima\forcast_system`. So the relative paths are based on that.

Should I also resolve the other [待确认] items? No — user only answered the root directory. Per AGENTS: don't expand scope. But note: once root is confirmed, the statement "执行前须由人类确认根目录后统一套用" can be updated to confirmed status. I should update §1.3 to say 项目根目录：`d:\daima\forcast_system`（已确认）。

Let me read the §1.3 region (L31-46) to edit precisely.

填入已确认的项目根目录。

已更新 [tasks.md](file:///d:/daima/forcast_system/tasks.md#L33)：**项目根目录 = `d:\daima\forcast_system`**（用户确认），去掉了「执行前须由人类确认」的待确认状态，全清单相对路径均以此为基准。

注意：§1.4 中仍有 3 项 `[待确认]` 未决，本次未动——

1. **前端目录名**（暂以 `frontend/` 占位）
2. **契约样例共享类型目录**（暂以 `contracts/` 占位）
3. **E2E 的 AI 测试替身存放目录**

如需一并确认，告诉我目录名即可统一替换。

---

**User**

`d:\daima\forcast_system\tasks.md`Maven 标准布局 确认

**Assistant**

确认 Maven 标准布局，更新 [tasks.md](file:///d:/daima/forcast_system/tasks.md#L34) 的 `[假设]` 状态。

已完成：Maven 标准布局由 `[假设]` 转为**已确认（2026-11-26）**，并移除了「若实际布局不同仅路径前缀调整」的保留条款——Java/测试路径统一按 `src/main/java`、`src/test/java` 标准布局执行。

§1.4 中剩余待确认项：**前端目录名**（占位 `frontend/`）、**契约样例目录**（占位 `contracts/`）、**AI 测试替身目录**，需要时可继续裁决。

---

**User**

前端Vue 3＋TypeScript＋ECharts/AntV G2根据后端生成前端命名

**Assistant**

我先查看 plan.md / tasks.md 中现有前端技术栈与命名占位的表述，再落实前端命名。

Current state:

- plan.md L26: 前端技术栈：Vue 3、TypeScript、Vite、Vue Router、Pinia、统一 API Client；ECharts 仅用于图表展示。
- tasks.md L27: 前端：Vue 3、TypeScript、Vite、Vue Router、Pinia、统一 API Client、ECharts（仅展示）、Vitest + Vue Test Utils、Playwright（E2E）。

User: "前端Vue 3＋TypeScript＋ECharts/AntV G2根据后端生成前端命名"

So the user confirms Vue 3 + TypeScript + ECharts/AntV G2 — adding AntV G2 to the chart stack ("ECharts/AntV G2" = ECharts 与 AntV G2 图表库). And "根据后端生成前端命名" = generate frontend naming based on backend.

So the work:

1. Update plan.md L26 and tasks.md L27: 图表库 ECharts / AntV G2（或「ECharts 与 AntV G2」）.

 - Ambiguity: slash means "and/or"? For a doc single-source-of-truth, I'd write "ECharts 与 AntV G2（图表展示，仅消费已计算指标）". Or "ECharts/AntV G2（图表库）". The user wrote "ECharts/AntV G2" — I'll mirror that: "ECharts / AntV G2 仅用于图表展示". Hmm, docs should be unambiguous... but the user's own wording uses the slash. Existing docs use ECharts in task texts (T215, T223, T225 mention ECharts). Should I change those too? "根据后端生成前端命名" is about naming; chart lib in tasks... tasks say "ECharts" specifically. If the stack is "ECharts/AntV G2", tasks mentioning ECharts would need "ECharts/AntV G2" or leave as examples. Hmm.

   Minimal approach: update the tech stack lines (plan L26, tasks L27) to "ECharts / AntV G2"; keep task-level mentions of ECharts as-is? That creates slight inconsistency. Alternatively treat "ECharts/AntV G2" as "ECharts 或 AntV G2"（同一图表层，二选一）。Uncertain.

   Actually maybe I shouldn't agonize: mirror the user's slash in the stack lines: "ECharts / AntV G2（仅用于图表展示）", and optionally update the few task mentions "ECharts" → "ECharts / AntV G2". Let me count mentions: T215? no — T215 is tag admin. ECharts mentioned in T210-211? From grep earlier: "T223 [AC-16]… ECharts"? and T225 "ECharts". Let me grep for ECharts in tasks.md specifically.

2. "根据后端生成前端命名" — generate frontend naming based on backend naming conventions. Deliverable: resolve §1.4 pending items (前端目录名、共享类型目录、Mock 目录) and L235 placeholder, using naming derived from backend conventions.

What naming to derive? Backend naming conventions:

- 模块目录：kebab-case（gateway、user-service、data-service、ai-service、course-service）
- 包：com.jLu.{module}.{layer}
- 类：PascalCase（XxxController/XxxService/XxxMapper/XxxEntity…/Xxx DTO）
- DTO 与统一语言一致（ModelUsage、ImportUploadSessionView）

"根据后端生成前端命名" could mean frontend naming should follow the same style. E.g.:

- 前端根目录：`frontend/`（kebab-case，与后端目录风格一致）— already placeholder. 
- Maybe they want frontend project named like backend services? e.g. `web-app/`? Hmm.

Wait — maybe "根据后端生成前端命名" means: generate the frontend naming based on the backend [documents]: i.e., produce the frontend naming scheme (file/dir names) using backend terms — which is essentially what tasks.md already does (adminClient, ModelUsage, etc.), and the user wants me to finalize the pending naming items consistent with backend.

I think the concrete action is:

1. Confirm frontend tech stack w/ AntV G2 addition.
2. Generate & write the frontend naming convention (derived from backend naming rules) into tasks.md §1.4 (resolve待确认: 前端目录 `frontend/`, 共享类型 `contracts/`, Mock 目录 e.g. `frontend/src/mocks/` or `test-doubles/`), and update L235 note.

For "根据后端生成命名" I'll define the mapping rules explicitly:

- 目录/文件命名沿用后端 kebab-case / camelCase / PascalCase 规则
- 前端目录 `frontend/`（单页应用根，与后端模块目录同级）
- 类型命名与后端 DTO 完全一致（ModelUsage、Page<T>、ApiError…），放 `frontend/src/types/`
- Service Client按后端业务域命名：`adminClient.ts`、`authClient.ts`、`importClient.ts`…（与后端服务职责对应）
- 视图按 plan §3.1 页面矩阵命名：`DashboardView.vue` 等
- 契约样例 `contracts/`（项目根下，与所属服务测试共用）
- AI 测试替身：`test-doubles/`? or `e2e/mocks/`? plan §6.2 "AI 测试替身仅用于确定性测试". E2E uses Playwright. Directory: `e2e/test-doubles/`? Hmm. Given "根据后端生成命名" — backend test fixtures live under `src/test/java`... For E2E AI测试替身, a reasonable root-level dir: `test-doubles/`（或 `mocks/`）. Hmm.

Wait, maybe I'm overcomplicating. Let me re-read once more: "前端Vue 3＋TypeScript＋ECharts/AntV G2根据后端生成前端命名"。 

Alternative parse: "前端 Vue 3＋TypeScript＋ECharts/AntV G2，根据后端生成前端命名" — two clauses: (1) frontend stack confirmed; (2) "根据后端生成前端命名" = "generate the frontend naming based on the backend". So user delegates: derive frontend naming from backend naming. The deliverable: naming decisions in docs (tasks.md §1.4 + L235, maybe plan.md).

I'll implement:

- tasks.md §1.2前端行: add AntV G2: "…ECharts / AntV G2（仅展示）…"
- plan.md L26: "ECharts 仅用于图表展示" → "ECharts / AntV G2 仅用于图表展示"
- tasks.md §1.4 表格: resolve all three [待确认] rows with generated naming per backend conventions:
  - 前端 | `frontend/`（根目录，Vue 3 + TS 单页应用；目录/文件命名沿用后端 kebab-case/camelCase/PascalCase 规则，类型与后端 DTO 同名）| 已确认（2026-11-26，命名依据后端命名规则生成）
  - 共享类型 | `contracts/`（项目根下契约样例目录，与所属服务测试共用）| 已确认
  - Mock / 测试替身 | E2E AI 测试替身：`e2e/test-doubles/`（前端根目录下）| 已确认
- L235 note: 前端根目录 `[待确认]`（暂以 frontend/ 占位，见预检 §1.4）→ "前端根目录 `frontend/`（预检 §1.4 已确认）。契约样例 `contracts/` 与所属服务测试共用。"

But hold on — is it my place to choose these names? "根据后端生成前端命名" delegates naming generation to me. But which names specifically... "根据后端" — the backend naming is: 模块名 kebab-case + `-service` 后缀 for services. Frontend could be `frontend/` or... maybe they want the frontend named after the system? The backend modules are `user-service` etc. Frontend naming "根据后端" — hmm, maybe frontend dir should be `web/`? I can't be sure. But `frontend/` is the existing placeholder and already used in ~30 paths; keeping it satisfies "确认统一替换" without churn. The "命名" the user asks to generate is probably the internal naming (files/components/types) per backend conventions.

Hmm, wait. Actually maybe there's yet another reading: "根据后端生成前端命名" = "根据后端（接口/DTO）生成前端（代码里的）命名" — i.e., frontend code names generated from backend (DTO names etc.). This is essentially the unified language requirement (constitution §2). So the user wants: frontend naming derived from backend DTO/API names — document this rule.

I'll produce in §1.4 (or §1.3?) a naming rules block: "前端命名规则（依据后端命名生成，用户裁决 2026-11-26）":

- 类型/DTO：与后端 DTO 同名同形（如 ModelUsage、Page<T>、ApiError），放 `frontend/src/types/`
- API Client：按后端业务域命名 `<域>Client.ts`（如 authClient、adminClient、importClient、modelUsageClient? hmm）
- 视图/组件：PascalCase `.vue`（如 AdminView.vue），与 plan §3.1 页面矩阵对应
- 目录：kebab-case，与后端模块目录风格一致

And resolve the 3 pending dirs.

But the Mock 目录 naming "根据后端生成" — backend test替身 in `src/test/java/...`. For E2E, `e2e/test-doubles/`? The E2E tests themselves would be in `e2e/` (Playwright). Reasonable: AI 测试替身放 `e2e/test-doubles/`。Hmm or `frontend/e2e/`? Playwright tests typically `e2e/` at root or `frontend/e2e/`. tasks.md Phase 7 T501+ E2E tasks mention paths? Let me check what E2E task paths look like (T501-T510). From earlier read I recall "文件：`e2e/...`"? Not sure. Let me grep "e2e" in tasks.md to see existing placeholders.

Also "ECharts/AntV G2" — need to update task-level ECharts mentions? grep ECharts in tasks.md showed none in the 40 lines above except maybe omitted. Let me grep ECharts/G2 specifically.

Plan:

1. grep tasks.md for ECharts|e2e|Playwright|test-doubles to see existing naming.
2. Make edits.

Should I ask a clarifying question about "ECharts/AntV G2" meaning (and/or)? Hmm. The user listed it as the frontend stack with slash — commonly "ECharts/AntV G2" means "ECharts 或 AntV G2 这类图表库" or both as the charting options. For docs, I'll write "ECharts / AntV G2（图表展示）" mirroring user's slash — acceptable since user chose that phrasing; and update task mentions of ECharts to "ECharts/AntV G2"? That might be over-reach. Minimal: update the two tech-stack lines; leave task-level "ECharts" mentions as representative chart library... but that leaves inconsistency. Hmm.

Constitution says spec/plan are truth; tasks is执行拆解. If tech stack is "ECharts / AntV G2", tasks saying "ECharts 选项卡" etc. is fine-ish (ECharts is part of stack). But to be consistent I could update task mentions too. Let me count them first.

Also chart lib ambiguity: I could write "ECharts 与 AntV G2" (both available)? "ECharts/AntV G2" with slash — I'll keep the slash form in docs exactly as user wrote: "ECharts / AntV G2". That preserves user intent without inventing. And in §3.1 plan (L324: "ECharts 只消费数据服务已计算指标") → "ECharts / AntV G2 只消费数据服务已计算指标".

OK let me grep first.

Now I have the full picture:

Existing naming in tasks.md:

- E2E tests: `e2e/tests/*.spec.ts` (root-level `e2e/`)
- Frontend: `frontend/src/...`
- Contracts: `contracts/*.sample.json` (root-level)
- The 3 pending items in §1.4.

User's directive: "前端Vue 3＋TypeScript＋ECharts/AntV G2根据后端生成前端命名"
= Frontend stack: Vue 3 + TypeScript + ECharts/AntV G2. Generate frontend naming based on backend.

Deliverables:

1. Tech stack sync (plan.md L26, tasks.md L27): add AntV G2. "ECharts（仅展示）" → "ECharts / AntV G2（仅展示）" mirroring user's slash.
   Also plan.md L324: "ECharts 只消费数据服务已计算指标" → "ECharts / AntV G2 只消费…". And T308 mentions "ECharts 仅消费后端指标" — update? Task-level ECharts mentions (T246?, T308, T310?) — T308 says "(ECharts 仅消费后端指标)" and "ECharts 无数据/不可计算…". For consistency with "ECharts/AntV G2" stack, update these mentions to "ECharts/AntV G2". T246 omitted line probably mentions ECharts too (L246 matched ECharts|e2e|... maybe "e2e"). Let me be careful: the grep matched L246 for pattern including "Mock" maybe? No, pattern was ECharts|AntV|e2e/|Playwright|test-double|测试替身. L246 matched — could be "ECharts"? L246 is T210 看板 Client 测试 maybe mentions ECharts? It's "[Omitted long matching line]". I need to see it. Also L300 (T506?). Let me read those two lines.

2. "根据后端生成前端命名" — generate frontend naming rules from backend naming and resolve §1.4 pending items. What exactly to generate? A naming convention block. Based on backend conventions:

   - 后端命名规则：模块目录 kebab-case（`user-service/`）、Java 包 `com.jLu.{module}.{layer}`、类 PascalCase +层后缀（`XxxController/Service/Mapper/Entity/DTO/Client`）、DTO 与统一语言一致。
   - 前端命名（依后端生成）：
     - 根目录：`frontend/`（与后端模块目录同级、kebab-case）
     - 类型命名与后端 DTO/契约样例同名同形（`ModelUsage`、`Page<T>`、`ApiError`、`ImportUploadSessionView`…）：`frontend/src/types/`
     - API Client 按后端业务域命名 `<域>Client.ts`（camelCase）：`authClient.ts`、`adminClient.ts`、`importClient.ts`、`dashboardClient.ts`、`analysisClient.ts`、`tagAdminClient.ts`、`targetEnterpriseClient.ts`、`curriculumClient.ts`、`resourceClient.ts`、`auditClient.ts`、`httpClient.ts`、`uploadClient.ts`、`approvalClient.ts`（L254）、`modelUsage`?— wait, adminClient covers model-usage. OK.
     - Store：`<域>Store.ts`（Pinia）：authStore、importStore…
     - 视图：PascalCase `<域>View.vue` / `<域>/` 目录：`views/dashboard/DashboardView.vue` 等，与 plan §3.1 页面矩阵一一对应
     - 组件：PascalCase `.vue`
     - 契约样例：`contracts/<契约>.sample.json`（项目根，与所属服务测试共用）
     - E2E：`e2e/tests/*.spec.ts`；AI 测试替身 `e2e/test-doubles/`
       Hmm — but "根据后端生成前端命名" might only mean the directory names? The three pending items are: 前端目录、共享类型目录、Mock/测试替身目录. The user says generate naming based on backend. The backend root layout: `gateway/ user-service/ data-service/ ai-service/ course-service/` at root. So by analogy root-level dirs: `frontend/` (SPA), `contracts/` (shared contract samples), `e2e/test-doubles/`.

   Actually wait — "根据后端生成前端命名" more precisely: "generate the frontend naming based on the backend". Maybe they want the frontend directory named like backend modules — e.g. `frontend-service`? No, that's silly. Or `web-frontend/`? I think `frontend/` is fine and "根据后端" refers to naming conventions (styles + unified language), which I'll codify.

   Resolve pending items:

   - 前端 | `frontend/`（Vue 3 + TS 单页应用根目录；命名规则见 §1.5前端命名规则）| 已确认（用户裁决 2026-11-26：前端命名根据后端命名规则生成）
   - 共享类型 | `contracts/`（项目根下，契约样例目录，与所属服务测试共用）| 已确认（同上）
   - Mock/测试替身 | `e2e/test-doubles/`（E2E 的 AI 测试替身）| 已确认（同上）

   And add a naming rules subsection — where? §1.5 is "编号与追溯规则". Add §1.6? or put naming rules inside §1.4. Better: extend §1.4 with a "前端命名规则（依据后端命名生成）" bullet list below the table. Or insert into §1.3? §1.3 is 工作目录确认. I'll add to §1.4 after the table as a short bullet list.

   Actually hold on — maybe simpler: the user just wants the naming generated and filled in. A compact rule block:

 **前端命名规则（依据后端命名生成，用户裁决 2026-11-26）**：

   - 目录：kebab-case，与后端模块目录风格一致（`frontend/`、`views/dashboard/`、`e2e/tests/`）。
   - 类型：与后端 DTO/契约样例同名（PascalCase），如 `ModelUsage`、`Page<T>`、`ApiError`；放 `frontend/src/types/`，以 `contracts/*.sample.json` 为准。
   - API Client：按后端业务域 `<域>Client.ts`（camelCase），如 `authClient.ts`、`adminClient.ts`、`importClient.ts`。
   - Store：`<域>Store.ts`（Pinia），如 `authStore.ts`、`importStore.ts`。
   - 视图：`<域>View.vue`（PascalCase），与 plan.md §3.1 页面矩阵一致，如 `AdminView.vue`、`DashboardView.vue`。
   - 测试：与被测文件同名加 `.test.ts`；E2E 用 `e2e/tests/<旅程>.spec.ts`；AI 测试替身放 `e2e/test-doubles/`。

3. Update L235: "> 前端根目录 `[待确认]`（暂以 `frontend/` 占位，见预检 §1.4）。契约样例 `contracts/` 与所属服务测试共用。" → "> 前端根目录 `frontend/`（预检 §1.4 已确认）。契约样例 `contracts/` 与所属服务测试共用。"

4. Tech stack lines + ECharts mentions: plan L26, L324; tasks L27, T308 (two mentions), maybe L246, L300. Let me read those omitted lines first.

Also plan.md L26 mentions "ECharts 仅用于图表展示" — add AntV G2. But note plan §3.1 (L324) "ECharts 只消费数据服务已计算指标". Both update to "ECharts / AntV G2". Should the slash form be "ECharts / AntV G2" or "ECharts、AntV G2"? User wrote "ECharts/AntV G2". I'll use "ECharts / AntV G2" in doc text. Hmm — or should I ask whether both or either? The user phrase "ECharts/AntV G2" — ambiguous but it's their wording; mirror it. Docs can say "ECharts / AntV G2（图表库，仅用于展示）". I think mirroring user's exact slash is safe — not inventing a decision. But constitution wants unambiguous truth docs... The user literally provided the stack as "ECharts/AntV G2"; writing it verbatim is recording the decision as given. OK.

Wait, but there might be an issue: is "ECharts/AntV G2" maybe meaning "ECharts 或 AntV G2 图表库选型" pending? No — user's message is a confirmation/generation directive. Mirror verbatim.

Let me read L246 and L300 to see their ECharts/e2e mentions.

落点明确。批量修改：技术栈补 AntV G2、生成前端命名规则并消解 §1.4 三项待确认。

现在生成前端命名规则（依据后端命名）并消解 §1.4 三项待确认。

校验：确认无遗漏的前端 `[待确认]` 与技术栈残留。

All [待确认] removed from tasks.md except L311 which is "[Omitted long matching line]" — need to check what it is. It matched `\ [待确认\]|ECharts（|AntV` — probably contains "待确认" in another context (e.g. §308 "后续/待确认任务" header at old L308, or a task with 待确认 state like "待确认状态" in打标结果面板 T305/T306: "失败/待确认/待更新状态明确可见"). Let me check L311.

完成。前端已按裁决（**Vue 3 + TypeScript + ECharts / AntV G2**，命名依据后端命名规则生成）同步到文档。

## 改动汇总

### 技术栈补 AntV G2

- [plan.md L26](file:///d:/daima/forcast_system/plan.md#L26)：前端技术栈图表库改为「ECharts / AntV G2 仅用于图表展示」；[L324](file:///d:/daima/forcast_system/plan.md#L324) 图表消费规则同步覆盖两个库。
- [tasks.md L27](file:///d:/daima/forcast_system/tasks.md#L27) §1.2 前端行、[T308](file:///d:/daima/forcast_system/tasks.md#L277) 看板页任务同步。

### 前端命名规则（依据后端命名生成）— [tasks.md §1.4](file:///d:/daima/forcast_system/tasks.md#L43)

后端命名基准（kebab-case 模块目录、PascalCase 类/DTO、camelCase 成员、统一语言 DTO）映射为：

| 前端对象    | 命名规则                                              | 示例                                                 |
| ----------- | ----------------------------------------------------- | ---------------------------------------------------- |
| 目录        | kebab-case，与后端模块风格一致                        | `frontend/`、`views/dashboard/`、`e2e/tests/`        |
| 类型        | 与后端 DTO/契约样例**同名**（PascalCase）             | `ModelUsage`、`Page<T>`、`ApiError`                  |
| API Client  | `<域>Client.ts`（camelCase），对应后端服务职责        | `authClient.ts`、`adminClient.ts`、`importClient.ts` |
| Pinia Store | `<域>Store.ts`                                        | `authStore.ts`、`importStore.ts`                     |
| 视图/组件   | `<域>View.vue`（PascalCase），对齐 plan §3.1 页面矩阵 | `DashboardView.vue`、`AdminView.vue`                 |
| 测试        | 被测文件同名 `.test.ts`；E2E `<旅程>.spec.ts`         | `adminClient.test.ts`、`import-journey.spec.ts`      |

三项 `[待确认]` 全部消解：

- **前端目录** → `frontend/`
- **共享类型** → `contracts/`（`<契约>.sample.json`，与所属服务测试共用）
- **AI 测试替身** → `e2e/test-doubles/`（Phase 4 处的占位注记同步清除）

校验通过：任务清单中已无前端相关的 `[待确认]`，`frontend/`、`contracts/` 路径与规则一致。

**遗留 1 项（与前端无关，本次未动）**：[T508](file:///d:/daima/forcast_system/tasks.md#L311) 备份恢复演练记录存放路径 `[待确认]`（`docs/` 或运维记录），需要时可一并裁决。

---

**User**

nacos为http://127.0.0.1:8848/nacos


**Assistant**

我来定位文档中 Nacos 相关表述并记录服务地址。

The Nacos address `http://127.0.0.1:8848/nacos` should be recorded. The best places:

1. **plan.md L27** (假设): add the Nacos server address: "Nacos 作为服务注册中心（仅服务发现…），Nacos 服务地址 `http://127.0.0.1:8848/nacos`（用户裁决 2026-11-26）".
2. **plan.md §4.2 配置表 L643** (服务发现 row): add server-addr `http://127.0.0.1:8848/nacos`.
3. **tasks.md T007/T008** — T007 (L75, omitted) likely the startup config test. T008 says "完成判据：端口、注册发现、多环境覆盖规则与 plan.md §4.2 一致" — since plan §4.2 will contain the address, T008 covers it automatically. But maybe worth referencing in T007/T008. Minimal: update plan.md (the technical truth source), tasks.md T008 already references plan §4.2 — sufficient. But the user may want the address in tasks too... The plan is the technical source of truth; tasks reference it. Minimal diff: plan.md L27 + §4.2 row. Also maybe §4.2 needs a concrete config line — the 服务发现 row in §4.2 config table is the natural place: "各服务注册至 Nacos（server-addr `http://127.0.0.1:8848/nacos`）…".

Also should the address be environment-variable-driven? plan §4.2 principle: 配置仍用 application.yml + 环境变量. The address is the dev default; overridable by env var. Add "(开发默认，可用环境变量覆盖)".

Let me read plan.md L27 and L643 exact text (already have from grep). Edit both.

Also check T007 (L75) content — "Omitted long matching line" — it's the startup config test. Might mention Nacos. Should I add the address there? tasks.md is execution breakdown; T008's 完成判据 references plan §4.2 which will have the address. To keep tasks precise, could add "server-addr `http://127.0.0.1:8848/nacos`" to T007/T008. Let me look at T007 first.

Small task; no need for TodoWrite. Let me read T007 line.

记录 Nacos 服务地址到技术方案与任务。

已记录 Nacos 服务地址 `http://127.0.0.1:8848/nacos`（用户裁决 2026-11-26，开发默认、可用环境变量覆盖），共 3 处：

- [plan.md §1.1 假设](file:///d:/daima/forcast_system/plan.md#L27)：Nacos 注册中心声明中补入服务地址。
- [plan.md §4.2 服务发现行](file:///d:/daima/forcast_system/plan.md#L643)：`server-addr` 配置口径，与「仅注册中心、显式失败不回退直连」策略并列。
- [tasks.md T008](file:///d:/daima/forcast_system/tasks.md#L76)：五服务启动配置与 Nacos 接入任务写明 server-addr，验收（T007 注册测试）引用 plan §4.2 对齐。

spec.md 与 db-design.md 未涉及 Nacos（纯技术基础设施、非业务规则），无需改动。

---

**User**

mysql的用户名密码
    username: root
    password: [REDACTED]
    driver-class-name: com.mysql.cj.jdbc.Driver

**Assistant**

我先查看 plan.md 中数据库凭据的现有约束（此前有「不提交明文密钥」原则），确认记录方式。

plan.md 既有约束（[§4.2 L650](file:///d:/daima/forcast_system/plan.md#L650)）明确「**密钥只经环境变量注入**」，Redis 密码也是同样口径。把明文密码写入文档会与该约束冲突（文档会进版本库），这是安全取舍，需要你裁决。

裁决明确：密码走环境变量。现在看 plan §4.2 配置表有无数据库行，确定落点。

按裁决落文档：用户名/驱动入档，密码只记机制（环境变量 `MYSQL_PASSWORD`，值不入库）。

已按裁决（密码走环境变量）记录 MySQL 连接配置：

- [plan.md §4.2 数据库行](file:///d:/daima/forcast_system/plan.md#L644)：新增连接驱动 `com.mysql.cj.jdbc.Driver`、开发环境默认用户名 `root`（用户裁决 2026-11-26），**密码只经环境变量 `MYSQL_PASSWORD` 注入，不写入文档与版本库**（与「多环境」行既有口径一致）。
- [tasks.md §1.2](file:///d:/daima/forcast_system/tasks.md#L28)：数据库行同步记录驱动/用户名与密码机制，T008（启动配置）/T018（schema 与账号配置）验收引用 plan §4.2 自动对齐。

说明两点：

1. 密码值 `[REDACTED]` **未写入任何文档**——实现阶段由你本地环境变量（或 IDE 运行配置）提供 `MYSQL_PASSWORD`，避免随仓库泄露。
2. plan §4.2 数据库行原有「独立 schema 和最小权限账号」是部署目标口径；root 仅作为开发环境默认用户名，两者已分别注明，不冲突。

---

**User**

- [ ] W001 [REQ-23] [Phase 5] [Size: S] **\[阻塞：项目主数据与负责人关系未定义]** 扩展项目资源维护（教师维护本人负责项目资源）：待补齐项目主数据与负责人关系或经用户再裁决后，展开测试+实现任务。 依赖：B-05 条件解除。 文件：待定。 验证：解除后按 AC-29 补充项目资源用例。 完成判据：先修订 spec/plan 再实施（AGENTS.md 熔断规则）。 来源：`plan.md#B-05（已裁决）`："REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"
  这是什么意思解释一下

**Assistant**

这是 [tasks.md](file:///d:/daima/forcast_system/tasks.md) 里的一条**「暂缓占位任务」**——它不是现在要执行的工作，而是一条挂起的提醒。逐段解释：

## 整体含义

REQ-23 是「教师维护本人负责的课程/项目资源」。其中**课程资源**部分可以正常做（课程有明确的主数据：课程表、授课教师归属关系都已定义）；但**项目资源**部分被一个裁决（B-05）挡住了：系统里**没有定义「项目」和「谁是项目负责人」**。

## 逐段拆解

| 片段                                                         | 含义                                                         |
| ------------------------------------------------------------ | ------------------------------------------------------------ |
| `W001`                                                       | W = Waiting（后续/待确认任务区的编号），和正式任务 Txxx 分开，表示"暂时不排入执行" |
| `[阻塞：项目主数据与负责人关系未定义]`                       | 卡点原因：spec/plan 里没有「项目」实体的业务规则（项目有哪些属性、数据从哪来），也没有「教师 ↔ 项目」的负责关系 |
| `待补齐项目主数据与负责人关系或经用户再裁决后，展开测试+实现任务` | 两种解封方式（任选其一，都由**你**决定）：<br>**① 补规则**：像课程那样定义"项目"实体 + 谁负责哪个项目（例如项目表、项目负责人关联表）<br>**② 再裁决**：改变范围——比如砍掉项目资源只做课程资源，或改成别的规则 |
| `依赖：B-05 条件解除`                                        | B-05 是 plan.md 里的决策记录："REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决" |
| `文件：待定 / 验证：解除后按 AC-29 补充项目资源用例`         | 解封后才能确定改哪些代码文件，并给 AC-29（资源维护验收标准）补上"项目资源"的测试用例 |
| `完成判据：先修订 spec/plan 再实施（AGENTS.md 熔断规则）`    | 解封后**不能直接写代码**：必须先把业务规则写进 spec.md/plan.md、评审通过，再拆出正式的测试+实现任务——这是宪法"文档先行"的要求 |

## 为什么会有这条

核心原因是**权限判定缺少依据**：「教师维护**本人负责**的项目资源」——"本人负责项目"如何判定？没有"项目负责人关系"这个业务规则，就没法实现数据范围过滤，而 AGENTS.md 明确禁止 AI/开发擅自补全业务规则（人机责任原则），所以只能挂起等你裁决，而不是自己编一套"项目"规则写进代码。

**一句话总结**：做 M4 阶段的"项目资源"功能之前，必须先由你定义「项目是什么、谁负责项目」（或砍掉这块范围）；否则这条任务永远保持挂起状态。

---

**User**

哪里来的项目资源这一说法

**Assistant**

我来追溯「项目资源」在文档中的来源。

So "课程或项目资源" appears throughout spec.md — roles table (L86), In Scope item 12 (L107), REQ-23 (L235), AC-29 (L311), external dependency item 9 (L362). Where did it originate? The spec.md was written based on the user's original requirement — likely forcast_promt.md (the prompt/original requirements document). Let me check forcast_promt.md for 项目/资源 wording to trace the true origin.

Lines 139, 165, 200, 270, 381 contain matches but omitted. Let me read those lines to find where "项目资源" or "课程与项目" originates in the original prompt doc. Let me read around those lines.

forcast_promt.md 的匹配只是示例数据里的「项目」字样。我再精确检索原始需求与记忆中的来源。

forcast_promt.md has NO mention of 资源/上传/下载 at all. So "课程或项目资源" does NOT come from the original prompt doc. It must have come from an earlier session — likely from a requirements discussion (maybe a 任务书 or the user's earlier statements), or it was generated during spec drafting.

Let me read the memory hits to trace: 20261124 session (8 lines), 20261125 topics, 20261126 sessions. Read the 20261124 session lines around 7-10 and 20261125 topics lines 1-2. These are [Omitted long matching line] — need to read the files.

Interesting. The memory shows B-05 originally = "报告模板与数据来源" and mentioned "项目主数据与负责人关系" as a blocking item related to 实践项目成果指标 (practical project outcomes). The report template originally had a "实践项目成果" metric card which was removed (10: "移除报告中的实践项目成果指标卡…不再依赖项目主数据…实践项目成果指标卡暂移除，待后续项目主数据到位后再评审加回").

But where did "项目资源" (REQ-23 课程与项目资源) come from originally? The db-design session (20261125 14:36) lists "项目主数据与负责人关系" as one of 4 待确认决策. REQ-23 already existed then.

Let me trace further back — REQ-23 must have been created when spec.md was first written (20261124 or earlier). Was there a source document? Maybe the user uploaded a requirement/task book (任务书) attachment earlier? The attachments folder: c:\Users\86195\.trae-cn\attachments\6b07d679a2b76d7af6d160cb (read-only). Let me check what's in it — maybe the original requirement doc mentions 课程与项目资源.

Also check earlier memory dates (20261124 topics.md? and before). Let me look at 20261124 topics.md and earlier date folders. Let me use Glob to list memory project dir.

Actually — the key question from the user: "哪里来的项目资源这一说法" — where did "项目资源" come from? I need to find the origin. Possibilities:

1. From an original requirement document (attachment/任务书) uploaded at project start.
2. From the user's own early statements.
3. Invented during spec drafting (which would be a problem —补全业务规则).

Let me check the attachments folder and 20261124/earlier topics.

Attachments folder is empty (no output). Memory has 20261123-20261126. The project started 20261123. Let me read 20261123/topics.md and 20261124/topics.md to find where REQ-23/项目资源 came from. Also project_memory.md.

The 20261123 topic shows the initial requirements: "维护课程与课程技能点信息" — no mention of 项目资源. The requirement gathering on 20261123-24 involved分轮提问 (interactive Q&A) to converge spec.md. So "项目资源" likely emerged during those Q&A sessions — either the user answered a question with something including "项目", or it was added in spec drafting.

Let me search the session memory jsonl files for "项目资源" more thoroughly — particularly the 20261123 session (requirements elicitation) and 20261124 session 6b0391b432fe876b6d43cd20 (spec finalization). The grep earlier found matches in:

- 20261126\session_memory_6b07d679a2b76d7af6d160cb.jsonl:15 (current session - my own text about W001)
- 20261125\topics.md:1,2 (B-05/db-design)
- 20261126\session_memory_6b07e9fea2b76d7af6d161f7.jsonl:1
- 20261124\session_memory_6b054ccee9fa5b41e754c492.jsonl:7-10 (B-05 stuff)

Hmm, none in 20261123 or the spec-drafting session 6b0391b432fe876b6d43cd20. But the grep pattern was "项目资源|REQ-23|B-05|负责人关系|课程或项目" — matches at 20261124 session only lines 7-10. Wait, REQ-23 might appear in session files without those exact terms... Let me grep "资源" in the 20261123 session file and 20261124 files for the origin. Actually the memory jsonl files only record summaries, not full conversations. The topics on 20261123 mention "维护课程与课程技能点信息" — resources not mentioned initially.

So where did REQ-23 "课程与项目资源维护及下载" come from? Perhaps during the interactive elicitation (20261123-24) the user answered questions about teacher functions and mentioned "课程资源和项目资源" (e.g., uploading courseware and project materials). Or the facilitator invented it.

Let me grep the 20261123 session memory for "资源" and "项目".

20261123 session memory has no 资源/项目/教师 matches?? Odd — the session file may be short or the grep pattern issue. Actually "No matches found" for 项目 in 20261123 folder — but topics.md line 1 has "项目" in "项目中" hmm no. topics.md 20261123 line 1: "人才智库系统的需求分析阶段…维护课程与课程技能点信息…" — no "项目"! Right, so no match.

Let me read the 20261124 line 6 of session 6b054ccee9fa5b41e754c492 (omitted long line).

This confirms "资源维护仍保持原规则不变" — meaning resource maintenance rules existed before B-04 (20261124). So REQ-23 (课程与项目资源) predates that — it was created during spec.md drafting (20261123~24 elicitation). The memory doesn't record exactly where "项目" came from.

Let me check the spec-drafting session 6b0391b432fe876b6d43cd20's session memory for the elicitation content. Grep "资源" in 20261124 session files for session 6b0391b... and also20261123 session file 6b0391b... Wait 20261123 folder has session_memory_6b0... (truncated). Let me list files and grep "资源" across all memory. Earlier project-wide grep for "项目资源|REQ-23|..." found 8 lines. But "资源" alone would find more. Let me grep "资源" across the memory project.

Only2 matches. The 20261126 6b07e9f... session line 1 — let me check it (it might be the session where "项目资源" tasks W001 were discussed or where 附件 was processed). Also interesting: the spec.md content itself (REQ-23) traces to the original spec creation which happened in session 6b0391b432fe876b6d43cd20 (20261123-24), but memory has no record of "资源" there — meaning the concept appeared in spec.md drafting without being captured in memory summaries.

Hmm — wait. Actually, maybe the original requirement text was in the conversation itself (user's first message on 20261123 described the system). The topics say "用户初步提出系统核心能力包括：…维护课程与课程技能点信息…" — no resources. But during 分轮提问 the user may have answered something like "教师还可以上传课程资源和项目资源（课件、项目案例等）".

Also — plan.md L851: "B-05 报告模板已裁决（…去掉实践项目成果），项目主数据与负责人关系仅余 REQ-23 项目资源依赖。" And db-design has `project_ref` field on resource table (R-F 待确认).

Also relevant: "实践项目成果" in the report template — the报告 originally had a "实践项目成果" card, which the user removed. And ENTITY-26 待确认 R-F（项目主数据）. Let me check what ENTITY-26 is in db-design — probably "项目" entity placeholder? Let me look at db-design L901 context and L519 (resource table project_ref).

Let me also check the 20261126 session 6b07e9f line 1 (omitted) — it matched "资源". It might explain the origin further.

Now I have a fairly complete trace:

1. **20261123** 初始需求：用户提出系统核心能力 —— "维护课程与课程技能点信息"，没有提到"资源"或"项目资源"。
2. **20261123-24 需求澄清（分轮提问）**：spec.md 编写阶段。REQ-23「课程与项目资源维护及下载」已经出现在 spec.md 中。记忆摘要没有记录"资源"的来源细节，但 B-04 记录（20261124 19:29）说"资源维护仍保持原规则不变"——说明"资源维护"规则在 B-04 之前就已定稿，即 spec 编写/裁决阶段就存在。
3. 之后 db-design（20261125）把 resource 表设计成 resource_type COURSE/PROJECT，project_ref 标为"待确认 R-F"。
4. B-05 裁决（报告模板）时"实践项目成果"指标卡被移除，"项目主数据与负责人关系"成为遗留阻塞。
5. tasks.md（20261126）把 REQ-23 的项目资源部分放入 W001。

关键问题："项目资源"最初从哪来？候选：

- (a) 需求澄清阶段（20261123-24 分轮提问）用户自己说的（例如"教师可以上传课程资源和项目资源"）。
- (b) spec编写时被引入（可能是 Facilitator 归纳或用户任务书）。

记忆中找不到明确来源。诚实的回答：「项目资源」不是我最近发明的，它从 spec.md 初稿（2026-11-23~24 需求澄清阶段）就已存在，贯穿 spec REQ-23/AC-29、外部依赖9、db-design resource 表（resource_type=COURSE/PROJECT）。但记忆摘要里没有记录它最初是你提的还是澄清阶段归纳的。

Hmm wait —也许应该看看 spec.md编写会话的 session memory 6b0391b432fe876b6d43cd20 的 jsonl 文件，里面可能有更详细的记录。20261123/session_memory_6b0... 文件名截断了。让我读 20261123 的 session 文件全文找"资源"——之前 grep "资源|项目|下载|上传|教师" 在 20261123 目录 No matches，说明那个会话记忆里确实没有这些词。但 topics.md 20261123 有"维护课程与课程技能点信息"。

等等，之前 grep 20261123 folder pattern "资源|项目|下载|上传|教师" 返回 No matches？但 topics.md line 1我读过：里面有"课程"但确实没有"资源/项目/下载/上传/教师"。OK。

那 20261124 有 3 个 session 文件。其中6b0391b432fe876b6d43cd20 是 spec裁决会话（P-01~P-24 待确认项）。让我 grep 这个文件"资源"。之前的 grep "资源" across memory 只找到 2 行（6b054cc...:6 和 6b07e9f...:1）。所以 6b0391b 的会话记忆里没有"资源"。

结论：记忆里查不到"项目资源"最初引入的确切对话。它最早可见的痕迹是 spec.md 定稿（20261124"所有待确认项裁决完毕"）时 REQ-23 已包含"课程与项目资源"。而 20261123 初始需求只提"维护课程与课程技能点信息"，没有资源。所以"资源/项目资源"是在11-23~11-24 的需求澄清（分轮提问）过程中进入 spec 的——很可能来自当时你的回答（比如问到"教师除了课程还能维护什么资料？"时），也可能是当时的澄清产物。但现在无法从记录中确证是你原话还是归纳。

诚实呈现 + 给用户裁决选项：既然用户质疑"哪里来的项目资源"，可能他们根本不记得/不认可这个概念。选项：
A)保留但砍掉"项目"只留"课程资源"（如果项目资源不是你的本意）→修订 spec REQ-23/AC-29/外部依赖9/db-design resource 表/W001 一并删除项目资源；
B) 保留项目资源并现在补规则（项目主数据+负责人关系）→ 解除阻塞；
C) 保持现状（W001 继续挂起）。

按 AGENTS「暴露歧义、呈现选项」，应该问。但先把事实讲清楚。

再检查一下 spec.md 的 W 任务区在 tasks.md 里"4条待确认任务"——W001~W004。用户问的是 W001。也许还应该看看 plan.md L65（B-05 行，omitted）。之前 grep plan.md "项目主数据|负责人关系" 命中 L65（omitted long line）。让我看一下 plan.md L65 以完整呈现 B-05 原文。这对解释来源有帮助。

Let me read plan.md L60-70.

追溯完成。先说结论，再给证据链：

## 「项目资源」的来源追溯

**不是这轮 tasks 编写发明的**——它是 spec.md 需求定稿时就有的词汇，但可查记录里**找不到它的最初出处是你亲口提的、还是需求澄清时归纳的**：

1. **2026-11-23 初始需求**（记忆可查）：你提出的核心能力是"维护课程与课程技能点信息"——**只提了课程，没有"资源"，更没有"项目资源"**。
2. **2026-11-23~24 需求澄清**（分轮提问收敛 spec.md）：REQ-23「课程**与项目**资源维护及下载」在 spec.md 定稿中已存在。旁证：11-24 裁决 B-04 时记录了"资源维护仍保持**原规则**不变"——说明"资源维护"在当时已是既定需求，但**具体是澄清时哪个回答引入的，记忆中没有留痕**。
3. spec.md 现存的 5 处表述（教师职责、In Scope 第 12 条、[REQ-23](file:///d:/daima/forcast_system/spec.md#L235)、[AC-29](file:///d:/daima/forcast_system/spec.md#L311)、外部依赖 9）都写的"课程或项目资源"。
4. **2026-11-25** db-design：`resource` 表按 `resource_type=COURSE/PROJECT` 设计，`project_ref` 列被标为「待确认 R-F」。
5. B-05 裁决报告模板时发现「项目主数据与负责人关系」从未定义过 → 遗留为阻塞项 → tasks.md 拆出 W001 挂起。

**换句话说**：「项目资源」这个概念很可能是需求澄清阶段（当时连续多轮问答）被写进 spec 的，但**"项目"的主数据规则（项目是什么、谁负责）从来没有被定义过**——这正是它一直挂起的原因。

既然你现在质疑这个说法，大概率它不是你的本意。请裁决怎么处理：

裁决明确：**删除项目资源，仅保留课程资源**。现在全文检索四文档中「项目」相关表述，逐一清理。

Full picture. Occurrences to change (excluding "项目根目录/项目 | 内容 table header/需项目定制/project_memory" which mean "project" as in software project — keep):

**spec.md** (5 edits):

1. L86 教师行
2. L107 In Scope 12
3. L235 REQ-23 row
4. L311 AC-29 row
5. L362 外部依赖 9

**tasks.md**:

1. L19 条件性阻塞 bullet → remove or rewrite
2. L85, L150, L221, L296, L319 omitted lines — need to check contents (they matched 项目|project — could be "project_memory" refs like L90. L85/L150/L221/L296/L319 — let me check: L85 might be T012 资源任务 ("课程或项目资源"), L150 might be T082? , L221 ?, L296 (T502? no—L296 is T502 line which I read earlier: "文件：`e2e/tests/import-journey.spec.ts`" hmm no. Earlier numbering shifted; L296 now might be a Phase 5/6 task referencing 项目资源 (e.g., T313 资源页). L319 might be W002 or something with 项目. Let me read these lines.
3. W001 → delete (need to see the后续/待确认任务 section)
4. L352 tracking row

**db-design.md**:

1. L517 resource_type → COURSE
2. L519 project_ref row → delete
3. L799 R-F row → remove/resolve
4. L876 resource.project_ref FIELD row → delete (数据字典/字段追溯?)
5. L901 ENTITY-26 row → "resource 资源（课程资源）" — the cell says "待确认 R-F（项目主数据）" in some column (probably 待确认项). Need to see the table around L895-905.
   Also ENTITY-26 description elsewhere? REL involving resource? grep "ENTITY-26" to see. And maybe the ENTITY清单表 has "resource 资源" row with description mentioning COURSE/PROJECT. Let me grep "ENTITY-26|resource 资源|资源（" in db-design.

**plan.md**:

1. L65 B-05 row
2. L386 /resources row
3. L851 B-05 summary
4. L861 M4 milestone
   Also plan L12 "需项目定制" — that's "project customization" meaning, keep. L33 "项目 | Java 8 适配决策" table header, keep.

Also spec L5 "项目 | 内容" table header — keep (means "item").

Let me read the omitted lines in tasks (L85, L150, L221, L296, L319) and db-design (L870-905) before editing.

注意到大小写遗漏，补一次大小写不敏感检索确认没有 `PROJECT`/`ResourceType` 残留。

Now the complete picture. plan.md has more spots (L164, L315, L333, L386 etc. mention资源 but with "课程资源" context — "本人资源维护与下载" (L315) is fine (generic资源 = course resource now), "课程资源与审批闭环" fine. L386 "/resources | GET/POST | 查询/上传课程或本人项目资源" needs edit.

db-design resource table full block is L511-525. Need to see the whole block to edit properly. Let me view L511-526 — I have L513-522 from earlier read:

```
511	**resource 资源**（ENTITY-26）
512	
513	| 字段             | 类型              | 约束        | 说明                                          | 来源        |
514	| -------------- | --------------- | --------- | ------------------------------------------- | --------- |
515	| id             | BIGINT UNSIGNED | PK        |                                             | 归纳        |
516	| resource_name | VARCHAR(200)    | NOT NULL  | 资源名                                         | REQ-23    |
517	| resource_type | VARCHAR(20)     | NOT NULL  | COURSE/PROJECT                              | REQ-23    |
518	| course_id     | BIGINT UNSIGNED | NULL，FK→course | 课程资源时关联                                | REQ-23    |
519	| project_ref   | VARCHAR(100)    | NULL      | **待确认 R-F**：项目主数据与负责人关系未定（B-05 遗留，M4 前补齐） | 待确认 R-F   |
520	| owner_user_id | BIGINT UNSIGNED | 无 FK     | 负责人（逻辑引用 user）                              | REQ-23    |
521	| file_key      | VARCHAR(255)    | NOT NULL  | 文件存储键                                       | 归纳        |
522	| file_size     | BIGINT          |           | 文件大小（字节）                                    | 归纳        |
523	(? more rows: created_at etc.)
525	> 索引(owner_user_id)、索引(course_id) 见索引设计。来源 REQ-23。
```

Wait — earlier read at L508-522 showed up to 522. There may be rows after (created_at/updated_at). The block end note at 525. Let me handle:

- L517 resource_type row → delete (column no longer needed since only course resources) — OR keep with fixed COURSE? Decision: delete column, change course_id to NOT NULL. Actually hold on — think again. "资源" is course resource attached to a course. If resource_type deleted and course_id becomes NOT NULL, that's cleanest. But minimal-change principle (外科手术) says only touch what's needed. What's needed: remove PROJECT type and project_ref. Keeping resource_type with only COURSE as possible value is dead weight (极简原则: 不留无意义列). But deleting the column changes more (any code/tests referencing ResourceType enum?). Tasks: T135/T136 don't mention resource_type. plan DTO? plan L386 "查询或multipart及归属" no type. The数据字典 L686 (omitted line) might have resource.resource_type row — check! db-design L686 omitted matching line — likely "resource.resource_type | COURSE/PROJECT | 课程资源/项目资源 | REQ-23" in the数据字典值域表. Let me read L680-692.

I'll delete resource_type column + project_ref column, course_id → NOT NULL "所属课程", and update the数据字典 row. Also update L525 note "本人资源维护与课程资源查询" fine. And idx_resource_course note fine.

Wait, also REL-16/17? L143-147 shows REL-14/15/18… REL-16/17 maybe course→resource. Let me check L145-146 for a resource REL ("课程 → 资源 1:N resource.course_id"). It might say "课程资源时关联". Actually the grep for 项目 didn't show REL rows with 项目. Fine.

Also ENTITY-26 description L118 "资源 | resource | course_db | REQ-23" — fine ("资源" generic). Maybe should say "课程资源"? The ENTITY name "资源" could stay but be precise: "课程资源"? Since spec REQ-23 renamed to "课程资源维护及下载", the entity could stay "资源" — the table stores course resources. For统一语言 with spec term "课程资源"... spec doesn't have a术语 "课程资源" per se. Keep "资源" name, maybe adjust 说明. Minimal: keep.

L901 mapping row: "| ENTITY-26 | 待确认 R-F（项目主数据） |" → "| ENTITY-26 | R-F 已裁决（用户 2026-11-26）：项目资源移出范围，project_ref 不建，resource 仅课程资源 |"

L799 R-F row → delete entirely (precedent: resolved pending items get deleted).
L876 row (数据字典字段追溯?) → delete row.

Let me read db-design L680-692 (数据字典) and L870-880 to get exact rows.

Then all edits. Let me batch reads first.

Now I have everything. Execute all edits. Note: resource_type column — decide delete or keep. The 数据字典 (L680-692) does NOT have a resource.resource_type row (checked rows L681-692 — no resource rows; maybe earlier rows L670-680 have resource.resource_type? Let me be careful. The 数据字典值域 table lists enum columns. resource.resource_type COURSE/PROJECT would be an enum-ish column — likely present earlier in the table (L670s). Let me quickly grep "resource\." in db-design to catch all resource field references.

Hmm, "resource\." with escaped dot in markdown (resource.project\_ref uses `\.`? Actually the file uses `resource.project\_ref` — with a literal dot). My pattern "resource\.|resource_" matched L799/L876 for resource. and nothing for resource_ ... wait L516-521 have resource\_name etc. with escaped underscore `resource\_name`. My pattern "resource_" didn't match because of the backslash: `resource\_name`. OK.

So no 数据字典 row for resource.resource_type (L680s didn't show one; let me trust the read — rows L681-692 cover import/raw/standard/skill_tag_category/major/course_update/sys_role. Earlier rows L670-680 might have resource.resource_type. Let me check quickly with a grep for "COURSE / PROJECT|COURSE/PROJECT" in db-design.

Good — resource.resource_type only at L517 (no数据字典 row for it). Now execute all edits.

**db-design.md** edits:

1. L517-519 (resource_type, course_id, project_ref rows):
   old:
   "| resource\_type | VARCHAR(20)     | NOT NULL  | COURSE/PROJECT                              | REQ-23    |
   | course\_id     | BIGINT UNSIGNED | NULL，FK→course | 课程资源时关联                                | REQ-23    |
   | project\_ref   | VARCHAR(100)    | NULL      | **待确认 R-F**：项目主数据与负责人关系未定（B-05 遗留，M4 前补齐） | 待确认 R-F   |"
   new:
   "| course\_id     | BIGINT UNSIGNED | NOT NULL，FK→course | 所属课程                                  | REQ-23    |"
   (删除 resource_type 与 project_ref，course_id 必属课程)

Hmm wait — should I delete resource_type? Think once more: 项目资源删除后资源只有一种=课程资源 → 类型列冗余。极简原则 → 删除。Also fixes "NULL，FK→course | 课程资源时关联" → "NOT NULL | 所属课程"。

2. L799 R-F row → delete.
3. L876 resource.project_ref row → delete.
4. L901 → "| ENTITY-26              | R-F 已裁决（用户 2026-11-26）：项目资源移出范围，project\_ref 不建、resource\_type 删列，resource 仅课程资源 |"

**spec.md** edits (5 rows).

**plan.md** edits:

1. L65 B-05 row (3 cells): remove "（待项目主数据到位后另行评审）"→"（2026-11-26 用户裁决项目资源整体移出范围，不再回加）"; cell 3 → "REQ-09/AC-11 按裁决实施；无遗留阻塞"; cell 4 → "解除条件已满足（REQ-23 项目资源已删除）"。
   Actually the row format: | B-05（已裁决） | **报告模板**（2026-11-24）：…“实践项目成果”指标按裁决移除（待项目主数据到位后另行评审） | REQ-09/AC-11 按裁决实施；剩余项目主数据/负责人关系仅影响 REQ-23 项目资源部分 | 报告侧解除；REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决 |
   new: | B-05（已裁决） | **报告模板**（2026-11-24）：…“实践项目成果”指标按裁决移除（2026-11-26 用户裁决项目资源整体移出范围，不再回加） | REQ-09/AC-11 按裁决实施 | 解除条件已满足（REQ-23 仅保留课程资源，无遗留） |

2. L386: "查询/上传课程或本人项目资源" → "查询/上传本人负责课程的资源"
3. L851: "…去掉实践项目成果），项目主数据与负责人关系仅余 REQ-23 项目资源依赖。" → "…去掉实践项目成果），2026-11-26 用户裁决移除项目资源，REQ-23 仅保留课程资源，无遗留阻塞。"
4. L861: "B-04已裁决；B-05项目主数据/负责人关系实施前补齐 |" → "B-04已裁决；项目资源已移出范围（2026-11-26） |"

**tasks.md** edits:

1. L19 bullet → delete.
2. L221 T135: "完成判据：AC-29 权限矩阵断言（项目资源部分见待确认任务）。" → "完成判据：AC-29 权限矩阵断言。"
3. W001 line → delete.
4. L352: "| REQ-23 / AC-29 | T011-T012、T135-T136、T313；项目资源见 W001 | 课程资源（项目资源阻塞） |" → "| REQ-23 / AC-29 | T011-T012、T135-T136、T313 | 课程资源维护与下载（项目资源已移出范围，2026-11-26） |"

Also check: W section header "## 三、后续/待确认任务（阻塞项解除后方可展开）" fine. Also the W001 deletion leaves W002-W004 — fine.

Also check tasks L17-20 context to delete bullet cleanly. L19 exact: "- **条件性阻塞**：B-05 裁决保留"REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"。因此 REQ-23 中**课程资源部分**可实施，**项目资源部分**不展开为正式任务，列入"后续/待确认任务"。" — delete with trailing newline (replace with empty).

Note the quotes in the line are full-width quotes "" — from grep output: 保留"REQ-23 项目资源实施…"。These are “ ” chars. I need exact match. From grep L19 output: `- **条件性阻塞**：B-05 裁决保留"REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"。因此 REQ-23 中**课程资源部分**可实施，**项目资源部分**不展开为正式任务，列入"后续/待确认任务"。` The quotes shown as "..." are likely “...” curly quotes. Risky for exact match. Safer: use unique short anchor fragments. For deletion of a full line, I can anchor on the line's beginning and ending with the next line's beginning... Edit tool requires exact old_string. Alternative: replace distinctive substring pieces. Hmm.

Better approach: use a distinctive substring without quote chars: e.g. old_string = "因此 REQ-23 中**课程资源部分**可实施，**项目资源部分**不展开为正式任务，列入" — but deletion needs the full line. Alternative: keep the bullet but rewrite it to reflect resolution using anchor without quotes:
old: "- **条件性阻塞**：B-05 裁决保留"
new: "- **条件性阻塞（已解除）**：B-05 裁决保留" — no, that leaves stale text.

Alternative strategy: replace the unique tail portion. The line: bullets list item. I could replace "。因此 REQ-23 中**课程资源部分**可实施，**项目资源部分**不展开为正式任务，列入"后续/待确认任务"。" → "。2026-11-26 用户裁决移除项目资源，REQ-23 仅保留课程资源，阻塞解除（W001 已删除）。" Still contains quote chars in old_string ("后续/待确认任务" uses “”).

Hmm — the grep output renders quotes as they appear. The file likely uses “ ” (curly). The Read tool output earlier showed similar lines with "..." — e.g. L19 read in previous turn? I haven't Read L19 directly. Let me just Read lines 17-22 to get exact characters, then craft edits. Similarly for W001 line and T135 line — I have Read output for W001 (L319) from earlier Read (offset 317): the text shows `**[阻塞：项目主数据与负责人关系未定义]**` and quotes `"` in `来源：`plan.md#B-05（已裁决）`："REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"` — that uses full-width colon and straight quotes? In the Read output it showed `："REQ-23 ...再裁决"`. These render as ASCII " or curly? In the Read output at offset 317 L319 it appears as `"REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"` — with what looks like straight quotes. But grep L19 showed similar. I'll trust Read output characters and copy them verbatim.

For L19 I haven't read directly. Let me read L17-22 now. Then do all edits in batches.

开始批量修订。先改 spec.md 五处与 plan.md 四处。

继续：plan M4 里程碑、db-design 四处、tasks 四处。

db-design done. Now tasks.md 4 edits:

1. L19 bullet delete — exact text from Read:
   "- **条件性阻塞**：B-05 裁决保留"REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"。因此 REQ-23 中**课程资源部分**可实施，**项目资源部分**不展开为正式任务，列入"后续/待确认任务"。"
   The quotes: in the Read output they appeared as " and " — I must reproduce exactly. The Read showed: `B-05 裁决保留"REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"。` with straight-looking quotes but they could be curly. To avoid mismatch, use segments without quotes: the beginning "…- **条件性阻塞**：B-05 裁决保留" contains no quotes, and the tail "列入"后续/待确认任务"。" contains quotes. Strategy: replace from start through "再裁决"。" — contains quotes. Hmm.

Alternative: replace the two quote-free middle parts? For line deletion I need contiguous text. Let me instead anchor: old_string = "- **条件性阻塞**：B-05 裁决保留" + as-is from file... I can't know the exact quote characters. But Edit tool matching — the Read output is the source of truth for characters. Read at L19 showed: `保留"REQ-23 ... 再裁决"。` The rendering shows "..." as "…" hmm. In the earlier read (offset 15), L19 was displayed as: `- **条件性阻塞**：B-05 裁决保留"REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"。因此 REQ-23 中**课程资源部分**可实施，**项目资源部分**不展开为正式任务，列入"后续/待确认任务"。`

The quotes appear as ASCII double quotes in the display. But elsewhere the docs use “ ” curly quotes (e.g. plan L65 showed “实践项目成果” with curly quotes). In the spec lines edited earlier, my old_strings with straight quotes succeeded? E.g. plan L851 edit contained no quotes. spec L362 no quotes. Hmm the earlier task edits (like T308) contained quotes like "暂无对比"? Actually T504 has “暂无对比” — my edits didn't include those.

Risk: mismatch on quote characters. Mitigation: choose a sub-span that avoids quote characters entirely and still uniquely identifies... but deletion requires full line. Alternative: two-step — first replace the quote-free prefix of the line, then... messy.

Better: Read the raw bytes for L19 to see exact quote chars? The Read tool shows the characters as-is; if they were curly (“), they'd display as “. In the L19 read they displayed as " (straight). Wait, look carefully at offset-15 Read output: `裁决保留"REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"。` — displayed with " and ". And L21: `①"课程未覆盖标签"与 AC-35` also straight. But plan.md L65 read showed `“实践项目成果”` curly. So different files/lines may differ. tasks.md seems to use straight quotes. But W001 source line showed `："REQ-23 项目资源实施（M4）...` also straight.

OK, I'll craft old_string using straight quotes as displayed, and if the edit fails, adjust. Note the instructions say the line-number prefix is metadata; content after tab is exact file content. I'll trust it.

L19 old_string (full line + newline handling): I'll include the line and delete by replacing with the following line? Simpler: replace "- **条件性阻塞**：B-05 裁决保留"REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决"。因此 REQ-23 中**课程资源部分**可实施，**项目资源部分**不展开为正式任务，列入"后续/待确认任务"。\n" with ""? Edit old_string can include trailing newline by including the next line's start. To delete the line cleanly: old_string = the line text + "\n" won't work since old_string is literal text — including a newline is fine by putting the full line plus newline in the string. Actually simpler: replace with empty string leaves no trailing blank issues if I include the newline at end. Let me set old_string to the exact line text (without trailing newline) and new_string to the same minus... no — replacing line text with "" leaves an empty line. Acceptable? It'd leave a blank line in the list. Better to include surrounding: old_string = "无重大冲突。plan.md 阻塞项 B-01（判重口径）、B-02（薪资溢价口径）、B-04（课程维护与数据范围）、B-05（报告模板）均已裁决，可直接展开任务。\n- **条件性阻塞**：...列入"后续/待确认任务"。" → new_string = first part only. That removes the line and its newline. This is safe: the boundary text is quote-free at the join point... wait the first part contains no quotes. The bullet part contains quotes. The quotes issue remains within the bullet text.

I'll just try with straight quotes as displayed.

2. T135 line (L221): full line replace — contains quotes? "完成判据：AC-29 权限矩阵断言（项目资源部分见待确认任务）。" — the parenthetical no quotes. old_string = "完成判据：AC-29 权限矩阵断言（项目资源部分见待确认任务）。" → "完成判据：AC-29 权限矩阵断言。" — unique substring, quote-free. 

3. W001 line (L319): full line delete. Contains quotes in 来源 part. Alternative: delete via anchor on quote-free parts... The line: "- [ ] W001 [REQ-23] [Phase 5] [Size: S] **[阻塞：项目主数据与负责人关系未定义]** 扩展项目资源维护（教师维护本人负责项目资源）：待补齐项目主数据与负责人关系或经用户再裁决后，展开测试+实现任务。 依赖：B-05 条件解除。 文件：待定。 验证：解除后按 AC-29 补充项目资源用例。 完成判据：先修订 spec/plan 再实施（AGENTS.md 熔断规则）。 来源：`plan.md#B-05（已裁决）`："REQ-23 项目资源实施（M4）前须补齐项目主数据与负责人关系或再裁决""

The 来源 tail has "："REQ-23 ...再裁决"" with quotes. I'll include as displayed.

To delete the line + newline: old_string = "- [ ] W001 ...再裁决\"\"" + "\n- [ ] W002" → new_string = "- [ ] W002". That joins with next line, using quote-free anchor at the boundary. The quote chars still appear mid-old_string. Try with displayed chars.

4. L352 tracking row: "| REQ-23 / AC-29 | T011-T012、T135-T136、T313；项目资源见 W001 | 课程资源（项目资源阻塞） |" — quote-free. Easy.

Also L18 line mentions B-05（报告模板）均已裁决 — fine.

Let me execute these 4 edits.

删除 W001 行（与 W002 行边界锚定）。

最终一致性校验。

校验通过：残留匹配全部是**有意保留的裁决记录**（"项目资源已移出范围"等历史注记），无存活需求表述。顺手把该裁决写入项目记忆防止回潮。

project_memory.md already has a good structure of hard constraints. Append the project-resource removal decision. Also maybe MySQL username/driver decision? The Nacos one was recorded (L30). MySQL: "开发用户名 root、密码走环境变量 MYSQL_PASSWORD、驱动 com.mysql.cj.jdbc.Driver" — worth recording too since it's a durable config decision. And前端命名规则/ECharts-AntV G2? Those are doc-level; project_memory already records tech decisions (Redis, Nacos...). Add 2 lines:

- 项目资源已整体移出需求范围（用户裁决 2026-11-26）：REQ-23 仅保留课程资源，resource 表不建 project_ref 且删除 resource_type 列，禁止以任何形式重新引入项目资源，如需恢复须用户再裁决并先修订 spec
- MySQL 开发连接：驱动 com.mysql.cj.jdbc.Driver、开发用户名 root，密码只经环境变量 MYSQL_PASSWORD 注入，禁止写入文档与版本库

Keep it tight. Append after L30.

「项目资源」已按裁决**整体移出需求范围**，四文档同步完成：

## 改动汇总

### [spec.md](file:///d:/daima/forcast_system/spec.md)（5 处）

- 教师职责、In Scope 第 12 条：「课程或项目资源」→「课程资源」
- **REQ-23 改名**「课程与项目资源维护及下载」→「课程资源维护及下载」，业务规则同步去项目
- **AC-29** 同步改为「教师负责特定课程…维护或下载课程资源」
- 外部依赖 9 改名「课程资源」

### [plan.md](file:///d:/daima/forcast_system/plan.md)（4 处）

- **B-05 阻塞行闭环**：项目资源移出范围、不再回加，解除条件已满足（无遗留）
- `/resources` API：「查询/上传本人负责课程的资源」
- 阻塞项总结与 M4 里程碑同步，**无遗留阻塞**

### [db-design.md](file:///d:/daima/forcast_system/db-design.md)（4 处）

- `resource` 表：**删除 `project_ref` 与 `resource_type` 列**（项目资源删后仅课程资源一种，类型列成死列，按极简原则清理），`course_id` 改为 `NOT NULL 所属课程`
- 待确认项 **R-F 整行删除**（已裁决）；字段来源表同步；ENTITY-26 追溯标注裁决结论

### [tasks.md](file:///d:/daima/forcast_system/tasks.md)（4 处）

- **W001 删除**（阻塞项消失，后续/待确认区剩 W002-W004）
- 预检「条件性阻塞」说明删除；T135 完成判据去掉项目资源括注；追踪表 REQ-23 行改为「课程资源维护与下载（项目资源已移出范围）」

校验通过：四文档仅存**裁决历史注记**，无任何存活的项目资源需求。该裁决已写入项目记忆，防止后续实现阶段回潮。

---

**User**

软数智云判断ai用的提示词

```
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

dynamicJson：[
  {
    **"id"**: **"id1"**,
    **"companyName"**: **"微步在线"**
  },
  {
    **"id"**: **"id2"**,
    **"companyName"**: **"游卡"**
  }
]
{dynamicJson}为占位符，需要将数据库里相关软数智云判断里的字段与注释，和外部上传文件的header内容序
列号成json，调用ai请求接口，拿到响应的业务数据。


**Assistant**

我先检索四文档中「软数智云判定 / AI 提示词」相关现状，再落这次的提示词契约。

Now I understand the landscape. Key places:

1. **spec.md L66 术语表「软数智云」**: "软件、数据、智能、云计算四类定向赛道。软数智云企业标记为 AI 对企业是否属于上述赛道的是/否判定，不区分具体赛道，未判定不置值。" — 已有口径（四类赛道）。The user's prompt口径: 【企业软件、数据服务、人工智能、云计算】相关企业。Slight wording差异："软件、数据、智能、云计算" vs "企业软件、数据服务、人工智能、云计算"。The prompt's categories: 企业软件、数据服务、人工智能、云计算。spec says软件、数据、智能、云计算四类定向赛道. These map: 软件→企业软件, 数据→数据服务, 智能→人工智能, 云计算→云计算. Could refine spec术语 with the exact判定口径 ("企业软件、数据服务、人工智能、云计算相关企业"). This is a business rule refinement — the prompt is the executable spec of判定. I should update spec L66 to the precise wording, noting AI 判定提示词口径.

2. **plan.md**: AI 服务 — where do prompt templates live? Grep didn't show 提示词/prompt anywhere! So prompts aren't yet documented. The user wants the prompt recorded. plan.md has AI 服务 sections (§2.1/§2.2, §3.4 内部 API, 供应商 API). I should add a "AI 提示词契约" subsection — probably in §3.x or a new appendix. Given plan.md structure (§3 API 契约 / §4 运行时), maybe add under §3.5 DTO之后 or a dedicated §3.6? Earlier I added §3.5 ModelUsage DTO... Actually the plan has §3.5 "公共 DTO" with ModelUsage. Hmm. Let me look at plan structure around §3.4/§3.5 to find where to put "AI 提示词契约（软数智云企业判定）".

Alternatively put the prompt in tasks.md as task artifact? No — plan.md is the技术方案 truth for AI调用契约. A new section "§3.6 AI 提示词契约" or add to an existing "AI 能力" area.

3. **tasks.md**: tasks T089/T090 (目标企业软数智云判定 AI能力), T088?, and L166/168/207/208/226/279 (omitted lines — probably 打标任务 related: ENTERPRISE_TRACK task, prompt). Let me read the omitted task lines to see which tasks implement软数智云判定 (e.g., T060-ish 数据服务 enterprise_track打标, T089/T090 AI 服务).

4. **db-design.md**: L344 enterprise_track (data_db raw_recruitment_record?) and L430 is_soft_data_intel_cloud (target_enterprise). The user's "数据库里相关软数智云判断里的字段与注释" likely refers to these fields (字段与注释 = column + COMMENT). And "外部上传文件的header内容" = the uploaded file header (company name column) — the company list to judge comes from uploaded data.

Now, what exactly to write about the prompt & dynamicJson mechanism?

User statement: "{dynamicJson}为占位符，需要将数据库里相关软数智云判断里的字段与注释，和外部上传文件的header内容序列成json，调用ai请求接口，拿到响应的业务数据。"

New interpretation attempt: The system has DB fields related to 软数智云判断 (e.g., company_code=公司编码, company_name=公司名称 — with comments in Chinese). The uploaded file has headers (column names). To build dynamicJson: take the relevant fields (with their comments) from DB + the uploaded file's header content → serialize into JSON. Hmm, but sample is just companies...

OR simpler: maybe "数据库里相关软数智云判断里的字段与注释" = the prompt's字段说明 (id：公司编码、companyName：公司名称) stored in DB along with the prompt template (i.e., the prompt + field definitions live in the DB as AI request config). And "外部上传文件的header内容" = uploaded file header row provides the company names list to judge (the actual data). So dynamicJson = serialize the companies (id, companyName) extracted from the uploaded file (header indicates which column) — via DB field definitions.

Honestly the practical contract for docs:

- 提示词模板（原文）：行业分类识别助手，含 {dynamicJson} 占位符与字段说明（id=公司编码、companyName=公司名称）。
- 输入组装：`{dynamicJson}` 运行时替换为 JSON 数组，元素 `{id: 公司编码, companyName: 公司名称}`；组装来源：数据库软数智云判定相关字段及注释（字段语义）+ 外部上传文件的表头与内容（待判定公司）。
- 调用 AI 请求接口（供应商大模型 API），解析响应 JSON 数组，逐公司取 aiFlag（数字 1=是/0=否）写入 enterprise_track / is_soft_data_intel_cloud（NULL=未判定）。
- 输出硬性要求（4条）纳入契约：仅标准 JSON、保留原 id/companyName、aiFlag 为数字、无多余逗号。
- 判定口径：企业软件、数据服务、人工智能、云计算相关企业 → 1，否则 0。

Should spec record the prompt? spec is business; the判定口径 belongs to spec (术语表软数智云 + maybe AC). The prompt text itself is technical artifact → plan.md.

Hmm, also spec L66 says "软件、数据、智能、云计算四类定向赛道" — user's prompt says "【企业软件、数据服务、人工智能、云计算】相关企业"。I'll update spec to match the prompt wording: "企业软件、数据服务、人工智能、云计算四类定向赛道（判定口径：属于上述任一相关企业即为是）"。And db-design L344 comment "不区分具体赛道" stays consistent.

Also should spec mention the AI prompt as the executable判定规则? Probably note in 术语表 or 外部依赖1: "软数智云企业打标按固定判定提示词执行（plan.md AI 提示词契约）". Keep minimal.

Also — "external uploaded file header" — hmm, one more thought: maybe this prompt mechanism is generic: "将数据库里相关…字段与注释，和外部上传文件的header内容序列成json" describes how dynamicJson is built for THIS case: the软数智云判断 needs company list; companies come from the uploaded recruitment file (headers identify columns like 公司名称); DB stores... hmm "字段与注释" — maybe raw_recruitment_record 的字段和注释 to describe the data?! Like the JSON includes field metadata?

But the sample dynamicJson only has id+companyName. So whatever "字段与注释" means, the serialized result is companies with id/companyName. I'll write the doc statement faithfully in the user's terms + the concrete JSON shape from the sample. E.g.:

"输入组装（{dynamicJson} 替换）：从数据库软数智云判定相关字段（及字段注释）与外部上传文件的表头内容中提取待判定企业，序列化为 JSON 数组 `[{id: 公司编码, companyName: 公司名称}, ...]` 后替换占位符；调用 AI 请求接口获取响应业务数据。"

This is faithful without inventing. If implementation needs more detail, that's a later task-level concern (and the tasks can cite this).

Now placement in plan.md. Let me look at plan.md §3 structure. §3.1 页面/前端架构, §3.2网关路由?§3.3 公共 API, §3.4 内部 API, §3.5 公共 DTO(ModelUsage). Maybe there's an AI section (§2.x 打标/判定). The prompt契约 could be new "§3.6 AI 提示词契约（软数智云企业判定）" — or put near AI 供应商 API section (§3.x 供应商对接?). Let me read plan.md around §3.5 to §4 to find heading structure. Grep headings "^#{2,3} " in plan.md.

Also tasks: which tasks to update? T089/T090 (AI 服务目标企业软数智云判定) — add prompt来源/输入输出契约。And the ENTERPRISE_TRACK 打标任务 (T085-T088? L207/208 omitted). Let me read tasks L205-210 and L226, L279, L166-169.

Let me gather: grep plan headings + read the omitted task lines. Efficient batch.

Now I see the AI task structure. The 软数智云判定 related tasks:

- T087/T088: AI 岗位分类/企业标记（`POST /internal/ai/job-classifications`）— includes 软数智云是/否/未判定翻译 (for import tagging: enterprise_track on raw records).
- T089/T090: 目标企业软数智云判定 AI 能力 (`EnterpriseMarkingAiController.java`).
- T125/T126: 目标企业清单（AI 异步判定）。

The user's prompt is for 软数智云判定 — used in both cases (marking companies). The prompt judges companies (id, companyName) → aiFlag.

Where to put the prompt契约 in plan.md? Section §3.4 has "#### AI 响应 DTO 词表与落库翻译规则（用户裁决 2026-11-26）" at L422. A natural spot: a new "#### 软数智云企业判定提示词契约（用户裁决 2026-11-27）" under §3.4 after the AI响应词表 subsection (L422-437), before §3.5. That groups AI contract stuff together. 

Content:

- 提示词原文（代码块）：行业分类识别助手…dynamicJson 占位符。
- 判定口径：属于【企业软件、数据服务、人工智能、云计算】相关企业 → aiFlag=1，否则 0。
- `{dynamicJson}`组装：数据库软数智云判定相关字段及注释 + 外部上传文件的表头内容序列化为 JSON 数组，元素 `{id: 公司编码, companyName: 公司名称}`；运行时替换占位符后调用 AI 请求接口，解析响应业务数据。
- 输出契约：仅标准 JSON 数组（无解释/markdown/注释/多余逗号）；元素保留原 id、companyName，追加 aiFlag（数字 0/1，非字符串）。
- 落库：aiFlag → enterprise_track（导入打标）/ is_soft_data_intel_cloud（目标企业）；1=是/0=否/NULL=未判定；失败显式、可重试（INV-04/09）。

Wait — is this prompt only for target enterprises or also for import enterprise_track? "软数智云判断ai用的提示词" — generic for 软数智云判断. The dynamicJson includes id + companyName. For import打标 (enterprise_track on raw_recruitment_record), the company comes from raw records (related_company_name or company name field). For target enterprises, from the enterprise list (enterprise_name). "外部上传文件的header内容" suggests the uploaded file context (import) — the companies come from uploaded recruitment files. Hmm, but for target enterprises there's also Excel 批量导入 (上传文件!).

Hmm — "数据库里相关软数智云判断里的字段与注释，和外部上传文件的header内容序列成json" — for target enterprise Excel import: the uploaded file has headers; company names come from the file; DB fields (is_soft_data_intel_cloud + comments)…Honestly I'll write the mechanism in the user's terms and note it applies to 软数智云企业判定（导入打标与目标企业归属两处共用同一提示词口径）。Hmm, careful — maybe it's only for one place. The user said "软数智云判断ai用的提示词" generally. spec says 软数智云判定 appears in:导入打标 (enterprise_track) and 目标企业归属 (is_soft_data_intel_cloud). Same judgment. I'll record the prompt as the shared判定口径 and note both落库字段. That's faithful.

Also update spec 术语表 L66 to the precise prompt口径 wording:
"| 软数智云 | 软件、数据、智能、云计算四类定向赛道。软数智云企业标记为 AI 对企业是否属于上述赛道的是/否判定，不区分具体赛道，未判定不置值。 |"
→ "| 软数智云 | 企业软件、数据服务、人工智能、云计算四类定向赛道。软数智云企业标记为 AI 对企业是否属于上述相关企业的判定（AI 判定提示词口径：属于任一相关企业为是，否则为否），不区分具体赛道，未判定不置值。 |"

Hmm — but "软件、数据、智能、云计算" vs "企业软件、数据服务、人工智能、云计算". The prompt says "【企业软件、数据服务、人工智能、云计算】相关企业". Also the enterprise name "软数智云" = 软(件)、数(据)、智(能)、云(计算). The user's prompt is the authoritative判定口径 now. Update spec L66 to use the prompt's category names. Note plan L83 INV-04 etc. don't enumerate categories — fine. db-design L344 comment "不区分具体赛道" — consistent (the prompt doesn't distinguish which category). Fine.

Also spec AC? AC-24/AC-26 mention软数智云标记按规则生成 — fine.

Also maybe spec should note the判定提示词存在? The prompt artifact is technical (plan). spec keeps口径. OK.

tasks.md updates:

- T087/T088 (job-classifications endpoint含软数智云翻译): add prompt引用? The endpoint is translation; the prompt is used in AI service capability. T090 (EnterpriseMarkingAiController) — add: 提示词契约（plan.md §3.4 软数智云判定提示词契约）、输入 dynamicJson 组装、输出 aiFlag 数字校验。And T088 too (岗位分类与企业标记 AI 能力 — includes软数智云是/否). Hmm, T088 implements job-classifications (岗位族 + AI协同 + 软数智云). T090 implements目标企业软数智云判定. Both call the AI with prompts. The user's prompt is specifically软数智云判断.

Minimal tasks update:

- T089 (测试) / T090 (实现): extend to reference提示词契约 + dynamicJson 组装 + aiFlag 数字/结构校验.
- Maybe T087/T088 minor: 软数智云判定按提示词口径（plan.md §3.4）. T087 already says "软数智云是/否/未判定翻译" — translation from AI response. The prompt is for the AI call. The AI capability for enterprise_track marking happens in T088? Actually where is enterprise_track 打标? T087/T088 covers "岗位分类/企业标记" (job-classifications endpoint includes 软数智云标记). So T088 calls AI for岗位族+AI协同+软数智云. The prompt given by user is a dedicated 软数智云 prompt. I'll add prompt引用 to T088 and T090 (实现任务), and to T087/T089 (测试) the output契约断言 (aiFlag 数字型、严格 JSON).

Keep it surgical: add "提示词契约：plan.md §3.4 软数智云判定提示词契约（dynamicJson 组装、aiFlag 数字 0/1）" to T089/T090 and briefly to T087/T088? Hmm — T087 tests the endpoint translation, not the prompt. The prompt is input-side. T088 "实现岗位分类与企业标记 AI 能力" — includes calling supplier with prompts (岗位分类/协同/软数智云). So T088 and T090 are the prompt consumers. T089 tests目标企业判定 AI能力 — its test should assert prompt装配 & aiFlag parsing.

Plan of edits:

**spec.md** (1 edit):

- L66 术语表软数智云口径更新。

**plan.md** (1 big edit): new subsection after L422-437 block ("#### AI 响应 DTO 词表与落库翻译规则"), before "### 3.5 核心 DTO 契约":
"#### 软数智云企业判定提示词契约（用户裁决 2026-11-27）

- **判定口径**：属于【企业软件、数据服务、人工智能、云计算】相关企业 → aiFlag=1（是），否则 aiFlag=0（否）；不区分具体赛道（spec 术语表）。
- **提示词模板**（固定，不随数据变化）：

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

- **`{dynamicJson}` 占位符替换**：运行时将数据库中软数智云判定相关字段（及字段注释）与外部上传文件的表头内容序列化为 JSON 数组，元素形状 `{"id": "id1", "companyName": "微步在线"}`（id=公司编码、companyName=公司名称），替换占位符后调用 AI 请求接口，获取响应业务数据。
- **输出契约与落库**：响应必须为严格 JSON 数组，元素保留原 id、companyName 且 aiFlag 为数字 0/1；解析后翻译落库 `enterprise_track`（导入打标）与 `is_soft_data_intel_cloud`（目标企业归属），1=是/0=否/NULL=未判定（db-design 数据字典）；缺字段或非数字 aiFlag 视为结构校验失败，显式报错不落库（INV-09）。
  "

Also maybe add AI 请求接口 to供应商 API? It's the supplier API already. OK.

**tasks.md** (edits to T088, T089, T090):

- T088 add "；软数智云判定按 plan.md §3.4 提示词契约装配 {dynamicJson} 并校验 aiFlag" — hmm T088 covers multiple capabilities. Add to完成判据? Keep surgical: append "软数智云判定提示词契约见 plan.md §3.4。" maybe in 来源 add `plan.md#3.4 软数智云判定提示词契约`. Simpler: update 来源 of T088/T090 to include the prompt contract section. And T089 (test): add assertion of prompt契约? T089 is test for目标企业判定 AI 能力 — add "aiFlag 数字 0/1 结构校验（plan.md §3.4 提示词契约）" to its description/来源.

Let me read T089/T090 exact lines (L168-169) and T088 (L167) — have L167/T088 text and L169/T090 text. L168 (T089) omitted — need to read. Let me read L168-169 again... earlier Read at offset 165 gave L166(T087), L167(T088)... and the grep showed L168 omitted (T089) and L169 T090 shown. Need T089 text. Read L168.

Also spec L66 exact text: "| 软数智云 | 软件、数据、智能、云计算四类定向赛道。软数智云企业标记为 AI 对企业是否属于上述赛道的是/否判定，不区分具体赛道，未判定不置值。 |"

Update to: "| 软数智云 | 企业软件、数据服务、人工智能、云计算四类定向赛道。软数智云企业标记为 AI 对企业是否属于上述相关企业的判定（固定判定提示词：符合任一相关企业为 1=是，否则 0=否），不区分具体赛道，未判定不置值。 |"

Hmm wait — careful with "软件、数据、智能、云计算" → "企业软件、数据服务、人工智能、云计算". Is this a business-rule change? It's aligning spec to the user's authoritative prompt口径. The user provided the prompt — the判定口径 in it is【企业软件、数据服务、人工智能、云计算】. spec's existing "软件、数据、智能、云计算四类定向赛道" is the same four in abbreviated form (软数智云 name expansion). Changing wording to the prompt's exact terms improves precision (统一语言). I'll update but keep both: "企业软件、数据服务、人工智能、云计算（即软件、数据、智能、云计算四类定向赛道）". Hmm that's clunky. Simpler: "企业软件、数据服务、人工智能、云计算四类定向赛道（软数智云 = 软件、数据、智能、云计算）。"

OK let me finalize: "| 软数智云 | 软件、数据、智能、云计算四类定向赛道，判定口径为【企业软件、数据服务、人工智能、云计算】相关企业。软数智云企业标记为 AI 按固定判定提示词的是/否判定（符合=1、不符合=0），不区分具体赛道，未判定不置值。 |"

That preserves existing terms + adds the prompt口径. Good.

Also — should spec mention the prompt exists? Add "（提示词契约见 plan.md §3.4）"? spec shouldn't reference plan too much... spec L354 外部依赖1 mentions AI 大模型 API. Could add "软数智云企业打标按固定判定提示词执行". Minimal touch: just术语表. And maybe外部依赖1 add "（软数智云企业打标按固定判定提示词执行）"。 I'll add to 术语表 only + maybe REQ-20 row? REQ-20 is岗位分类/企业标记. Its业务规则 column might say "AI 协同和软数智云标记按规则生成". Adding "软数智云按固定判定提示词（企业软件、数据服务、人工智能、云计算相关企业）" would make spec self-contained on判定口径. But术语表 suffices per极简.

Also db-design L344 comment: "软数智云企业标记，AI 是/否判定：1=是 / 0=否 / NULL=未判定；不区分具体赛道，不可人工修正" — could add "按固定判定提示词（plan.md §3.4）"。 minimal: leave as is? The comment is fine. Maybe skip.

tasks: T087/T088 already cover translation. T089/T090 for target enterprises. The prompt applies to both企业标记 flows. To keep surgical, update:

- T088 来源 add `plan.md#3.4 软数智云判定提示词契约` and completion criterion "AI 服务超时/非法响应显式错误" — maybe add "；软数智云判定按提示词契约装配 dynamicJson、aiFlag 非数字视为结构校验失败"。 Hmm, T087 already says "缺字段视为结构校验失败" for the endpoint contract. The prompt-level validation happens in AI capability. I'll add to T088: "；软数智云判定按 plan.md §3.4 提示词契约（{dynamicJson} 组装、aiFlag 数字 0/1）执行"。
- T090: add same + its 来源 already `project_memory#软数智云企业标记`、`plan.md#3.4`. Change 来源 to add the prompt contract. And 完成判据 "无 1/0/NULL 之外取值" — add "aiFlag 非数字/缺字段视为结构校验失败"? Keep simple: append to description.

Also T089 (test) — read its text first.

Also tasks追踪表? REQ-20 row includes T087-T088 presumably. Fine.

Also — wait, does the user want the prompt in the docs at all, or in code/config? The message: "软数智云判断ai用的提示词 [prompt] … {dynamicJson}为占位符，需要将…序列成json，调用ai请求接口，拿到响应的业务数据。" Given the session pattern (document sync), and "修改相对应的文档" was the previous message's instruction style — this message lacks explicit instruction but the context is: they're feeding me facts to record. Yes, record in docs.

One question: is the prompt in DB ("数据库里相关软数智云判断里的字段与注释")? Reading again: "需要将数据库里相关软数智云判断里的字段与注释，和外部上传文件的header内容序列成json" — serialize [数据库里相关软数智云判断里的字段与注释] and [外部上传文件的header内容] into json. 

Hmm... what if: the dynamicJson input for THIS prompt = companies; the companies' id/companyName come from DB fields (with comments defining semantics: 公司编码/公司名称) and the uploaded file's header (identifying which uploaded column is the company name, and its content). So the serialization pipeline: for each record in uploaded file → extract company (via header mapping) → assign id from DB → build JSON.

I'll write: "组装来源：数据库中软数智云判定相关字段及注释（id=公司编码、companyName=公司名称的语义来源）与外部上传文件的表头内容（待判定公司来源），序列化为 JSON 数组后替换占位符"。This is faithful.

OK. Also potential ambiguity about whether prompt applies to both import打标 and 目标企业 — I'll state "两处软数智云判定（导入打标 enterprise_track、目标企业归属 is_soft_data_intel_cloud）共用本提示词契约"。Is that invention? The user said "软数智云判断ai用的提示词" — one prompt for 软数智云判断. Both places judge 软数智云. Reasonable to state as共用. But if wrong... The safer wording: "用于软数智云企业判定（导入打标与目标企业归属两处 AI 判定）"。I'll include it but it's a mild assumption — flag in report.

Hmm, actually wait. Let me reconsider "外部上传文件的header内容" once more. For目标企业: Excel 批量导入目标企业清单 — uploaded file with header (企业名称 column). For import打标: uploaded recruitment file with headers. Both are "外部上传文件的header内容". OK consistent with共用.

Let me read T089 line then make edits. Also exact spec L66 (have from grep). Also need plan insertion point text: L422 "#### AI 响应 DTO 词表与落库翻译规则（用户裁决 2026-11-26）" ... ends before "### 3.5 核心 DTO 契约" (L438). Insert new subsection right before "### 3.5". Need the exact text around L436-438 for anchor. Let me read L422-440.

落点明确：提示词契约进 plan §3.4，判定口径进 spec 术语表，T088/T089/T090 补引用。

Now the three task edits (T088, T089, T090).

顺手同步项目记忆中的判定口径，然后收尾。

软数智云判定提示词已按裁决同步到文档：

## 改动汇总

### [plan.md §3.4 新增「软数智云企业判定提示词契约」](file:///d:/daima/forcast_system/plan.md#L438)

- **提示词全文**（行业分类识别助手）原样收录，含 `{dynamicJson}` 占位符与四条输出硬性要求。
- **判定口径**：属于【企业软件、数据服务、人工智能、云计算】相关企业 → `aiFlag=1`，否则 `0`，不区分具体赛道。
- **`{dynamicJson}` 组装**：数据库中软数智云判定相关字段及注释（id=公司编码、companyName=公司名称）+ 外部上传文件的表头内容 → 序列化为 JSON 数组（元素 `{"id": "id1", "companyName": "微步在线"}`）→ 替换占位符 → 调用 AI 请求接口取响应业务数据。
- **输出契约**：严格 JSON 数组、保留原 id/companyName、aiFlag **数字** 0/1；缺字段/字符串 aiFlag/多余解释视为结构校验失败，显式报错不落库。
- **落库翻译**：aiFlag → `enterprise_track` / `is_soft_data_intel_cloud`（1=是/0=否/NULL=未判定，失败不以 0 冒充）。

### [spec.md 术语表「软数智云」](file:///d:/daima/forcast_system/spec.md#L66)

补入判定口径（企业软件、数据服务、人工智能、云计算相关企业）与「固定判定提示词、符合=1/不符合=0」表述，与提示词用词统一。

### [tasks.md](file:///d:/daima/forcast_system/tasks.md#L167)

- **T088**（岗位分类/企业标记 AI 能力）：补提示词契约装配与数字型 aiFlag 校验。
- **T089**（判定端点测试）：补 aiFlag 数字 0/1 结构校验断言。
- **T090**（目标企业判定实现）：补 `{dynamicJson}` 组装来源（DB 字段及注释 + 上传文件表头）与结构校验失败显式报错判据。

项目记忆已同步判定口径。

**一点需你知悉的解释**：提示词未指明只用于哪一处，我按「软数智云判定」的两处 AI 判定（导入打标 `enterprise_track`、目标企业归属 `is_soft_data_intel_cloud`）**共用同一提示词**记录。若该提示词实际只用于其中一处（例如仅目标企业判定），告诉我，我再收窄表述。

---

**User**

导入映射ai提示词

```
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

其中输出的
{dynamicJson}为占位符，需要将相关数据库里表里的字段与注释，和外部上传文件的header内容序
列号成json，调用ai请求接口，拿到响应的业务数据。

**Assistant**

我先定位「字段预映射」相关任务与落库映射现状，再插入这条提示词契约。

The field-mapping AI tasks are at tasks L143/L145/L146/L162/L163 (omitted long lines). Let me read them to see which tasks to update (likely T059-T064: 字段预映射端点测试/实现, and maybe import field mapping service tasks).

落点明确：提示词契约插到 plan §3.4 词表翻译表之后（与其配套），T083/T084 补引用。

补一条项目记忆锁定该提示词契约要点。

字段映射（导入预映射）AI 提示词已同步到文档：

## 改动汇总

### [plan.md §3.4 新增「字段映射提示词契约」](file:///d:/daima/forcast_system/plan.md#L438)

紧挨「AI 响应 DTO 词表与落库翻译规则」放置（两者配套）：

- **提示词全文**（字段映射专家）原样收录，含匹配规则三条与输出强制要求。
- **`{dynamicJson}` 组装**：数据库表的字段与注释 → `databaseFields`（key=标准编码、value=中文名称，取值域=标准系统字段词表）+ 外部上传文件表头 → `headers` 数组，替换占位符后调用 AI 请求接口。
- **输出契约**：严格 JSON 数组；每表头一条且保持 headers 顺序；固定六字段 `mappingField / databseFieldKey / databseFieldValue / matchType / level / status`；level 字符串带百分号、无匹配固定 `"-"`；key/value 必须成对来自 databaseFields，编造或缺字段视为结构校验失败显式报错。
- **落库衔接**：matchType/level/status 按既有词表翻译表（完全匹配→EXACT、AI 语义匹配→AI_SEMANTIC+confidence、待确认→NULL+UNMAPPED、已映射→PENDING、待映射→UNMAPPED）；`databseFieldKey` → `import_field_mapping.target_field`、`level` → `confidence`。

### [tasks.md](file:///d:/daima/forcast_system/tasks.md#L162)

- **T083**（预映射端点测试）：补提示词契约断言（六字段结构、保序、level 格式、禁止编造）。
- **T084**（预映射实现）：补 `{dynamicJson}` 组装来源。

项目记忆已同步契约要点。

**一点提醒**：提示词原文中 `databseFieldKey` / `databseFieldValue` 是 **database 的拼写错误**（databse）。我已按「提示词原文即契约」原则原样保留，并在 plan 中锁定「契约样例与代码命名不得自行改写」——即响应 JSON 字段名会带着这个拼写进代码和 `contracts/internal-ai-field-mappings.sample.json`。如果你希望**纠正为 `databaseFieldKey`**（需要提示词与响应契约一起改），告诉我即可同步更新。

---

**User**

建议ai提示词

```
你是职业教育课程体系分析师。
输入包含一段JSON数据，JSON内包含：
1. recommendedTypes：本次分析需要产出建议的范围，可选值：专业方向、课程内容、知识技能点；
2. notes：附加补充说明，有值则分析时必须参考；
3. jobs：外部招聘岗位数据集，jobId岗位编码、jobName岗位名称、jd岗位详情、skills岗位映射的标准技能标签；
4. courseSystem：本校现有课程体系，courseSystemId体系编码、majorName专业名称、remark专业备注；courses课程列表，每门课包含courseId、courseName、outline课程大纲、positioning课程定位；skillPoints课程技能点，spId、spName技能点名、goal能力目标、skills技能标签。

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
数组内每一项结构：
{
    "recommendedType": "专业方向 / 课程内容 / 知识技能点",
    "level": "高优先级 / 中优先级 / 低优先级",
    "title": "建议简短标题",
    "desc": "详细建议描述，写清楚做什么、落地方式",
    "accordingTo": [
        "依据1",
        "依据2"
    ]
}

优先级判定规则：
高优先级：岗位缺口大、当前课程完全缺失核心技能，直接影响学生就业匹配；
中优先级：部分技能匹配不足，课程存在内容滞后，需要迭代优化；
低优先级：属于加分技能、小众岗位需求，可选增补，不强制改造。
其中输出的

{JSON}为占位符，需要将相关数据库里表里的字段与注释，和外部上传文件的header内容序
列号成json，调用ai请求接口，拿到响应的业务数据。

**Assistant**

这条建议生成提示词会与既有契约产生一处**关键冲突**，按协议先澄清再落文档：

**冲突点**：plan §3.4 词表（2026-11-26 裁决）规定响应**必须携带 `suggestionType`（十类建议类型中文取值），缺失视为结构校验失败**（对应 db-design `suggestion_type` 十类枚举、spec「一卡一类型」）。但这条提示词的输出结构只有 `recommendedType`，且示例取值是**三类分析范围**（专业方向/课程内容/知识技能点），没有十类类型字段——落库时无法填 `suggestion_type`。

裁决收到，且这是一次**业务规则变更**（放弃十类建议类型）——牵连 spec/plan/db-design/tasks 四文档。先全文检索所有「十类/建议类型」相关表述。

Now I have most touch points. Read the omitted lines: spec L233, L247 (REQ-24 row); tasks L108 (T038), L224, L226, L262, L283; db-design L567, L684. Also plan L637 context (SuggestionCard DTO?), and db-design suggestion table full (L540-581: MajorSuggestionBatch L527-540?, MajorAdjustmentSuggestion L543-567, MajorSuggestionItem L570-581).

Let me read these in batch:
- spec L233, L247
- tasks L108, L224, L226, L262, L283
- db-design L540-585 (covers549/567/581)
- plan L625-645 (DTO SuggestionCard)
- db-design L680-690 (数据字典)

Then make decisions:

**New business rules (user裁决 2026-11-27)**:
1. 不使用十类建议类型。
2. 生成参数（批次）：目标课程体系（含学年+版本号 — curriculum_id 已含 version_no per L531注释「目标课程体系（学年+版本号）」）、分析依据周期（可几个季度合并分析，如 2026 Q1-Q2）、建议范围（三类可多选）、补充说明（notes，有值必须参考）。
3. 每次生成 10~14 条建议。
4. 每条建议：recommendedType（三类范围之一）、level（高/中/低优先级）、title、desc、accordingTo[]（依据）。
5. 分析规则：三类各自的依据必含项（专业方向：岗位数量、岗位增长占比、岗位增速、技能覆盖率；课程内容：陈旧度、技能匹配缺口；知识技能点：技能点清单、岗位技能缺口）。

**Doc changes**:

spec.md:
- L47 术语「专业调整建议」: rewrite.
- L247 REQ-24 row: read then update (去掉十类表述).
- L312 AC-30: "类型覆盖…十类，每条建议一个类型" → "按勾选范围（专业方向/课程内容/知识技能点）生成 10~14 条建议，每条标注所属范围（三类之一）与优先级"。
- L233 (omitted, likely REQ-21/22/23 rows? or P-? mentions建议范围/版本号) — read.

plan.md:
- L436 词表 row: "suggestions.suggestionType | 十类建议类型中文取值 | suggestion_type…" → "suggestions.recommendedType | 专业方向 / 课程内容 / 知识技能点 | suggestion\_type=范围组码（…）? " Hmm — DB column decision needed. The column is `suggestion_type VARCHAR(30)` with十类. New semantics = 三类范围. Options: (a) rename column to `recommended_type`（统一语言 with prompt）; (b) keep `suggestion_type` name, change值域 to 三类. Constitution 统一语言: code names must map spec vocabulary. Spec will call it 建议范围 (三类). The batch table already has `scope` (建议范围勾选, 逗号分隔组码)! So per-suggestion the field is "所属范围" — could reuse name `scope`/`recommended_type`. The prompt's field is `recommendedType`. DB column: rename `suggestion_type` → `recommended_type`? That's cleaner given "没用10类" — the old name carries the十类 connotation. But renaming ripples: tasks T039 ("suggestion_type 落库取值与数据字典一致"), plan L637 comment, db-design 数据字典 row. Since the semantics change is fundamental, renaming is justified (演进原则). I'll rename to `recommended_type`（取值：MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT? or中文?）— wait 数据字典 stores枚举 codes like SUGGESTION_TYPE values "新增/调整/合并/裁撤专业方向"（中文取值?). db-design L549 says values are Chinese phrases (新增/调整/合并/裁撤专业方向 etc.)。And the翻译 maps 中文 suggestionType → suggestion_type 枚举。Hmm "suggestion\_type（枚举见 db-design.md 数据字典，一卡一类型）" — the enum values are probably English codes? db-design 数据字典 L684 (omitted) will show. Let me read.

- plan L637: "// 与 suggestion_type 十类一致（一卡一类型，用户裁决 2026-11-26）" — in a DTO code block (SuggestionCard with course_update_item?). Update comment.
- plan L880: "AC-30 | 课程Service + 数据/AI契约：十类建议（专业方向/课程内容/知识技能点三组），失败/不足显式" → "范围建议（专业方向/课程内容/知识技能点三类，10~14 条）…"
- plan L390: generation API params "importId、目标课程体系、分析依据周期、建议范围、补充说明" — fine (课程体系含版本号 per L531). Keep? Add "（课程体系含学年+版本号）"? L531 already注释. Minor: leave.
- plan L415: internal API — fine.
- New prompt subsection "#### 专业调整建议生成提示词契约（用户裁决 2026-11-27）" in §3.4 after 软数智云 prompt section. Include prompt全文 + 输入组装 + 输出契约 + 优先级判定 + 生成规模 10~14 条 + 三类分析规则依据必含项 + 落库衔接（recommendedType→recommended_type/scope、level→priority、accordingTo→依据、analysis_period、notes→remark）。
- Also词表 row update for suggestions: replace suggestionType row with recommendedType row + maybe level row update (高优先级/中优先级/低优先级 → priority HIGH/MEDIUM/LOW)。

db-design.md:
- L549: suggestion_type十类 row → renamed/changed to recommended_type 三类（MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT? or 中文值?). What values does数据字典 use? Need to read L684. The batch scope is "逗号分隔组码" (组码 = maybe MD/CP/SP codes). For consistency the per-suggestion field could use same组码. Let me read数据字典 row.
- MajorAdjustmentSuggestion table fields: title/desc/priority/依据? Let me read the whole table (L543-567) to see fields (title, content, priority, according_to?). The prompt output: recommendedType/level/title/desc/accordingTo. Check existing columns match (suggestion_type, title?, content?, priority?, evidence/according_to?).
- L581 MajorSuggestionItem note "建议类型已上移至建议卡片 suggestion\_type（裁决 A，2026-11-26），本表只存变更内容" → update wording (建议类型→建议范围 recommended_type).
- 数据字典 L684 row for suggestion_type → update.
- Batch table L531-534: curriculum_id（目标课程体系（学年+版本号））、analysis_period（分析依据周期（如 2026 Q3）→ "可多季度合并（如 2026 Q1-Q2）"）、scope、remark. Update analysis_period comment to mention可合并多季度. And L533 scope "（专业方向/课程内容/知识技能点，逗号分隔组码）" fine. Maybe add生成条数规则 note? That's spec-level (10~14), not schema.

tasks.md:
- L108 (T038) read.
- T039: "完成判据：`suggestion_type` 落库取值与 db-design.md 数据字典一致" → "recommended_type 落库取值与 db-design.md 数据字典一致（三类范围）"。
- L224/L226 (T139/T140?) read — likely 建议生成测试/实现 with 十类.
- L262 (T218/T219?) read.
- L283 (T315/T316?) read.
- L351 tracking row: "建议生成（十类、仅软数智云数据）" → "建议生成（三类范围 10~14 条、仅软数智云数据）"。

project_memory.md:
- L18 "专业调整建议类型扩展为10类：…一卡对应一个类型" → superseded: "专业调整建议不使用十类类型（用户裁决 2026-11-27）；建议范围三类（专业方向/课程内容/知识技能点，可多选），每条建议标注所属范围与高中低优先级，每次生成10~14条；生成参数=目标课程体系（学年+版本号）、分析依据周期（可多季度合并）、建议范围、补充说明"
- L20 "生成参数包含目标课程体系、分析依据周期、建议范围、补充说明" → add 版本号/10-14.

Hmm wait — also L218-219 T? and "建议十类" in tasks T139-T142 descriptions. Let me read all the omitted task lines and spec/db lines now. Also spec L233.

Also: does spec elsewhere say "一卡对应一个类型"? L47 term. And spec L221 omitted (earlier grep for软数智云) — probably REQ-18 row. Not needed.

Batch reads:
1. spec L233 & L247 (REQ-24 row region L230-250)
2. tasks L108, L224, L226, L262, L283
3. db-design L525-585 (batch + suggestion + item tables)
4. db-design L682-686 (数据字典)
5. plan L625-645 (DTO)

That's a lot of tokens but necessary. Let me do targeted reads.

Context is getting high. The remaining work is substantial but I have most of the picture. Let me consider new_context... The reminder says evaluate. The task continues to depend on details I have in-context (all the exact line texts I've read for editing). If I call new_context, I'd lose the exact texts; the handoff note would carry the essentials and next window can re-read. But I've already gathered nearly everything needed. Remaining reads: db-design L525-585 (suggestion tables + 数据字典 L684), plan L625-645 (DTO). Then execute ~15 edits. That's probably another 8-10 tool calls. Risky but doable. Alternatively new_context with a detailed handoff... but the guidance says don't switch when "only a small, focused edit or verification is left" — here quite a few edits remain. However "the task depends on context still needed" — I need exact texts which I can re-read quickly. Hmm.

Actually the summary-of-conversation compaction will happen automatically if needed. The instruction: "Evaluate whether to call new_context — but not if this task depends on context still needed." My task depends on details I currently hold (all the read line texts). Re-reading them in a new context is possible but wasteful and error-prone. I'll continue in this context; the system will auto-compact if needed.

Let me read the remaining two spots: db-design L525-585 and plan L620-645, plus 数据字典 L682-686. Then execute edits.

Actually — I also need to decide the DB column rename question. Let me look at db-design suggestion table fields first.

全部触点已摸清。开始四文档批量修订。先 plan.md（词表行、CourseUpdateChange 注释、AC-30 映射行、插入建议生成提示词契约）。

插入「专业调整建议生成提示词契约」到 §3.4。

spec.md 三处（术语、REQ-24、AC-30）。

db-design.md 五处。

tasks.md 七处（T038/T039/T139/T141/T218/T315/追踪表）。

更新项目记忆（废止十类、新生效规则），然后终检。

Final consistency check: grep for 十类|suggestion_type|suggestionType|一卡一类型 across the four docs — remaining matches should only be intentional "已废止/废止" annotations.

「十类建议类型」已按裁决**废止**，新生成规则同步四文档完成：

## 新业务规则（用户裁决 2026-11-27）
- 生成参数：目标课程体系（**学年+版本号**）、分析依据周期（**可多季度合并分析**）、建议范围（专业方向/课程内容/知识技能点**三类可多选**）、补充说明（notes，有值必须参考）
- 每次生成 **10~14 条**建议，不足/超范围**显式暴露**，不静默截断或补齐
- 每条建议：所属范围（三类之一，**一卡一范围**）+ 高/中/低优先级 + 标题/描述/依据数组

## 改动汇总

### [spec.md](file:///d:/daima/forcast_system/spec.md)
- 术语「专业调整建议」重写（去十类、三类范围、10~14 条、生成参数含版本号/合并周期）；REQ-24 业务规则、AC-30 同步（验收=10~14 条、标注范围与优先级）。

### [plan.md](file:///d:/daima/forcast_system/plan.md)
- **新增「专业调整建议生成提示词契约」**（§3.4，[L503](file:///d:/daima/forcast_system/plan.md#L503)）：提示词全文（职业教育课程体系分析师，含三类分析规则与依据必含项、优先级判定规则）+ `{JSON}` 组装 + 输出五字段契约（`recommendedType/level/title/desc/accordingTo`）+ 落库衔接。
- 词表行：`suggestions.suggestionType`（十类）→ `suggestions.recommendedType`（三类）；level 取值同步为「高优先级/中优先级/低优先级」。
- AC-30 测试映射行更新。

### [db-design.md](file:///d:/daima/forcast_system/db-design.md)
- **列改名**：`suggestion_type` → **`recommended_type`**（`MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT`），数据字典、卡片注释、明细表注释同步；`analysis_period` 注释补「可多季度合并」。

### [tasks.md](file:///d:/daima/forcast_system/tasks.md)
- T038（枚举测试文件随之改名 `RecommendedTypeTest.java`）、T039、T139、T141、T218、T315 及 REQ-24 追踪行全部改为三类范围 +10~14 条口径。

项目记忆已更新（十类废止 + 新生成规则 + 提示词契约）。

**一处需要你知悉的取舍**：plan §3.5 的 `CourseUpdateChange.changeType`（课程更新变更项）原本与十类枚举一一对应，我把它**保留为独立的变更项类型**（用于课程更新落地表达"改什么"），仅解除与建议类型的绑定注释。若课程更新变更项也应简化（例如只按 INSERT/UPDATE × 四类对象表达），告诉我再收窄。

---

**User**

你是岗位标签抽取助手。
输入JSON数组：{dynamicJson}
字段说明：
- id：岗位编码
- jobName：岗位名称
- jd：岗位详情

任务规则：
从每条岗位里把跟技能有关的表达抽出来当原始标签，就三类东西：具体技能、用到的工具或框架、还有工程能力（像"分库分表""性能调优"这种也算）。
1. 标签保留 jD 里的原始写法。jD 写的 "springboot" 就存 "springboot"，别改写、别翻译、别统一大小写，原文长什么样就存什么样；
2. 只抽技能相关的。学历、年龄、性别、薪资、福利、公司介绍这些一概不要；
3. 同一条岗位里同一个写法反复出现的只留一条；写法不一样但其实是一个东西的，都按原文留着就行，合并归一是后面标准映射的活，这里不用管；
4. 岗位名称里带的技能也要抽（比如 "java高级开发工程师" 里的 java），jD 里没写同样算数；
5. 一条岗位里确实没有任何技能相关的内容，就返回空数组，别硬凑。

输出硬性要求：
1. 只返回标准JSON，不要额外解释、不要markdown、不要注释；
2. 返回数组内每个对象必须保留原 id、jobName，追加 tags 字段，tags 是字符串数组；
3. 每条标签就是原文里的那个词，尽量短，别把整句职责抄进来；
4. 严格JSON格式，不能有多余逗号。
其中输出的

{dynamicJson}为占位符，需要将相关数据库里表里的字段与注释，和外部上传文件的header内容序

列号成json，调用ai请求接口，拿到响应的业务数据。


**Assistant**

继续同一模式：定位 REQ-18/AC-23 现状与 T086，然后落「技能抽取提示词契约」。

Also need spec REQ-18 row (L219 omitted). Let me read it... Actually the REQ-18 row likely at L219 ("REQ-18 原始技能标签抽取…"). I'll read it as part of the edit prep. Let me just read L219 now, then do all edits.

Edits plan:
1. plan.md: insert "#### 技能抽取提示词契约（用户裁决 2026-11-27）" before "### 3.5 核心 DTO 契约"（after建议生成 prompt section）。
2. spec.md L219 REQ-18 row: add抽取口径 refinement. Also术语表 L39 原始技能标签 could add "（三类：具体技能、工具/框架、工程能力）"— the term already says "原始技能、工具或工程能力表达" which matches. Maybe add "保留原始写法（不改写/不翻译/不统一大小写）" — good precision. Light touch.
3. tasks T085/T086: add prompt contract reference.
4. memory: add prompt line.

Read L219 first.

落点明确。批量执行：plan 插入技能抽取提示词契约 + spec 口径细化。

tasks T085/T086 与项目记忆。

岗位标签抽取（技能抽取）提示词已同步到文档，与既有 REQ-18/INV-03 口径天然一致，无冲突：

## 改动汇总

### [plan.md §3.4 新增「技能抽取提示词契约」](file:///d:/daima/forcast_system/plan.md#L557)
- **提示词全文**（岗位标签抽取助手）原样收录，含 5 条任务规则与 4 条输出硬性要求。
- **`{dynamicJson}` 组装**：数据库表字段及注释 + 外部上传文件内容（含表头）→ JSON 数组（元素 `{id, jobName, jd}`）→ 调用 AI 请求接口。
- **抽取口径**：三类技能表达（具体技能、工具/框架、工程能力）；保留 JD 原始写法不改写/不翻译/不统一大小写；排除学历、年龄、性别、薪资、福利、公司介绍；同岗同写法只留一条、写法不同不合并（合并归一属标准标签映射）；岗位名称中的技能同样抽取；无技能内容返回空数组不硬凑。
- **输出契约**：严格 JSON 数组，元素保留原 id、jobName，追加 `tags`（字符串数组，原文短词）；缺字段/非数组/多余解释视为结构校验失败显式报错。
- **落库衔接**：tags[] → `raw_skill_tag`（tag_text 保留原文，INV-03）。

### [spec.md](file:///d:/daima/forcast_system/spec.md)
- 术语「原始技能标签」补「保留原始写法（不改写、不翻译、不统一大小写）」。
- **REQ-18 业务规则**补齐可验收的抽取口径（上列排除项、同岗唯一、岗位名抽取、无技能不产生标签），与提示词逐条对应。

### [tasks.md](file:///d:/daima/forcast_system/tasks.md)
- **T085**（端点测试）：补提示词契约断言（tags 数组、原文保留、同岗同写法唯一、允许空数组）。
- **T086**（实现）：补 `{dynamicJson}` 组装（岗位编码/岗位名称/岗位详情）。

项目记忆已同步。

至此四份提示词契约（字段映射、软数智云判定、专业调整建议生成、技能抽取）均已入档 plan §3.4，输入输出契约、落库翻译与任务引用闭环。若还有其他 AI 提示词（如岗位族分类/AI 协同判定、标准标签映射），发我即可继续同模式归档。

---

**User**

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
- standardTagKey、standardTagValue 必须成对来自 standardTags，不能自行构造。
{dynamicJson}为占位符，需要将相关数据库里表里的字段与注释，和外部上传文件的header内容序

列号成json，调用ai请求接口，拿到响应的业务数据。

**Assistant**

同一模式归档第五份提示词（标签映射）。先确认 `skill_tag_mapping` 落库字段与 REQ-19 现状。

Interesting: `skill_tag_mapping` table fields weren't found by grep for "skill_tag_mapping"?! The grep found confidence at L355 (that's import_field_mapping area?) and L558 (suggestion). Hmm — no skill_tag_mapping rows matched. Maybe the table is named differently in db-design (e.g., `skill_tag_mapping` with escaped underscores `skill\_tag\_mapping`!). Right — db-design markdown escapes underscores: `skill\_tag\_mapping`. My pattern "skill_tag_mapping" didn't match "skill\_tag\_mapping". Let me grep with escaped-flexible pattern: `skill.tag.mapping` or `skill\\_tag\\_mapping`. Use pattern "skill.{0,2}tag.{0,2}mapping|mapped_by|mapped\\_by".

Also need spec REQ-19 row (L220). Read it.

Good. Facts:
- `skill_tag_mapping` (ENTITY-18): N:1 多对一（unique(raw_tag_id)），一原始标签只映射一标准标签 — consistent with prompt rule "一个原始标签只映射一个标准标签". Fields at L410-417+ (mapped_by AI/MANUAL etc.). Does it have match_type/confidence? The read shows only mapped_by at L417. Let me check the full table quickly... The earlier grep for confidence only found L355 (import_field_mapping) and L558. So skill_tag_mapping likely does NOT have match_type/confidence columns. Hmm — but the prompt outputs matchType/level for tag mappings. Should they落库? The 词表 translation table has tag-mappings.status rows only, no matchType/level rows — consistent with DB not storing them for tag-mappings.

Options: (a) 响应契约含 matchType/level，但仅作诊断/展示，不落库（keep DB unchanged）; (b) add match_type/confidence to skill_tag_mapping.

极简原则: 不为不明确需求加列. The existing 词表 (user裁决 2026-11-26) defines translation only for tag-mappings.status. The prompt includes matchType/level as output structure — they exist in the response but per current DB they wouldn't be stored. Is that a conflict? The词表's purpose: define AI 响应取值 → 落库翻译. If matchType/level aren't落库 for tag-mappings, I should note that explicitly: "matchType/level 为响应结构要求，当前不落库（skill_tag_mapping 无对应列；如需追溯置信度再裁决）"。 Hmm, but maybe worth asking? The precedent: field-mappings stores match_type + confidence. For tag-mappings the DB was designed without them (多对一裁决 etc.). 

I'll record the translation gap explicitly rather than silently inventing columns: mark matchType/level as「响应必需、暂不落库（与既有数据模型一致）；是否持久化置信度留待用户裁决」。 Actually per AGENTS, better to ask? It's a small decision — the prompt demands the fields in the response (contract), but persistence is our design choice. The current db-design (authoritative) has no such columns → the faithful recording: 响应契约含 matchType/level；落库仅按词表翻译 status → 建/不建映射行，matchType/level 不落库（skill_tag_mapping 无对应列）。Hmm wait — but "完全匹配/AI 语义匹配" for tag mapping — does skill_tag_mapping have a match_type? Let me read the table L410-425 to be sure before claiming. It might have match_type column not matched by my grep because of escaping (`match\_type` — my pattern "match_type" wouldn't match "match\_type"! The earlier grep for "skill_tag_mapping|match_type|confidence" found L355/L558/L678 — L355 has "confidence" and L678 "match\_type"?? no wait, L678 matched "match_type"? The L678 line shows "import\_field\_mapping.match\_type" — the pattern "match_type" matched because in the raw file it's "match\_type"? Then grep pattern "match_type" (underscore literal) wouldn't match "match\_type" (backslash-underscore)... unless the file has both. Hmm, L678 matched my pattern — one of skill_tag_mapping|match_type|confidence matched. It shows `match\_type` in the display... but the display might render escapes. Confusing.

Let me just read db-design L410-425 to see skill_tag_mapping fields definitively.

`skill_tag_mapping` 确认仅 4 列（无 match_type/confidence），词表已有 status 翻译规则——按此落契约。批量执行。

tasks 两处与项目记忆收尾。

标签映射提示词已同步到文档，与既有「多对一裁决」（unique(raw_tag_id)）和 REQ-19 口径一致：

## 改动汇总

### [plan.md §3.4 新增「标签映射提示词契约」](file:///d:/daima/forcast_system/plan.md#L589)
- **提示词全文**（标签映射专家）原样收录，含三级匹配规则与输出强制要求。
- **`{dynamicJson}` 组装**：数据库字段及注释 + 外部上传文件内容（含表头）→ `standardTags`（标准标签字典）+ `rawTags`（原始标签数组）→ 调用 AI 请求接口。
- **映射口径**：说法一致（忽略大小写与首尾空格）→ 完全匹配/100%；语义相同 → AI 语义匹配/0~100% 置信度，**禁止编造 standardTagKey、一个原始标签只映射一个标准标签**（与 unique(raw_tag_id) 一致）；找不到 → 待映射，宁缺毋滥不凑数。
- **输出契约**：严格 JSON 数组、每标签一条保序、固定七字段、level 字符串/`"-"`、key/value 成对禁止构造，违者结构校验失败显式报错。
- **落库衔接**：已映射 → 新建 `skill_tag_mapping`（mapped_by=AI 自动生效）；待映射 → 不建映射行。

### [spec.md REQ-19](file:///d:/daima/forcast_system/spec.md#L220)
业务规则补齐：一原始标签只映一标准（多对一）、禁止编造、一致/语义才映射、找不到置待映射由数据分析员新增后再映射。

### [tasks.md](file:///d:/daima/forcast_system/tasks.md#L164)
- **T085**：补标签映射契约断言（七字段、保序、成对禁止编造、一原始一映射）。
- **T086**：补标签映射 `{dynamicJson}` 组装（standardTags + rawTags）。

项目记忆已同步。

**一点需你知悉**：提示词输出的 `matchType`/`level`（匹配方式与置信度）在标签映射场景**当前不落库**——`skill_tag_mapping` 表只有 raw_tag_id/standard_tag_id/mapped_by 四列（既有设计），词表翻译也只覆盖 status。我已按现状在契约中明确「响应必需、不落库」。若你希望像字段映射那样**持久化匹配方式与置信度**（加 match_type/confidence 两列），说一声即可同步 db-design 与翻译表。

---

**User**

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
{dynamicJson}为占位符，需要将相关数据库里表里的字段与注释，和外部上传文件的header内容序

列号成json，调用ai请求接口，拿到响应的业务数据。

**Assistant**

同一模式归档第六份（AI 协同岗位判定）。先定位 spec 口径现状与落库字段。

Facts:
- spec 术语表 L54:「AI 协同岗位」= "通过岗位标签和岗位 JD 语义识别，工作中需要使用 AI 工具或 AI 辅助能力的岗位，不限于 AI 算法研发岗。" — already matches prompt口径 core. Add precision: 典型算/不算情况、JD 判断不出按 0. The term could be refined slightly or the判定口径 added to REQ-20.
- db-design L343: `is_ai_collaborative TINYINT NULL` "AI 协同岗位标记，不可人工修正" — 1/0/NULL? The comment doesn't state取值; 数据字典 may have a row. Similar to enterprise_track. The prompt outputs 0/1 only (判断不出按 0). NULL=未判定 (AI 未完成/失败). Fine.
- REQ-20 row (spec L204 omitted) — need to read for业务规则 cell to add判定口径.

Where to add口径 in spec? The 术语「AI 协同岗位」is close. I'll refine the term entry with the判定细则 (典型算/不算、按主要职责判断、判断不出按 0), keeping it compact. Also REQ-20 业务规则 might already say "AI 协同和软数智云标记按规则生成" (AC-26). Read L204 to see REQ-20 row.

Actually — to save context: the term entry L54 update + REQ-20 row (read L204 first). Let me read L204 (REQ-20 row) and then execute:

1. plan insert (prompt verbatim + contract) before §3.5.
2. spec L54 term refine + REQ-20 业务规则 add口径 (if suitable).
3. tasks T087/T088 add reference.
4. memory line.

Read spec L204.

L204 is REQ-14. REQ-20 row is elsewhere (maybe L200 or L221 omitted lines). Earlier grep showed L200 and L221 omitted matches (for AI 协同 pattern). L221 = REQ-19 row (read earlier). L200 = probably REQ-16 or REQ-20. Let me read L200. Actually the earlier grep listed L200 as omitted matching "AI 协同|..." — could be REQ-20 岗位分类 row. Read L200.

L200 = REQ-10. REQ-20 row not yet found — maybe at L221? No, L221 = REQ-19. Let me search specifically: REQ-20 row should say "REQ-20 岗位分类…" Wait earlier grep "REQ-20 " matched L394/423/451 only (tracking rows) plus AC lines. The REQ-20 requirement row must match "REQ-20 岗位分类" — my pattern "REQ-20 " (with space) matched those. Hmm, the REQ table row would be "| REQ-20 岗位分类…". Maybe it matched at L204? No. Let me just grep "REQ-20" without trailing space... earlier grep pattern "AI 协同|ai_collaborative|REQ-20 |AC-24" — REQ-20 with trailing space matched only 3 lines. So the row text might be "REQ-20 岗位与企业语义分类" or similar — that WOULD contain "REQ-20 " followed by岗. Hmm "REQ-20 岗位…" contains "REQ-20 " — should match. Unless the row is named REQ-17 or the numbering differs. Let me grep "REQ-20" bare.

L206 is the REQ-20 row (omitted long line). Read it.

L206 is REQ-16, not REQ-20. Hmm — pattern `\| REQ-20` matched L206? No wait — the results show L206 as omitted match... the pattern included "REQ-17 |REQ-16 " alternatives — L206 matched "REQ-16 " (in "REQ-16 数据覆盖"). So REQ-20 row is still not located! Pattern `\| REQ-20` should match "| REQ-20 …" — no line matched except tracking rows L393/423/451 don't start with "| REQ-20"... L423 is "| REQ-20 | AC-24、AC-26 |" (追溯表). So where is the REQ-20 requirement row? Maybe it's numbered differently — e.g., "REQ-20 岗位分类与企业语义打标" — hmm that would match `\| REQ-20`.

Unless the REQ table doesn't have REQ-20?? But tracking table has REQ-20 → AC-24/AC-26. Maybe the REQ row is at L221 (omitted match in previous greps for "AI 协同"). L221 was read earlier = REQ-19 row. Hmm.

Wait — maybe REQ-20 row comes AFTER REQ-19 at L221? The table might continue at L222+. But grep `\| REQ-20` found nothing at L222... Odd. Let me grep "REQ-20" plain across spec to see all occurrences.

L221 matches "REQ-20" — and I earlier read L221 as the REQ-19 row: "| REQ-19 标准标签自动映射与维护 | …" — wait, that row I edited earlier (REQ-19). Does it contain "REQ-20"? No... Hmm, earlier I read L220 = REQ-19 row (offset 219, limit 1 gave line 220). And L221 might be the REQ-20 row! Let me recheck: earlier "Read offset 219 limit 1" returned line 220 = REQ-19. And the grep for "REQ-19" earlier showed "220:[Omitted long matching line]". So L220 = REQ-19 row. L221 = next row = REQ-20 row (omitted). I mistakenly thought L221 was REQ-19. Let me read L221 now.

定位完成（REQ-20 行在 L221）。批量执行：plan 插入提示词契约 + spec 口径细化。

tasks T087/T088 与项目记忆收尾。

AI 协同岗位判定提示词已同步到文档，与既有术语「AI 协同岗位」/REQ-20「不等同于 AI 研发岗」口径吻合，无冲突：

## 改动汇总

### [plan.md §3.4 新增「AI 协同岗位判定提示词契约」](file:///d:/daima/forcast_system/plan.md#L631)
- **提示词全文**（岗位语义识别助手）原样收录，含 4 条判定口径与 4 条输出硬性要求。
- **`{dynamicJson}` 组装**：元素 `{id, jobName, jd, skills}`——`skills`（已映射标准技能标签）作判定参考，是这条提示词输入的新要素。
- **判定口径**：AI 协同 = 工作中实际用到 AI 工具/辅助能力（≠AI 算法研发岗）；计入典型（AI 编程助手、大模型应用/智能体/RAG、AI 提效、提示词工程）；不计入（业务涉 AI、JD 顺带提及）；看 JD 主要职责不看个别关键词；**判断不出按 0**。
- **输出契约**：严格 JSON 数组，元素保留原 id、jobName，追加 `aiCollaborativeFlag` 数字 0/1（非字符串），违者结构校验失败显式报错。
- **落库衔接**：→ `raw_recruitment_record.is_ai_collaborative`（1=是/0=否；**AI 未执行或失败才保持 NULL=未判定**——与"判断不出按 0"是两回事），自动生效不可人工修正（INV-04）。

### [spec.md](file:///d:/daima/forcast_system/spec.md)
- 术语「AI 协同岗位」与 REQ-20 业务规则同步补判定细则（主要职责口径、涉 AI/顺带提及不计、判断不出按非协同计）。

### [tasks.md](file:///d:/daima/forcast_system/tasks.md#L166)
- **T087**（端点测试）：补 aiCollaborativeFlag 数字 0/1 结构校验断言。
- **T088**（实现）：补 AI 协同判定的 `{dynamicJson}` 装配与双 flag 校验。

项目记忆已同步。

至此 **六份提示词契约**全部入档 plan §3.4：字段映射、软数智云判定、专业调整建议生成、技能抽取、标签映射、AI 协同岗位判定。剩余未归档的 AI 能力还有**岗位族分类**（四类）与**标准标签映射的 tag-mappings 已覆盖**——若岗位族也有固定提示词，发我即可补上最后一块。

---


```
