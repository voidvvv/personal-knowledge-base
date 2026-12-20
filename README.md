<p align="center">
  <img src="./assets/readme/hero.svg" width="100%" alt="Astral 个人知识库：把文件、网页与带时间语义的备忘，变成可追问、可回源、可审核的 AI 知识库">
</p>

# 个人知识库 · Astral

**把文件、网页与带时间语义的备忘，变成可追问、可回源、可审核的 AI 知识库。**

个人知识库是一个前后端分离、可自托管的 AI RAG 工作台：按知识库管理资料，支持文件与网页入库、切片向量化、带引用的流式问答、带时间语义的备忘与结构化事实、可审核的 LLM Wiki，以及面向外部 AI 的只读 MCP 检索服务。回答、编译与版本切换都保留可回查的原文或切片证据。

> **当前状态（以仓库核对为准）**
>
> - `main` / `origin/main`：`77efc17`（2026-12-19 22:18 +08:00），包含 Wiki 编译输出预算与不完整响应分类修复。
> - 文档版本管理开发基线：`bd74517`（2026-12-20 09:51 +08:00），包含 V21–V25、上传冲突直接生成版本、历史对比/恢复、副本归并、停写与流中撤权。**默认关闭，仅完成本地隔离验证，尚未合并、推送或部署。**
> - 已知线上运行版本：`77efc17`（2026-12-19 22:43 +08:00 核对，来自维护记录）；生产域名、主机、路径、凭据和运维资料不进入本 README。

## 能做什么

- **多来源入库**：支持 `txt / md / pdf / docx / xlsx / xls / csv`，也可以采集公开网页；自动探测编码与文件类型，按标题维护章节路径，切片后生成向量。
- **带引用的流式问答**：选择 1–10 个知识库提问，SSE 流式输出；答案用 `[1]` 等编号回链命中的切片，可展开查看原句、章节、文档和记录时间，并区分“召回资料”与“实际引用”。
- **时间语义的备忘**：同时保存记录时间、业务有效时间和事件发生时间；支持失效、取代/撤销取代、结构化事实确认与撤回、图片识别、人工纠正和整理建议。
- **可审核的 LLM Wiki**：从 READY 文档登记编译任务，逐块校验原文引句与来源；支持人工编辑、审核发布、保护页、历史差异、回滚、Markdown 导出与质量问题巡检。
- **只读 MCP 检索**：基础 3 个原文检索工具；开启 `MCP_WIKI_ENABLED` 后增加 8 个只读 Wiki 工具，共 11 个。外部 AI 可在对话中直接检索知识库。
- **文档版本管理（开发基线）**：同名异内容上传不再静默覆盖——先展示候选，用户可选跳过、保留为独立文档或生成新版本；支持版本历史、按块对比、历史恢复、同字节副本归并与解除、取消构建、租约接管和流中撤权。该能力默认关闭，见下文“状态、边界与已知限制”。
- **存储与部署可选**：文件默认存本地目录，也可切换为 S3 兼容对象存储（Cloudflare R2 / MinIO / AWS S3）；模型、检索、切片、限流、Wiki、修订等参数通过环境变量或受控配置调整。

## 可信功能演示：一次同名更新如何不破坏当前版本

<p align="center">
  <img src="./assets/readme/revision-flow.svg" width="100%" alt="文档版本管理流程：上传冲突不预选目标，候选构建期间旧版继续服务，原子发布归档旧块并切换当前版本，历史支持对比恢复与同字节副本归并">
</p>

以开发基线 `bd74517` 的实现为准，文档更新围绕四个约束展开：

1. **先判重与冲突，不静默写新记录**：同一知识库内按服务端校验后的完整文件名（区分大小写）和字节 SHA-256 检查本库 `UPLOAD` 文档；无命中才新建，唯一同名同摘要返回已有文档且不入队；同名异内容、异名同内容或多匹配返回逐项结果与候选，不预选目标。
2. **候选与当前版本隔离**：选择“生成新版本”后，服务端校验目标文档的基线修订与入库代，写入不可变对象并在 `kb_file_attempt` 建立 `BUILDING` 候选；准备期间 V1 仍可被下载、检索和引用。支持默认同步、`deferred=true` 延期派发、按 operation 取消、租约到期重领（最多 3 次）和失败清理；任何失败都不改动当前版本。
3. **单事务原子切换**：发布时在库锁和文档锁内归档旧块到 `kb_file_chunk_archive`，替换当前 `kb_chunk`，更新 `current_revision`、`published_ingest_revision`、文件元数据与发布标题；任一步失败整体回滚。候选块不会进入默认读取的 `kb_chunk` 当前代。
4. **历史、归并与撤权**：版本历史支持下载、按块对比和从历史恢复（恢复本身生成一个新版本）；同字节副本可人工归并/解除归并（`alias_of`），保留两份原件和历史，有引用、任务或活动更新的从件不能归并。当前检索、Wiki、导出与 MCP 统一过滤 `ingest_revision = published_ingest_revision` 与 `alias_of IS NULL`；引用和流中回答在来源失权时停止并可返回 `FILE_SOURCE_REVOKED`。

隔离验收、未覆盖项与复跑命令见 [`docs/PKB-172-v1.1.md`](docs/PKB-172-v1.1.md)、[`docs/PKB-172-review.md`](docs/PKB-172-review.md)、[`docs/PKB-172-acceptance.md`](docs/PKB-172-acceptance.md) 与 [`docs/PKB-172-local-acceptance.md`](docs/PKB-172-local-acceptance.md)。这些验证只使用合成数据、独立 Testcontainers、临时存储、假向量和假编译器，未连接业务库或真实模型；请勿拿业务数据试删或自动归并。

## 架构与数据流

<p align="center">
  <img src="./assets/readme/architecture.svg" width="100%" alt="个人知识库架构与数据流：工作台链路经页面登录与同源代理到 Spring Boot、PostgreSQL 与模型；MCP 链路经 Cloudflare Worker 与只读数据库角色访问当前发布代与 Wiki 发布视图">
</p>

- **工作台链路**：React 19 单页应用 → Pages Functions（网页登录会话、同源反代、写请求 CSRF 校验与限流）→ Spring Boot 4.2 REST API → PostgreSQL 17 + pgvector；原件存储为本地目录或 S3 兼容对象存储；对话、向量与视觉模型通过环境变量配置，mock profile 可离线走通主要流程。
- **MCP 链路**：外部 AI 工具以 Streamable HTTP 调用 `/mcp` → Cloudflare Worker（Bearer 静态令牌、来源校验、限流与调用审计）→ Hyperdrive → PostgreSQL 只读角色。Worker 不经过 Java Controller、CORS、`WikiProperties` 或页面登录；两条链路共享表结构与 1024 维嵌入空间，排查“网页正常但工具报错”时要分别核对权限、版本和开关。
- **默认读取只认当前发布代**：普通 RAG、文档详情、Wiki 来源、导出与 MCP 都用 `published_ingest_revision` / `ingest_revision` 和 `alias_of IS NULL` 约束当前可见内容；历史块只保存在归档表，不进入当前 Top-K。候选构建期间不会改变当前读取结果。
- **Wiki 证据可追溯**：编译每批输出上限取 `max(8192, DEEPSEEK_MAX_OUTPUT_TOKENS)`，模型明确返回长度上限或 JSON 不完整时给出明确错误，任何一批解析失败都不保存本次页面。换版时只有同一文档、相同章节路径、唯一完整块哈希且原位置引句逐字一致的证据才会自动迁移；其余页面置为 `STALE` 并等待人工复核，不自动发布。
- **数据库迁移**：Flyway 已到 V25，共 35 张业务表和 6 个数据库视图（含 V22 的 `kb_chat_file_source`）。生产/开发环境升级顺序见 [`docs/PKB-172-local-acceptance.md`](docs/PKB-172-local-acceptance.md) 与 [`docs/02-技术方案.md`](docs/02-技术方案.md)。

## 快速开始

### 前提条件

| 软件 | 版本要求 | 说明 |
| --- | --- | --- |
| JDK | 25（LTS） | 后端编译与运行 |
| Node.js | 24.x（不低于 24.15） | 前端构建与开发服务器 |
| pnpm | 12.x | 用 `corepack pnpm` 或先 `corepack enable` |
| Docker Desktop | 近期版本 | 本地运行 PostgreSQL 17 + pgvector（及测试用 Testcontainers） |
| 模型密钥 | DeepSeek 与智谱各一个 | 环境变量 `DEEPSEEK_API_KEY`、`ZAI_API_KEY`；没有密钥时可用 mock profile |

> 密钥只应放在系统级/用户环境变量或进程环境中；仓库根目录的 `.env` 仅供 Docker Compose 使用（数据库账号密码），后端不读取 `.env` 文件。不要把任何模型密钥写进文件、命令历史或前端变量。

### 一键启动（推荐）

```powershell
# Windows（PowerShell，仓库根目录）
powershell -ExecutionPolicy Bypass -File scripts\start.ps1
```

```bash
# macOS / Linux / Git Bash（仓库根目录）
sh scripts/start.sh
```

脚本依次启动 Docker 数据库并等待健康、设置环境变量、启动后端并等待健康检查、启动前端开发服务器。Windows 下前后端各开一个新窗口；macOS/Linux 下在后台运行，日志写入 `backend/backend.log` 与 `frontend/frontend.log`，用 `sh scripts/start.sh stop` 停止。`start.sh` 要求密钥已在当前终端环境；旧终端读不到时重开终端，或改用 `start.ps1`（Windows 下会从系统级环境变量补读）。

没有密钥时的 mock 模式（向量与对话都是本地假实现，可走通流程，回答为占位文本）：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\start.ps1 -MockProfile
```

```bash
sh scripts/start.sh --mock
```

### 手动启动（三步）

```bash
# 1. 数据库（仓库根目录；首次先复制 .env.example 为 .env，按需修改数据库密码）
docker compose --env-file .env -f deploy/docker-compose.yml up -d

# 2. 后端（backend/ 目录）
#    确保 DB_NAME / DB_USER / DB_PASSWORD 与 .env 一致，密钥已进入当前进程环境
./mvnw spring-boot:run                  # Windows: .\mvnw.cmd spring-boot:run
#    没有密钥时：./mvnw spring-boot:run -Dspring-boot.run.profiles=mock

# 3. 前端（frontend/ 目录）
corepack pnpm install                   # 首次
corepack pnpm dev                       # http://localhost:5173
```

就绪判断：`http://localhost:8080/actuator/health` 返回 `{"status":"UP"}`；浏览器打开 `http://localhost:5173` 能看到总览、知识库、文档管理、备忘、引用问答、知识 Wiki、MCP 管理入口。

### 使用托管 PostgreSQL（需 pgvector）

把 `.env` 里的五个 DB 变量改成托管库值（`DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USER` / `DB_PASSWORD`）即可；表结构由后端启动时的 Flyway 自动创建。如果库已手工建过表但没有 `flyway_schema_history`，可在 `.env` 里补：

```dotenv
FLYWAY_BASELINE_ON_MIGRATE=true
FLYWAY_BASELINE_VERSION=3 # 已手工执行到的最大迁移版本
```

启动脚本检测到 `DB_HOST` 不是本机地址时跳过本地数据库容器。托管库里不要手工 `DROP SCHEMA public`。取值顺序、迁移托管与边界以 `docs/02-技术方案.md` 为准。

### 默认地址

| 地址 | 用途 |
| --- | --- |
| `http://localhost:5173` | 前端管理页面 |
| `http://localhost:8080/actuator/health` | 后端健康检查 |
| `http://localhost:8080/swagger-ui.html` | 接口文档（开发/非 prod profile） |
| `localhost:5432` | 本地 PostgreSQL（含 pgvector，仅本机） |

### 5 分钟核心闭环

1. **建知识库**：左侧“知识库”→“新建知识库”→ 填名称与描述 → 保存。
2. **上传文档**：“文档管理”→“上传文档”→ 选择知识库 → 拖入支持的格式（单文件 ≤ 20MB）→ 开始上传。同名/同内容冲突会展示候选，可跳过、独立保留，或在版本管理功能开启后生成新版本。
3. **查看处理结果**：列表状态从“待处理/处理中”变为“完成”后，点“查看”进入详情抽屉，可看到切片、标题路径、向量维度和前 8 维预览。
4. **对话测试**：“知识库测试”→ 选择知识库 → 输入问题 → 发送。回答流式输出，下方“引用来源”可点击展开并跳到文档详情对应切片。
5. **采集网页（可选）**：“文档管理”→“网页采集”→ 填公开 `http/https` 网页地址 → 选择知识库 → 开始采集。只提取服务端返回的静态正文。

## 配置与安全

### 常用配置

模型与密钥全部通过环境变量配置（完整键值、默认值和校验见 [`docs/02-技术方案.md`](docs/02-技术方案.md) 与 `application.yml` / `application-mock.yml`），不改代码即可更换：

| 环境变量 / 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `DEEPSEEK_API_KEY` / `ZAI_API_KEY` | 无（mock 可空） | 对话与向量密钥，只在后端进程环境 |
| `DEEPSEEK_BASE_URL` / `DEEPSEEK_CHAT_MODEL` | `https://api.deepseek.com` / `deepseek-flash` | 对话网关与模型名 |
| `DEEPSEEK_MAX_OUTPUT_TOKENS` | `2048` | 普通对话 `max_tokens`；Wiki 每批取 `max(8192, 该值)` |
| `ZHIPU_BASE_URL` / `ZHIPU_EMBEDDING_MODEL` / `ZHIPU_EMBEDDING_DIMENSIONS` | `https://open.bigmodel.cn/api/paas/v4` / `embedding-3` / `1024` | 向量网关、模型与维度；维度必须与表结构一致 |
| `RAG_TOP_K` / `RAG_MIN_SIMILARITY` / `RAG_QUERY_REWRITE_ENABLED` | `5` / `0.5` / `true` | 带入 prompt 的切片数、相似度阈值、是否查询改写 |
| `RAG_CANDIDATE_LIMIT` / `CHAT_HISTORY_ROUNDS` | `10` / `6` | 候选放大与历史轮数 |
| `INGEST_MAX_FILE_SIZE_MB` / `INGEST_MAX_FILES_PER_REQUEST` | `20` / `5` | 单文件上限与单次上传文件数 |
| `WEB_INGEST_ENABLED` | `true` | 网页采集总开关（另有重定向/超时/体积上限） |
| `STORAGE_TYPE` / `STORAGE_LOCAL_DIR` | `local` / `./data/uploads` | 或 `s3`，配合 `STORAGE_S3_*` 使用兼容对象存储 |
| `APP_WIKI_ENABLED` / `APP_WIKI_AUTO_COMPILE_ENABLED` / `APP_WIKI_CHAT_ENABLED` | `false` / `false` / `false` | Wiki 总开关、自动编译、对话增强；逐库策略另行保存 |
| `app.revisions.enabled` / `app.revisions.categories` / `app.revisions.vector-version` | `false` / 空 / 空 | 文档版本写入、允许库 UUID 列表、向量复用管线标识（代码级属性，默认全关；未写入 `application.yml`） |
| `VITE_API_BASE_URL` / `VITE_FILE_REVISIONS` | 空 / 未设置（关） | 前端构建期公开变量；`VITE_*` 会进入浏览器，禁止放密钥 |
| `RATE_LIMIT_DEFAULT_PER_MINUTE` / `RATE_LIMIT_CHAT_PER_MINUTE` / `RATE_LIMIT_INGEST_PER_MINUTE` | `120` / `20` / `10` | 后端按客户端 IP 限流；Pages 与 MCP 另有各自限流 |

版本管理写入需要同时满足：`app.revisions.enabled=true`、当前库在 `app.revisions.categories` 允许范围内（为空表示启用后允许所有库）、数据库 `kb_revision_control.paused=false`；前端界面另受 `VITE_FILE_REVISIONS=true` 控制。任何一项关闭都不影响历史读取，也不会开放新写。

### 安全边界与建议

- **密钥只走环境变量**：密钥不出现在前端代码、API 契约、日志、命令历史或仓库；仓库里的 `.env.example` 只是样例。
- **网页访问控制与本地开发不同**：本地 Vite 开发默认无登录；部署形态通过 Pages Functions 的网页登录会话、同源代理、写请求 `X-KB-Client`/同源校验与限流保护上游。不要把未加访问控制的后端直接暴露公网。
- **知识库不是多租户权限**：知识库只限定检索范围，系统没有独立用户 ACL；多用户或对外服务需另设身份、授权与数据库层隔离。MCP 令牌即权限，任何有效令牌可检索全部授权内容并查看调用日志，请按使用者分离签发、可立即作废。
- **网页采集防 SSRF**：只允许公开 `http/https`，逐跳校验解析后的目标地址并阻断私网，禁止为通过采集测试开放内部地址；同时限制重定向、超时、正文大小与最大抓取时长。需要 JavaScript 渲染的页面只保留静态正文能力。
- **对象存储私有性**：切到 S3 兼容存储前核对 endpoint、桶、prefix、寻址方式与凭据；凭据仅从环境注入，先验证匿名列举/读取被拒绝，再执行迁移与回滚（见 [`docs/07-R2对象存储全链路改造-实施与迁移说明.md`](docs/07-R2对象存储全链路改造-实施与迁移说明.md)）。
- **不可逆操作先预览**：文档/知识库删除、移库、强制删库、版本归并和硬删除都有影响范围预览或确认约束；不要对业务数据试删，也不要在未获授权时改云端或本地验收库。

## 本地开发与验证

```bash
# 后端质量门禁（backend/）
./mvnw verify          # 单测 + 集成测试（Testcontainers）+ Checkstyle + ArchUnit + JaCoCo（行覆盖 ≥ 80%）

# 前端质量门禁（frontend/）
corepack pnpm install
corepack pnpm lint && corepack pnpm typecheck && corepack pnpm test:coverage && corepack pnpm build

# 端到端测试（frontend/；需要后端运行，默认 http://localhost:8080）
corepack pnpm exec playwright install chromium
corepack pnpm e2e
```

- 测试与本地联调必须使用隔离的本地数据库、临时存储和 mock/受控模型，禁止继承业务环境变量或连接生产；版本管理的专门隔离步骤见 [`docs/PKB-172-local-acceptance.md`](docs/PKB-172-local-acceptance.md)。
- `corepack pnpm e2e` 会重新生成 `docs/screenshots` 下的截图和 `docs/m5-loop-timing.txt`，跑完工作树出现未提交改动属正常现象，可用 `git checkout -- docs/screenshots docs/m5-loop-timing.txt` 还原。
- MCP 本地开发、令牌签发与外部工具接入见 [`mcp/README.md`](mcp/README.md) 与 [`docs/llm-wiki.md`](docs/llm-wiki.md)；本地联调同样只允许隔离数据库与本地令牌。
- 后端 `verify` 中的真实模型测试默认跳过（隔离要求）；mock profile 验证结构与状态机，不代替真实模型质量评测。

### 常见故障

| 现象 | 排查方向 |
| --- | --- |
| 启动报“启动校验失败…未配置” | 密钥或 DB 变量没进后端进程环境；用一键脚本补读，或改用 mock profile |
| `docker compose up` 报 `DB_USER is required` | `.env` 缺 `DB_USER` / `DB_PASSWORD` / `DB_NAME`，按 `.env.example` 补齐 |
| 5432 / 8080 / 5173 端口被占用 | 停掉占用进程，或改 `.env` 的 `DB_PORT` / `SERVER_PORT`；前端代理目标默认 8080，改后端端口需同步 `frontend/vite.config.ts` |
| 页面白屏或 `/api` 网络错误 | 先确认后端 `/actuator/health` 为 UP，再检查前端代理与 `VITE_API_BASE_URL` |
| 文档长时间“处理中” | 处理是异步的；超过 2 分钟再刷新，仍无变化看后端日志；必要时查看文档文本/切片/向量区分解析、切片与模型故障 |
| 上传被拒或提示冲突 | 检查扩展名白名单、空文件、20MB 上限与内容探测；同名异内容/异名同内容会列出候选，可跳过、独立保留或（功能开启时）生成新版本 |
| 网页采集失败 | 内网地址被拦截、不可达/超时、不是网页（如 PDF）、超过 5MB、没有正文或不支持动态 JavaScript 渲染 |
| 对话报上游限流或本系统 429 | 上游大模型限流稍后重试；本系统 429 查看提示的重试时间并按需调整限流配置 |
| Node 报 engines / 24.15 | Node 版本低于要求；升级到 24.x 较新版本后重开终端 |
| 版本管理按钮不出现或写入 409 | 界面需 `VITE_FILE_REVISIONS=true`，后端需 `app.revisions.enabled=true` 且库在允许范围；409 表示基线/候选/影响范围已变化，刷新后重试 |

## 文档导航

| 主题 | 入口 |
| --- | --- |
| 需求与验收清单 | [`docs/01-需求文档.md`](docs/01-需求文档.md) |
| 总体技术方案（架构、接口、配置、数据模型） | [`docs/02-技术方案.md`](docs/02-技术方案.md) |
| 开发进度与验收证据 | [`docs/04-开发进度.md`](docs/04-开发进度.md) |
| 对象存储全链路改造与迁移回滚 | [`docs/07-R2对象存储全链路改造-实施与迁移说明.md`](docs/07-R2对象存储全链路改造-实施与迁移说明.md) |
| LLM Wiki 本地试点与对照评测 | [`docs/llm-wiki.md`](docs/llm-wiki.md) · [`docs/llm-wiki-evaluation.md`](docs/llm-wiki-evaluation.md) |
| 文档更新与知识一致性方案/复审 | [`docs/PKB-172-v1.1.md`](docs/PKB-172-v1.1.md) · [`docs/PKB-172-review.md`](docs/PKB-172-review.md) |
| 文档版本管理隔离验收矩阵/复跑指南 | [`docs/PKB-172-acceptance.md`](docs/PKB-172-acceptance.md) · [`docs/PKB-172-local-acceptance.md`](docs/PKB-172-local-acceptance.md) |
| MCP 服务接入指南 | [`mcp/README.md`](mcp/README.md) |
| 部署方案（Cloudflare / Pages 登录） | [`docs/03-部署方案-Cloudflare.md`](docs/03-部署方案-Cloudflare.md) · [`docs/09-前端登录与Cloudflare-Pages部署方案.md`](docs/09-前端登录与Cloudflare-Pages部署方案.md) |
| 界面与验收截图 | [`docs/screenshots/`](docs/screenshots/) |
| 记忆时效、记忆改造裁决与 R2 凭据手册 | [`docs/05-记忆时效与版本修复-实施与迁移说明.md`](docs/05-记忆时效与版本修复-实施与迁移说明.md) · [`docs/06-记忆改造需求裁决.md`](docs/06-记忆改造需求裁决.md) · [`docs/08-R2凭据受理与生产切换手册.md`](docs/08-R2凭据受理与生产切换手册.md) |

## 状态、边界与已知限制

- **文档版本管理仅在本地隔离验证**：V21–V25、冲突候选、历史恢复、归并、取消/接管、Wiki 证据迁移与流中撤权位于开发基线 `bd74517`；默认关闭（写入、前端入口、向量复用均关），未合并、推送或部署。已覆盖的合成测试见 `docs/PKB-172-acceptance.md` 第三阶段，但仍有未覆盖项：旧客户端二进制/旧服务集群混跑、真实 Cloudflare Hyperdrive 与远程嵌入、真实断电/远程 S3/R2 故障、跨设备缓存与反向代理注销、真实备份还原、生产大样本成本与延迟、部分章节移动/删句浏览器组合与异步编译交错。
- **升级兼容顺序**：升级旧集群前先停止旧写入与回收任务，部署新应用但保持修订写入关闭，执行 Flyway V21–V25，并先升级所有读取方（含 MCP 对 `alias_of` 的过滤），再按库评估开启；旧回收器不能接管新队列，旧回退演练只适用于无修订业务的专用夹具。`app.revisions.vector-version` 为空时保持向量复用关闭。
- **当前系统限制**：没有独立多用户 ACL/租户隔离；扫描版 PDF 不做 OCR；网页采集只解析静态 HTML，不支持需要 JavaScript 渲染的页面；文件仅支持白名单格式；没有已上线的公开演示站或可宣称的公共在线地址；生产域名、主机、路径、凭据与运维资料不进入本 README。
- **生产版本说明**：2026-12-19 22:43 +08:00 维护记录核对线上运行版本为 `77efc17`、健康 UP，并重试了原 Wiki 编译任务；更早的 `d108b504` 生产拓扑观察（2026-12-19 13:16–13:19 UTC，北京时间 21:16–21:19）属于历史记录。本文不猜测此后生产数据库迁移、Worker 或 Pages 的当前实值；最新生产状态以维护记录为准。
- **界面截图**：`docs/screenshots/` 为端到端测试产物（含合成数据），用于说明真实界面状态，不代表生产数据。
