# Tasks: Web Service 动态管理 Agent（第 30 节）

**Input**: Design documents from `specs/016-agent-lifecycle-api/`
**Prerequisites**: `plan.md` (required), `spec.md` (required), `research.md`, `data-model.md`, `contracts/agent-lifecycle-api.md`

**Tests**: 按第 30 节课件“验收 harness”执行——测试任务先于或伴随对应实现任务（harness 先行），方法名一律英文并用 `@DisplayName` 保留课件中文原文。

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 可并行执行（不同文件、无未完成依赖）
- **[Story]**: 对应 `spec.md` 的用户故事（US1~US4）

---

## Phase 1: Foundational（核心底座补齐与存储抽象）

**Purpose**: 补齐第 29 节运行时注册留下的对称接口（`exists`/`remove`/`unregisterProfile`）与单目录存储/归档抽象，为编排服务与测试提供地基。

- [x] T001 扩展 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentCatalog.java`：新增线程安全的 `exists(String name)`、`find(String name)`、`remove(String name)`
- [x] T002 [P] 扩展 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/ScheduleCoordinator.java`：新增 `unregisterProfile(AgentProfile profile)`，在 `registrations` 锁内先对账持久态（保留历史 `schedule_events`）再关闭并清理活动定时句柄与内存定义
- [x] T003 [P] 新增 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentStore.java` 接口与 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/WorkspaceAgentStore.java` 实现（`write` / `readRaw` / `delete` / `archive` 至 `.oryxos/archive/<name>-<timestamp>/`，含名称正则与防目录穿越校验）

**Checkpoint**: 核心底座原子能力就位，可独立编译并支撑编排层与单测。

---

## Phase 2: User Story 1, 2, 3 - 核心生命周期编排（Create / Get / List / Update / Delete）（Priority: P1）

**Goal**: 实现 `AgentLifecycleService` 的完整编排逻辑：创建四步按序+失败回滚、列表与单查、局部更新与定时先注销后注册、删除按“注销定时 → 移出目录 → 归档”严守时序。

**Independent Test**: `./mvnw test -pl oryxos-core -Dtest=AgentLifecycleServiceTest` 全绿。

### Harness Tests（先行 / 伴随）

- [x] T004 [US1/US2/US3] 新增 `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/agent/AgentLifecycleServiceTest.java`：覆盖课件全部验收点——create 四步 `InOrder` 顺序、name 冲突第一步拒绝且零文件写入、第③步注册失败回滚已写文件且不调定时（`@DisplayName("第三步注册失败_必须回滚已写的Skill文件_不留半个Agent")`）、delete 严守“注销定时 → 移出索引 → 归档”顺序（`@DisplayName("删除必须先停定时_再动索引和文件")`）、update 改 `schedules` 时先 `unregisterProfile` 后 `registerProfile`、get/update/delete 不存在抛 `NOT_FOUND`、局部更新保留未传字段与真实 `WorkspaceAgentStore` 归档验收

### Implementation

- [x] T005 [US1/US2/US3] 新增 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentLifecycleService.java`（零 Spring 依赖）：实现 `CreateCommand`/`UpdateCommand`/`AgentView` 记录类型、`AGENT.md` 规范 YAML frontmatter + 正文渲染、以及 `create`（含第③/④步失败回滚）、`list`、`get`、`update`（局部合并 + 定时变更先注销后注册 + 失败回滚）、`delete`（严格顺序：停定时 → 移索引 → 归档）
- [x] T006 [US1/US2/US3] 运行 `./mvnw test -pl oryxos-core -Dtest=AgentLifecycleServiceTest` 确认全部单测变绿

**Checkpoint**: 核心编排层与单目录存储/归档全部通过单测门禁。

---

## Phase 3: Web Service REST 端点与 Boot 装配（US1 / US2 / US3 Web 入口）（Priority: P1）

**Goal**: 在 `AgentController` 暴露 5 个 `/api/v1/agents` 管理端点，沿用统一 `ApiResponse` 信封与 400/404 错误映射，并在 `oryxos-boot` 完成装配。

**Independent Test**: `./mvnw test -pl oryxos-web -Dtest=AgentApiControllerTest` 全绿。

### Harness Tests（先行 / 伴随）

- [x] T007 [US1/US2/US3] 新增 `oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/AgentApiControllerTest.java`（`@WebMvcTest`）：覆盖 `POST /api/v1/agents`、`GET /api/v1/agents`、`GET /api/v1/agents/{name}`、`PUT /api/v1/agents/{name}`、`DELETE /api/v1/agents/{name}` 薄转发、兼容课件 snake_case 请求体、名称冲突/非法配置返回 HTTP 400、不存在返回 HTTP 404，均走统一 `ApiResponse` 错误信封

### Implementation

- [x] T008 [US1/US2/US3] 扩展 `oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/api/ApiExceptionHandler.java`（将 `AGENT_ALREADY_EXISTS` 映射为 HTTP 400）、`ContractDtos.java`（新增 Agent CRUD 请求/响应 DTO，通过 `@JsonAlias` 兼容 snake_case 与 camelCase）与 `WebRuntimePort.java`（新增 5 个 Agent 生命周期方法）
- [x] T009 [US1/US2/US3] 扩展 `oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/controller/AgentController.java`：新增 `POST /agents`、`GET /agents`、`GET /agents/{name}`、`PUT /agents/{name}`、`DELETE /agents/{name}` 端点（均带 `@HttpContract` 注解，保留既有 `POST /agents/{name}/invoke` 不变）
- [x] T010 [US1/US2/US3] 扩展 `oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/config/WebApiConfiguration.java` 与 `oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/runtime/RuntimeHttpService.java`：装配 `WorkspaceAgentStore` 与 `AgentLifecycleService`，实现 `WebRuntimePort` 5 个新方法
- [x] T011 [US1/US2/US3] 运行 `./mvnw test -pl oryxos-web -Dtest=AgentApiControllerTest` 确认全部 Web 切片测试变绿

**Checkpoint**: `/api/v1/agents` CRUD 全链路与装配打通。

---

## Phase 4: User Story 4 - Web 管理台“Agent 管理”页（Priority: P2）

**Goal**: 在现有静态管理台 `oryxos-web/src/main/resources/static/admin/` 的 Agent 视图中补齐列表（`GET /api/v1/agents`）、新建表单、查看/编辑定义表单及二次确认删除。

**Independent Test**: `AdminPageContractTest` 与浏览器离线/联调验收通过。

- [x] T012 [US4] 更新 `oryxos-web/src/main/resources/static/admin/index.html` 与 `styles.css`：新增 Agent 新建/编辑对话框与删除二次确认对话框（严格遵守 `default-src 'self'` CSP，无内联脚本），更新页脚文案以反映动态管理能力
- [x] T013 [US4] 更新 `oryxos-web/src/main/resources/static/admin/read-views.js`、`control-views.js` 与 `app.js`：Agent 视图改用 `GET /api/v1/agents` 展示列表，提供“新建 Agent”按钮、每行“查看/编辑”按钮（回填 `GET /api/v1/agents/{name}` 并提交 `PUT`）与“删除”按钮（二次确认后提交 `DELETE`）
- [x] T014 [US4] 扩展 `oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/AdminPageContractTest.java`：补充验证管理台返回新建/编辑/删除交互元素及 `GET /api/v1/agents` 端点可达

---

## Phase 5: Polish, OpenAPI 契约同步、测试分组与课件修订建议

- [x] T015 同步 `oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/PublishedOpenApiTest.java`：保持原有 19 个端点的逐字契约比对零改动，更新总操作数（`24`）及新增 5 个 `/api/v1/agents` 端点与 schema 的契约验证
- [x] T016 [P] 更新 `tools/dev/test-groups.json`：登记 `AgentLifecycleServiceTest` 与 `AgentApiControllerTest`
- [x] T017 [P] 编写第 30 节课件修订建议 `specs/016-agent-lifecycle-api/lesson-30-revision.md`（对照双文件 vs 单目录、类名映射、管理台实现与剩余人工验收项）
- [x] T018 执行全量构建与静态安全门禁 `./mvnw clean verify`（含 Spotless / Checkstyle / P3C / SpotBugs / FindSecBugs / PMD 及前序 16~29 节全部回归测试），确认 100% 全绿并执行 H4 六条全局不变量核查

---

## Dependencies & Execution Order

- **Phase 1 (T001~T003)** → 阻塞 Phase 2（`AgentLifecycleService` 依赖 `AgentCatalog`/`ScheduleCoordinator`/`AgentStore`）。
- **Phase 2 (T004~T006)** → 阻塞 Phase 3（`RuntimeHttpService` 装配依赖 `AgentLifecycleService`）。
- **Phase 3 (T007~T011)** → 阻塞 Phase 4（管理台调用 `/api/v1/agents` CRUD 接口）。
- **Phase 5 (T015~T018)** → 收尾统一门禁与交付证据。
