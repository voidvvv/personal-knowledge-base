# 个人知识库

前后端分离的个人 AI RAG 向量知识库：管理知识库类型，上传文档（txt、md、pdf、docx、xlsx、xls、csv）或采集网页入库，自动切片并向量化（智谱 embedding-3，1024 维），在测试窗口选择知识库与会话（DeepSeek），后端自动检索相关切片作为参考并给出带引用的回答，SSE 流式输出。

| 层 | 技术 |
| --- | --- |
| 后端 | Java 25、Spring Boot 4.2、Spring JDBC + Flyway |
| 前端 | React 19、TypeScript、Vite、antd 6、TanStack Query、Zustand |
| 数据库 | PostgreSQL 17 + pgvector |
| 向量模型 | 智谱 embedding-3（1024 维） |
| 对话模型 | DeepSeek（deepseek-flash），SSE 流式 |
| 文件存储 | 本地目录（默认）或通用 S3 兼容对象存储（Cloudflare R2 / MinIO / AWS S3），`STORAGE_TYPE` 切换 |

相关文档：`docs/01-需求文档.md`（需求与验收清单）、`docs/02-技术方案.md`（设计与接口）、`docs/03-部署方案-Cloudflare.md`（部署计划）、`docs/04-开发进度.md`（开发进度与验收证据）、`docs/07-R2对象存储全链路改造-实施与迁移说明.md`（对象存储切换、迁移、回滚与反向同步）。

启用知识 Wiki、本地 Docker 试点、审核发布及评测用例见 [LLM Wiki 本地试点](docs/llm-wiki.md)。

## 一、前提条件

| 软件 | 版本要求 | 说明 |
| --- | --- | --- |
| JDK | 25（LTS） | 后端编译与运行 |
| Node.js | 24.x（不低于 24.15） | 前端构建与开发服务器 |
| pnpm | 12.x | 不用单独安装，用 `corepack pnpm` 或先 `corepack enable` |
| Docker Desktop | 任意近期版本 | 只用来跑 PostgreSQL（含 pgvector） |
| 大模型密钥 | DeepSeek 与智谱各一个 | 环境变量 `DEEPSEEK_API_KEY`、`ZAI_API_KEY`；没有密钥可用 mock 模式（见下） |

> 密钥可以放在系统级环境变量或用户环境变量里，启动脚本和后端都会读取；只要后端进程的环境里能读到即可。仓库根目录的 `.env` 只给 Docker Compose 用（数据库账号密码），后端不读取它（见 `.env.example` 的说明）。

## 二、一键启动（推荐）

仓库自带两个一键启动脚本（`scripts/` 目录），一条命令依次启动数据库、后端、前端：

```powershell
# Windows（PowerShell，仓库根目录）
powershell -ExecutionPolicy Bypass -File scripts\start.ps1
```

```bash
# macOS / Linux / Git Bash（仓库根目录）
sh scripts/start.sh
```

脚本行为：启动 Docker 数据库并等待健康 → 设置环境变量（数据库账号读 `.env`，密钥读当前环境，Windows 下当前环境没有密钥时再从系统级环境变量补读）→ 启动后端并等待健康检查通过 → 启动前端开发服务器。全部就绪后打印访问地址。

- Windows：后端与前端各开一个新窗口，关闭对应窗口（或在窗口里 Ctrl+C）即停止该服务。
- macOS/Linux：后端与前端在后台运行，日志写入 `backend/backend.log` 与 `frontend/frontend.log`；`sh scripts/start.sh stop` 停止两者。

> 密钥提示：`start.sh` 不会从系统级环境变量补读密钥，要求密钥已经在当前终端的环境里；旧终端里读不到时，重开一个终端，或改用 `start.ps1`。

没有密钥时的 mock 模式（向量与对话都是本地假实现，功能可以走通，回答是占位文本）：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\start.ps1 -MockProfile
```

```bash
sh scripts/start.sh --mock
```

### 使用托管数据库（以 Neon 为例）

`.env` 里的五个 DB 变量改成托管库的值即可（`DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USER` / `DB_PASSWORD`）；Neon 连接串里没写端口就是 5432。表结构不用手工建：后端启动时自动执行 Flyway 迁移创建。

如果这个库已经手工执行过迁移脚本（启动报 `Found non-empty schema ... no schema history table` 就是这种情况），在 `.env` 里补两行让它认领已有结构、不重放迁移：

```
FLYWAY_BASELINE_ON_MIGRATE=true
FLYWAY_BASELINE_VERSION=3 # 已手工执行到的最大迁移版本
```

启动脚本检测到 `DB_HOST` 不是本机地址（localhost / 127.0.0.1 / ::1，空按本机算）时，跳过本地数据库容器并只提示主机名，其余步骤不变；本地模式行为不变。连接信息放在系统环境变量里时按同样的规则判断：`DB_HOST` 先取进程环境变量，没有再读 `.env`，两边都没有按本机算——取值顺序与 docker compose 解析 `${DB_USER}` 等变量的顺序一致。

表结构由后端启动时自动创建：Flyway 显式管理 public schema，public 不存在时后端会自建（手工 `DROP SCHEMA public` 后也能正常启动并建完全部表；老版本在 public 缺失时会报 `3F000 no schema has been selected to create in`）。托管库里不要手工 DROP SCHEMA public。

## 三、手动启动（三步）

```bash
# 1. 数据库（仓库根目录；首次先复制 .env.example 为 .env，按需修改数据库密码）
docker compose --env-file .env -f deploy/docker-compose.yml up -d

# 2. 后端（backend/ 目录）
#    PowerShell 先把密钥取进当前进程：
#      $env:DEEPSEEK_API_KEY = [Environment]::GetEnvironmentVariable('DEEPSEEK_API_KEY','Machine')
#      $env:ZAI_API_KEY      = [Environment]::GetEnvironmentVariable('ZAI_API_KEY','Machine')
#    数据库三个变量（DB_NAME / DB_USER / DB_PASSWORD）也要在当前进程环境里，
#    值与 .env 保持一致。
./mvnw spring-boot:run                 # Windows PowerShell: .\mvnw.cmd spring-boot:run；CMD: mvnw.cmd spring-boot:run

#    没有密钥时用 mock profile：
./mvnw spring-boot:run -Dspring-boot.run.profiles=mock

# 3. 前端（frontend/ 目录）
corepack pnpm install                  # 首次
corepack pnpm dev                      # http://localhost:5173
```

就绪判断：`http://localhost:8080/actuator/health` 返回 `{"status":"UP"}`；浏览器打开 http://localhost:5173 能看到左侧导航（总览 / 知识库 / 文档管理 / 知识库测试）。

## 四、默认地址

| 地址 | 用途 |
| --- | --- |
| http://localhost:5173 | 前端管理页面 |
| http://localhost:8080/actuator/health | 后端健康检查 |
| http://localhost:8080/swagger-ui.html | 接口文档（开发用） |
| http://localhost:5432 | PostgreSQL（仅本机） |

## 五、5 分钟核心闭环（首次使用）

1. **建知识库**：左侧导航"知识库"→ 右上角"新建知识库"→ 填名称（如"产品资料"）→ 保存。
2. **上传文档**："文档管理"→"上传文档"→ 选择刚才的知识库 → 拖入一个 txt/md/pdf/docx/xlsx/xls/csv 文件（单文件 ≤ 20MB）→"开始上传"。
3. **等待处理完成**：列表里该文档的状态从"待处理/处理中"变为"完成"（小文件一般几秒到十几秒）。点"查看"打开详情抽屉，可以看到全部切片、每片的向量维度与前 8 维预览，向量可一键复制完整数值。
4. **对话测试**："知识库测试"→ 左上角选择知识库 → 输入问题（如文档里写明的某个事实）→ 发送。回答流式输出，下方"引用来源"列出命中的切片（可点击"查看切片"跳转到文档详情对应切片）。
5. **采集网页**（可选）："文档管理"→"网页采集"→ 填一个公开 http/https 网页地址 → 选择知识库 →"开始采集"。受理后状态同上，采集的是正文文本。

刷新测试页会回到"选择一个知识库开始测试"的引导态（会话只在当前窗口存在，后端会保留一段时间用于排障，超期自动清理）。

## 六、更换模型与密钥

模型与密钥全部通过环境变量配置（见 `.env.example` 与 `docs/02` 第 10 章），不改代码即可更换：

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `DEEPSEEK_API_KEY` / `ZAI_API_KEY` | 无（必填） | 两个大模型密钥；mock profile 下可留空 |
| `DEEPSEEK_BASE_URL` | https://api.deepseek.com | 对话模型地址，测试时可指向本地假服务 |
| `DEEPSEEK_CHAT_MODEL` | deepseek-flash | 对话模型名 |
| `ZHIPU_BASE_URL` | https://open.bigmodel.cn/api/paas/v4 | 向量模型地址，测试时可指向本地假服务 |
| `ZHIPU_EMBEDDING_MODEL` / `ZHIPU_EMBEDDING_DIMENSIONS` | embedding-3 / 1024 | 向量模型与维度（维度必须与库表一致，否则启动失败） |
| `RAG_TOP_K` / `RAG_MIN_SIMILARITY` / `RAG_QUERY_REWRITE_ENABLED` | 5 / 0.5 / true | 检索参数（带入 prompt 的切片数 / 相似度阈值 / 是否查询改写） |
| `CHAT_HISTORY_ROUNDS` | 6 | 带入 prompt 的历史轮数 |
| `RATE_LIMIT_CHAT_PER_MINUTE` 等 | 120 / 20 / 10 | 限流（一般 / 对话 / 上传采集），按客户端 IP |

密钥只存在于后端进程环境里，不出现在前端代码、API 契约与仓库里；前端只调用 `/api/v1/**`。

## 七、常见故障处理

| 现象 | 原因与处理 |
| --- | --- |
| 后端启动失败："启动校验失败，请检查以下环境变量：DEEPSEEK_API_KEY 未配置…" | 密钥没进后端进程环境。用一键脚本（自动补读系统级变量），或手动设置后再启动；没有密钥时用 `-MockProfile` / `--mock` |
| 后端启动失败提到 DB_NAME/DB_USER/DB_PASSWORD | 数据库账号变量没进后端进程环境；与 `.env` 保持一致设置到进程环境 |
| `docker compose up` 报 DB_USER is required | `.env` 缺 DB_USER/DB_PASSWORD/DB_NAME，按 `.env.example` 补齐 |
| 5432/8080/5173 端口被占用 | 停掉占用进程，或改 `.env` 的 `DB_PORT` / `SERVER_PORT`（前端代理目标固定 8080，改后端端口需同步改 `frontend/vite.config.ts`） |
| 打开 5173 白屏或 /api 报网络错误 | 后端没启动或没通过健康检查；先确认 `/actuator/health` 返回 UP |
| 文档一直"处理中" | 处理是后台异步的；超过 2 分钟还没到终态，点"刷新"，再不行看后端日志（`backend/backend.log` 或控制台） |
| 上传被拒收 | 弹窗内红色标签说明原因：扩展名不在白名单（txt/md/pdf/docx/xlsx/xls/csv）、空文件、超过 20MB；改了扩展名的文件由后端按内容检测拒收 |
| 网页采集失败 | 弹窗内联报错说明原因：内网地址被安全策略拦截、不可达/超时、不是网页（如 PDF）、超过 5MB、没有正文（部分页面需要 JavaScript 渲染，本期不支持） |
| 对话报 LLM_RATE_LIMITED | 上游大模型限流，稍后重试；本系统自身限流 429 时提示重试时间 |
| 控制台中文乱码 | Windows GBK 控制台显示问题，不影响功能；重要日志可重定向到文件查看 |
| Node 相关报错提到 engines / 24.15 | Node 版本低于 24.15；换到 24.x 的较新版本（如 24.23.0）后重开终端 |

## 八、开发与测试

```bash
# 后端质量门禁（backend/）
./mvnw verify                          # 单测+集成测试（Testcontainers）+ Checkstyle + ArchUnit + JaCoCo（行覆盖 ≥ 80%）

# 前端质量门禁（frontend/）
corepack pnpm lint && corepack pnpm typecheck && corepack pnpm test:coverage && corepack pnpm build

# 端到端测试（frontend/；需要后端已启动，默认 http://localhost:8080）
corepack pnpm exec playwright install chromium      # 首次：装浏览器到用户目录缓存
corepack pnpm e2e                                   # 全部端到端用例
```

e2e 用例清单与 12.5.4 的对应关系见 `docs/04` 的 M5 章节。

> 注意：`pnpm e2e` 会重新生成 `docs/screenshots` 下的截图和 `docs/m5-loop-timing.txt`，跑完工作树会出现未提交的改动，这是正常现象。

## 九、已知限制（交付说明）

| 限制 | 说明 |
| --- | --- |
| 需要 JavaScript 渲染的网页抓不到正文 | 采集只解析服务端返回的 HTML 静态正文；抓不到正文时文档置为 FAILED 并提示"可能需要 JavaScript 渲染"。 |
| 扫描版 PDF 不做 OCR | 没有文本层的 PDF 按解析失败处理并说明原因，不产出切片。 |
| 没有登录鉴权 | 只适合在本地或内网使用；放到公网前必须加访问控制（见 docs/02 14.3 的部署前提）。 |
| 尚未部署上线 | Cloudflare 上流式输出（SSE）的表现没有实测，仅有部署计划文档（docs/03）。 |
| 重定向到内网的拦截由集成测试覆盖 | 未在真实网络上复现；真实网络环境下的行为以测试结论为准。 |

## 十、v2 开发环境（独立测试库 kb-dev-v2）

v2 开发与测试一律用本地独立测试库：Docker 容器 kb-dev-v2（PostgreSQL 17 + pgvector，端口 5433），与 v1 的 kb-postgres（5432）和线上 Neon 完全隔离。
**铁律：开发构建绝不连 Neon。** 后端启动时 Flyway 自动建表，测试库可随时卸载重来。

| 项 | 值 |
| --- | --- |
| 容器 | kb-dev-v2（compose 项目同名，文件 deploy/docker-compose.dev-v2.yml） |
| 镜像 | pgvector/pgvector:pg17（复用本机已有镜像，未新拉取） |
| 端口 | 5433（宿主机）→ 5432（容器内） |
| 库 / 用户 / 密码 | knowledge_base_dev / kb_dev / kb-dev-v2-local（开发专用，可公开） |
| 数据卷 | kb-dev-v2-pgdata（具名卷） |
| 初始化卷 | kb-dev-v2-init（具名卷，存放初始化脚本 01-init.sql；启动前由 dev-db 脚本保证与仓库 deploy/init/dev-v2-init.sql 一致） |
| 网络 | kb-dev-v2-net（具名网络） |
| 连接文件 | 仓库根目录 .env.dev（被 .gitignore 忽略，不提交；样例 .env.dev.example 已提交，复制为 .env.dev 即可用） |

启动 / 卸载（两种 shell 同效）：

```bash
sh scripts/dev-db.sh up      # 启动容器 + 等待健康 + 确保 vector 扩展
sh scripts/dev-db.sh down    # 卸载 = 删容器 + 数据卷 kb-dev-v2-pgdata + 初始化卷 kb-dev-v2-init（不存在则跳过）+ 网络 kb-dev-v2-net，不留别的
```

```powershell
powershell -ExecutionPolicy Bypass -File scripts\dev-db.ps1 up
powershell -ExecutionPolicy Bypass -File scripts\dev-db.ps1 down
```

这个容器一律经 dev-db 脚本启停（上面的 `sh scripts/dev-db.sh up|down` 或 `dev-db.ps1`），不要直接用 `docker compose` 起——绕过脚本时全新环境的初始化卷是空的，vector 扩展不会被建出来。

起不来（比如 Exited 127）先看挂载：`docker inspect kb-dev-v2` 的 Mounts 里应该是两个具名卷（kb-dev-v2-pgdata 数据、kb-dev-v2-init 初始化脚本），不应该有指向某个工作树的路径；**不要自己删卷**（kb-dev-v2-pgdata 里是本地测试库的全部数据），拿不准就停下来问项目经理。

### v2 开发/测试各一条命令

后端、前端、后端测试、端到端都显式带上测试库五变量（.env.dev 的值），进程环境里的同名变量（本机是 Neon 的连接参数）会被覆盖，绝不会打到 Neon：

```bash
# 启动后端（backend/ 目录，端口 8081）
DB_HOST=localhost DB_PORT=5433 DB_NAME=knowledge_base_dev DB_USER=kb_dev DB_PASSWORD=kb-dev-v2-local SERVER_PORT=8081 ./mvnw spring-boot:run

# 启动前端（frontend/ 目录，端口 5174，代理指向 8081）
KB_PROXY_TARGET=http://localhost:8081 corepack pnpm dev --port 5174 --strictPort

# 后端测试（backend/ 目录；Testcontainers 自管容器，不用测试库，也绝不碰 Neon）
./mvnw verify

# 端到端（frontend/ 目录；需后端已启动。前端由 playwright webServer 自起在 KB_E2E_FRONT_ORIGIN 的端口上，不再需要手动起 vite；KB_E2E_* 换端口避免占 5173；后端直连走 KB_E2E_API_ORIGIN）
KB_PROXY_TARGET=http://localhost:8081 KB_E2E_API_ORIGIN=http://localhost:8081 KB_E2E_FRONT_ORIGIN=http://localhost:5174 corepack pnpm e2e
```

（跑完后 `docs/screenshots` 与 `docs/m5-loop-timing.txt` 会被重写，用 `git checkout -- docs/screenshots docs/m5-loop-timing.txt` 还原，不要提交。）

> 注意：连的库不是默认库名 knowledge_base_dev 时（如评审自建库），e2e 必须带 `KB_E2E_DB_NAME=<库名>`：kb-description 用例要 `docker exec` 进容器对连接库做数据手术（把自建库的描述清空模拟存量库），库名按默认值拼命令时手术按主键打不到行、该用例失败（M5A 评审 C1）。容器名同理可用 `KB_E2E_DB_CONTAINER` 覆盖。

> 注意：前端不在默认 5173 端口时（如 5174），后端进程环境要加 `CORS_ALLOWED_ORIGINS=http://localhost:5173,http://localhost:5174`（跨站写校验默认只放行 5173；该变量非空时完全覆盖默认列表，5173 也要带上）。

> 注意：端到端连跑时后端要放限流余量，否则快速多遍/全量会把 127.0.0.1 的令牌桶打爆，从第 7-8 遍起
> 陆续 429（表现：对话页气泡报"生成失败"、切库确认 DELETE 静默失败、建库 429），看起来像偶发失败。
> 给后端进程加 `RATE_LIMIT_DEFAULT_PER_MINUTE=600 RATE_LIMIT_CHAT_PER_MINUTE=600
> RATE_LIMIT_INGEST_PER_MINUTE=120`（2026-12-07 第二十六章的偶发失败修复批次定位并验证）。

> PowerShell 用户：五个 DB 变量与 `SERVER_PORT` 用 `$env:名字 = '值'` 设进当前进程（照第三节的手法，密钥从 Machine 级补读），再 `.\mvnw.cmd spring-boot:run`；前端与端到端同理（`$env:KB_PROXY_TARGET` 等）。

> M4 起（2026-12-07；评审批次 S-1/S-3 同日修订）：e2e 全量跑 MCP 管理页用例还需两个变量——MCP 服务（wrangler dev）在跑且带 `KB_M4_MCP_URL=http://localhost:8789` 与 `KB_M4_MCP_TOKEN=<本地令牌>`（`node scripts/issue-local-token.mjs --label m4-e2e --db <库名>` 签发——用例的日志断言按令牌标签匹配，默认 `m4-e2e`，签发其他标签时须设 `KB_M4_TOKEN_LABEL` 同步；未设令牌时该用例整组跳过，不算失败）。MCP 服务允许来源要含页面前端端口：本地在 gitignored 的 `mcp/.dev.vars` 的 `MCP_ALLOWED_ORIGINS` 里追加（见下节）。不可达地址夹具默认动态向系统申请空闲端口（评审 S-1 修改——MCP 服务被编排到 8791 也不再冲突），需要固定死地址时可用 `KB_M4_MCP_DEAD_URL` 指定。

> e2e 连跑时后端进程建议带限流放宽三变量（快速连跑限流器会 429：删除被吞、建会话被拒）：`RATE_LIMIT_DEFAULT_PER_MINUTE=600 RATE_LIMIT_CHAT_PER_MINUTE=600 RATE_LIMIT_INGEST_PER_MINUTE=120`（2026-12-07 补充，根因见 docs/04 二十七章）。

测试库账号密码是开发专用值，写进样例与文档即可；**不要把任何模型密钥写进文件**，密钥只在进程环境里流转。

### MCP 的本地开发和测试（M3，2026-12-07）

MCP 服务（mcp/，V3 里程碑交付）本地开发与测试一律连本地测试库，绝不连 Neon。同一 Worker 代码、同一绑定 API：生产经 Hyperdrive 连 Neon（升级部署时创建配置，docs/03 13.2/13.4），本地经 Hyperdrive 本地模拟直连 kb-dev-v2（2026-12-07 四路探针实测通过，docs/02·16.14）：

```bash
# 终端（mcp/ 目录）：连接串值 = .env.dev 五变量拼成 postgres://kb_dev:<密码>@localhost:5433/knowledge_base_dev
CLOUDFLARE_HYPERDRIVE_LOCAL_CONNECTION_STRING_HYPERDRIVE="postgres://kb_dev:<密码>@localhost:5433/knowledge_base_dev" corepack pnpm exec wrangler dev
# 端点 http://localhost:8788/mcp；mcp/.dev.vars 只放 ZAI_API_KEY 与 MCP_ALLOWED_ORIGINS（不含数据库连接串）
```

老板本地验收顺序（详见 docs/02·16.18）：起后端（8081）→ 界面建库传文档 → 对本地库签发本地测试令牌（docs/03 13.3）→ 起 wrangler dev → `claude mcp add --transport http kb-local http://localhost:8788/mcp --header "Authorization: Bearer <本地测试令牌>"` → 列出并调用三工具，读到的就是主应用刚写入测试库的真实数据。

### MCP 本地测试（M3 交付，2026-12-07）

> 想把 MCP 服务装进 Claude Code 或别的 AI 工具（作为使用者接入线上服务）：见 `mcp/README.md`。

安装、配置、启动、签发本地令牌、停止、清理的完整流程（设计依据 docs/02·16.18，本地一律连 kb-dev-v2，绝不连 Neon）：

```bash
# 1) 安装（Node 24 + pnpm；wrangler 是 mcp 工程的开发依赖，固定版本，不走 npx）
cd mcp && corepack pnpm install        # ERR_PNPM_IGNORED_BUILDS 报错可接受（02·16.2，包链接照常完成）

# 2) 目标库先有表（评审 F3 修正的顺序）：全新空库先启动一次主应用后端（backend/ 目录，端口随意，DB_NAME 指向目标库），
#    Flyway 自动建表后停掉；已有表的库跳过这一步——角色授权的 GRANT SELECT 要求目标库已有表。
DB_HOST=localhost DB_PORT=5433 DB_NAME=<库名> DB_USER=kb_dev DB_PASSWORD=kb-dev-v2-local SERVER_PORT=8082 ./mvnw spring-boot:run

# 3) 配置
#    数据库：kb-dev-v2 上建 MCP 专用角色 mcp_ro（最小权限，16.1）并对目标库授权：
#    （密码推荐走环境变量 KB_MCP_ROLE_PASSWORD，不进 shell 历史——F5；也可作为第 3 个参数）
export KB_MCP_ROLE_PASSWORD='<角色密码>'
sh scripts/dev-db-mcp-role.sh up <库名>
#    密钥：从系统级环境变量生成 mcp/.dev.vars（gitignored；只放 ZAI_API_KEY 与 MCP_ALLOWED_ORIGINS）
powershell -ExecutionPolicy Bypass -File mcp/scripts/dev-vars.ps1
#    数据库连接串不落文件：启动命令的环境变量注入（Hyperdrive 本地模拟）
# 4) 启动（8788；被占用就换端口并自行记录）
CLOUDFLARE_HYPERDRIVE_LOCAL_CONNECTION_STRING_HYPERDRIVE="postgres://mcp_ro:<角色密码>@localhost:5433/<库名>" corepack pnpm exec wrangler dev --port 8788
# 5) 签发本地令牌（只对本地测试库；明文只显示一次）
node scripts/issue-local-token.mjs --label owner --db <库名>
# 6) 测试：curl 协议级检查或跑本地端到端脚本
#    （「未匹配」用例依赖数据环境：换数据时加 --no-match-question 换问题；失败时脚本会打印匹配到的库与相似度——F6）
node scripts/local-e2e.mjs --token <本地令牌>
# 7) 停止与清理：终端 Ctrl+C（或停掉启动进程）；删 .dev.vars；删库时先撤角色（down 不需要密码）：
#    sh scripts/dev-db-mcp-role.sh down <库名>
```
