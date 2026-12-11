# 个人知识库项目 · Cloudflare 部署计划

| 项 | 值 |
|---|---|
| 版本 | v0.13（2026-12-10 按老板当天的决定把上线计划搁置、以局域网验收为标准：第 14 章整章标【上线搁置】，内容原样保留；附录 G、H 随上线计划搁置；新增第 15 章“局域网验收环境怎么搭”，一步一步的清单，含要老板批准的事；TL;DR 与待办同步 v3.2 注记。上一版 v0.12 为 2026-12-09 三份文档（01/02/03）对齐后的版本：14.7 每日备份改两件事——R2 这次不开通（R2 只是备选），备份落本机备份目录，并写明没有异地副本的风险；14.13 更新为已定四件备查、部署前没有还开着的拍板项；第 14 章与附录 G、H 的正式子域写实 kb.zhaoruixi.com（2026-12-09 老板定）。上一版 v0.11（2026-12-09，v3 部署批次：新增第 14 章与附录 G、H——14.1-14.4 与 18 处原处注记为上一批（96bbee8）所写，本批写完 14.5-14.14 与附录 G、H；里程碑二部署版本=main 加巡检间隔一处改动（14.5 开头）；MCP 允许列表提前到里程碑二部署日（14.8）；回退删 Flyway 历史行以《02》17.2.5 修订后的为准（14.6）。上一版 v0.10（2026-12-07）为 M6 预备批次评审批次：按评审报告（outbox/review-m6-prep.md）修订第 13 章与附录 F——13.8 重写为三组结构（老板到场前/必须老板在场/收尾）并重排部署当天流程（卸载演练挪到令牌签发之前、探活与验收一律用正式域名、workers.dev 只作备选探活点）、重放清单改为 5′→3→6→6b→7→8（先删 flyway_schema_history 的 V6 历史行再重启后端让 Flyway 重建 MCP 两表，附录 F 补"重装必读"）、13.2/13.4/13.8 连接串不进命令行与存放销毁口径补齐、13.3 补 label 唯一与令牌存放、13.6 复核加 DNS 页、README 第十节 npx 残留对齐。上一版 v0.9（2026-12-07）为 M6 预备批次：核对第 13 章与附录 F 对齐实现并实测修订，新增 13.8。基线 v0.5 对齐《02-技术方案》v2.0.0 第 16 章，v0.10 对齐其 v2.0.9） |
| 文档负责人 | 个人知识库项目运维 |
| 状态 | 待评审；部署优先级低，不阻塞开发 |
| 关联仓库 | personal-knowledge-base |
| 关联事项 | Orca item #55 |

## 1. 结论先行（TL;DR）

1. **Java 后端无法运行在 Cloudflare Workers / Pages 上**（二者只执行 JS/WASM）。需求 3 固定了 Java 后端，所以"整个项目 100% 跑在 Cloudflare 上"不可行，本计划采用混合架构。
2. 推荐架构：**前端 → Cloudflare Pages；后端 + PostgreSQL(+pgvector) → 自有源站（家用常开电脑或廉价 VPS）以 Docker Compose 运行，经 Cloudflare Tunnel 暴露公网**。无需公网 IP、无需开路由器端口，HTTPS 由 Cloudflare 自动签发。
   - v3 注记（2026-12-09，第 14 章）：本条被第 14 章取代：后端放老板的京东云服务器（02·20.1 的 D78；4 核 8 GB、磁盘可用 100+ GB、上面还跑着别的服务，不能动它们），数据库用 Neon（服务器上不跑 postgres），前端与后端同机同域、由服务器上已有的反向代理发布（14.1）；数据库放源站的写法不再成立。
3. 数据库与后端同源站，**不向公网暴露任何数据库端口**；备选：Neon / Supabase 托管 Postgres（开发早期用过 Neon，见 `DatabaseConfig.java`）。
4. LLM API（DeepSeek 会话 / 智谱 embedding）只由后端调用，**API Key 永不进前端**。
5. §10 列出 5 事项待 Owner 确认，上线前拍板即可，不阻塞开发。（v3 注记（2026-12-09 对齐批次）：五项已全部有关闭答复，见 §10 表后的 v3 回填块；部署前没有还开着的拍板项，见 14.13【上线搁置】。）
6. **v0.5 追加**：MCP 服务（Cloudflare Workers）的部署与卸载见第 13 章；主应用（前端 Pages + 后端源站 Tunnel）的上线计划维持不变，本次不动。（v3.2 注记（2026-12-10）：老板决定上线计划搁置，第 14 章随上线计划搁置；这一版不上线，局域网验收环境的搭建见第 15 章。）
7. **v3.2（2026-12-10）**：老板决定上线计划搁置，以本地局域网验收为标准；上线在开发验收完毕后重新讨论。第 14 章整章标【上线搁置】（内容原样保留），附录 G、H 一并随上线计划搁置；局域网验收环境怎么搭见第 15 章（读者是老板本人或照着做的同事）。MCP 线上照旧不重新部署，线上还是现在的三个工具；MCP 的验收改在本地（本地运行 MCP、连本地测试库，老板亲自用 Claude Code）。

## 2. 总体架构

```
                  ┌──────────── Cloudflare（免费版即可）────────────┐
                  │  Pages: kb.<域名>       Tunnel: kb-api.<域名>   │
                  │ （前端静态资源）      （仅后端 API，Access 可选加固）│
                  └───────┬──────────────────────────┬─────────────┘
                          │ HTTPS                    │ 加密出站隧道
 浏览器 ──────────────────┤                          │
                          │                          ▼
                          │          ┌─────────────────────────────────┐
                          └─────────►│ 源站（家用常开电脑或廉价 VPS）     │
                                     │  Docker Compose：               │
                                     │   ├─ backend（Java，内网 8080）   │
                                     │   ├─ postgres（pgvector 镜像）   │
                                     │   └─ cloudflared（Tunnel 客户端）│
                                     └──────────────┬──────────────────┘
                                                    │ HTTPS 出站
                                     ┌──────────────▼──────────────────┐
                                     │ DeepSeek API（会话）             │
                                     │ 智谱（embedding）                │
                                     └─────────────────────────────────┘
```

**请求路径**：浏览器只与 Cloudflare 通信；cloudflared 从源站**向外**建立加密隧道（源站不开任何入站端口）；后端出站调用 DeepSeek/智谱。

> v3 注记（2026-12-09，第 14 章）：本节的架构图是 v1 形态（前端 Pages、kb-api 分域、源站含 postgres）。v3 形态见 14.1 与附录 G：前后端同机同域、数据库在 Neon（服务器上没有 postgres）、接入走“解析直连+代理”（域名已备案，14.3），Tunnel 降为备选（14.3 备选段）。

## 3. 环境规划

| 环境 | 用途 | 组成 | 位置 |
|---|---|---|---|
| dev | 日常开发联调 | PostgreSQL 17 + pgvector（Docker） | 本机，仓库 `deploy/docker-compose.yml` |
| prod | 上线 | backend + postgres + cloudflared（附录 B） | 源站（§10 待确认） |

### 3.1 dev 环境（已就绪）

dev 数据库由仓库内部署配置启动：`deploy/docker-compose.yml` 加仓库根 `.env`（已 gitignore），**以 `deploy/docker-compose.yml` 实际文件为准**。

| 项 | 值 |
|---|---|
| 镜像 | `pgvector/pgvector:pg17` |
| 容器名 | `kb-postgres` |
| 端口 | `5432`（部署前已验证宿主机空闲） |
| 数据库 | `knowledge_base` |
| 用户 | `kb` |
| 密码 | 在仓库根 `.env`（已 gitignore），模板见 `.env.example` |
| 数据卷 | named volume `kb-infra_kb_pgdata`（`compose down` 保留数据，`compose down -v` 才会删除） |
| 初始化 | `deploy/init/01-init.sql` 创建 `vector` 扩展（仅首次建卷时执行） |
| JDBC | `jdbc:postgresql://localhost:5432/knowledge_base?sslmode=disable` |

- 启动命令（仓库根目录执行）：`docker compose --env-file .env -f deploy/docker-compose.yml up -d`。
- 后端从环境变量读 `DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USER` / `DB_PASSWORD`，JDBC URL 由这五个变量拼装（技术方案 §10.3：`jdbc:postgresql://${DB_HOST}:${DB_PORT}/${DB_NAME}`）。

## 4. 生产部署分项方案

### 4.1 前端 → Cloudflare Pages

> v3 注记（2026-12-09，第 14 章）：本节被第 14 章取代：前端不放 Pages，改为与后端同机同域、由服务器上已有的反向代理发布静态文件（02·20.4；做法见 14.1、14.5 与附录 G）。Pages 保留为备选，启用条件见 02·20.4。

- 接入方式：Pages 连接 Git 仓库，推送到主分支自动构建部署；构建命令 `pnpm build`（pnpm 12.x，lockfile `pnpm-lock.yaml`），产物目录 `dist/`。
- SPA 回退：`frontend/public/_redirects` 写入一行 `/* /index.html 200`（详见附录 E），前端路由刷新不再 404。带查询参数的深链接（技术方案 §9.3 支持 `/documents?documentId=…&chunkId=…` 直接打开文档详情抽屉并定位切片）同样被这条规则回落到入口页面，查询参数不参与路径匹配。
- 环境变量：构建时注入 `VITE_API_BASE_URL`，只填后端地址（如 `https://kb-api.<域名>`）；前端代码不出现任何 Key。前后端不同源，后端侧还要在 `.env` 里把 `CORS_ALLOWED_ORIGINS` 设为 Pages 的域名（技术方案 §10.2）。
- 域名：绑定自定义域名 `kb.<域名>`；`*.pages.dev` 默认域名在大陆可达性一般，正式使用一律走自定义域名。
- 免费额度：每月 500 次构建，个人项目足够。

### 4.2 后端 → 源站 Docker + Cloudflare Tunnel

> v3 注记（2026-12-09，第 14 章）：本节被第 14 章取代：后端挂服务器内部端口（服务器上还有别的服务，不能动它们），由服务器上已有的反向代理接管 kb.<域名> 的转发（14.3、14.5）；`kb-api.<域名>` 分域不再使用；数据库在 Neon（服务器上不跑 postgres）；Access 已定启用（14.4）；Tunnel 降为备选（14.3 备选段）。

前提：域名 NS 托管到 Cloudflare（免费版即可）。

1. Zero Trust 控制台 → Networks → Tunnels → 创建 Tunnel，拿到 `TUNNEL_TOKEN`，写入源站 `.env`。
2. 源站运行 cloudflared 容器：`tunnel --token ${TUNNEL_TOKEN} run`（详见附录 D）。隧道只**出站**，源站不开任何入站端口，在 NAT / 无公网 IP 环境照常工作。
3. 控制台绑定公共主机名：`kb-api.<域名>` → `http://backend:8080`；backend 与 cloudflared 在同一 compose 网络，直接用服务名互通。
4. 私人使用可选套 Cloudflare Access（免费 50 席位），给 `kb-api.<域名>` / `kb.<域名>` 加身份验证层。
5. Spring 配置 `server.forward-headers-strategy=framework`，让后端正确识别代理转发头中的协议 / 域名 / 客户端 IP。
6. 后端内置的定时任务不需要部署侧额外配置：会话清理在应用启动 1 分钟后执行一次，之后每天 03:30（服务器本地时间）执行，删除超过保留期的会话（消息与引用级联删除）；保留天数用 `CHAT_SESSION_RETENTION_DAYS` 调整（默认 30）。源站若在 03:30 没在运行（如家用电脑夜间关机），由下次启动后 1 分钟的那次补上。

后端镜像构建模板见附录 C。Java 不能跑在 Workers / Pages 上，这是后端必须放源站的根本原因；`rag_learning` 目前是纯 Java CLI，转 Spring Boot 后按实际工程调整本节与附录。

### 4.3 数据库（生产）

> v3 注记（2026-12-09，第 14 章）：本节的两案比较被 v3 决定取代：数据库继续用 Neon（02·v2.1.1、20.3），服务器上不跑 postgres；方案 B 即现行形态，迁移与备份的部署做法见 14.6、14.7。

**方案 A（推荐）：与后端同源站，compose 内一个 postgres 服务**

- 用 `pgvector/pgvector:pg17` 镜像，与 dev 同款，迁移成本为零。
- **不映射任何端口到宿主机 / 公网**，仅 compose 内网可达；凭据放源站 `.env`。
- 骨架见附录 B。

**方案 B（备选）：Neon / Supabase 托管 Postgres**

- 二者都支持 pgvector；若源站不稳定（如家用电脑常断电断网）再切换。
- 切换只改源站 `.env` 里的 `DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USER` / `DB_PASSWORD`，应用代码不动。
- 表结构同样由后端启动时自动执行 Flyway 迁移创建，不要在托管库的 SQL 编辑器里手工执行迁移脚本，也不要手工 DROP SCHEMA public；库里已手工建过表时，在 `.env` 设 `FLYWAY_BASELINE_ON_MIGRATE=true` 和 `FLYWAY_BASELINE_VERSION=<已执行到的最大版本>`（见 README"使用托管数据库"一节）。

**备份**

- cron 每日 `pg_dump`，先落到源站第二目录，再上传 Cloudflare R2 留一份异地副本。
- 上线后一周内做一次恢复演练：把 dump 恢复进全新容器，确认 `vector` 扩展在、抽查数据能查。

**升级**

- 表结构变更走 Flyway / Liquibase，随应用启动自动执行，变更可追溯。
- 升级流程：合并代码 → `docker compose -f docker-compose.prod.yml pull && docker compose -f docker-compose.prod.yml up -d`。

### 4.4 大模型 API 接入

| 用途 | 服务 | Key | 调用方 |
|---|---|---|---|
| 会话 / 生成 | DeepSeek | `DEEPSEEK_API_KEY` | 仅后端 |
| 向量 / embedding | 智谱（open.bigmodel.cn） | `ZAI_API_KEY` | 仅后端 |

- Key 只放源站 `.env`，不进前端、不进仓库、不进群聊。
- **会话必须流式**：`stream=true`，后端以 SSE 转发。一是打字机体验，二是规避 Cloudflare 代理 100 秒超时（长回答一次性返回会被 524 掐断）。
- **embedding 在入库时分块同步调用**；文档解析加向量化整条流水线做成**异步任务**：任务表记录状态，前端轮询或 SSE 拿进度。同样是为避开 100 秒超时——长文档一次性处理必然超时。

### 4.5 源站选型（Owner 决策项）

> v3 注记（2026-12-09，第 14 章）：本节被第 14 章取代：源站已定老板的京东云服务器（2026-12-09，02·20.1 的 D78）；家用电脑 / VPS 的比较存档备查。

| 选项 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| 家用常开电脑 | 成本约等于零；数据在手边；Tunnel 方式不需要公网 IP | 断电 / 断网即下线；Windows 更新自动重启，需做好自恢复（§8.1） | 待 Owner 拍板 |
| 廉价 VPS（2C2G，约 ¥30–60/月） | 稳定在线，不受家里网络影响 | 有月成本；海外 VPS 调 DeepSeek / 智谱会略慢 | 待 Owner 拍板 |
| 全 Cloudflare（Workers + Vectorize + Neon） | 免运维 | 放弃 Java，违反需求 3 | 否决 |

推荐顺序：家用常开电脑 → VPS；两者跑同一套 `docker-compose.prod.yml`，切换只是换台机器重新拉起。

## 5. Cloudflare 免费版限制与对策

| 限制 | 数值 | 对策 |
|---|---|---|
| 反向代理超时 | 100 秒（超时返回 524） | 会话走 SSE 流式；文档入库异步化（任务表 + 轮询 / SSE 进度），见 §4.4 |
| 请求体大小 | 100 MB | 技术方案默认单文件 20 MB（`INGEST_MAX_FILE_SIZE_MB`）、单次最多 5 个文件（`INGEST_MAX_FILES_PER_REQUEST`），合计本就在 100 MB 限额之内；后端加前端双重校验 |
| `*.pages.dev` 默认域名 | 大陆可达性一般 | 绑定自定义域名 `kb.<域名>` |
| API 响应缓存 | 边缘可能缓存动态响应 | 后端对 `/api/**` 统一返回 `Cache-Control: no-store` |
| DDoS 防护 / TLS | 免费自带 | 自动签发证书，无需额外配置 |
| Tunnel | 免费 | 无限制项 |

> v3 注记（2026-12-09，第 14 章）：表中 Access 行的“免费 50 席位”座位总数未能核实（02·20.6 第 5 条、02·20.12 的 D86）；v3 已定启用 Access（14.4），座位按发生过一次身份验证的用户计（02·20.13 的 [CF-A3]）。
| Access | 免费 50 席位 | 私人使用足够（是否启用见 §10） |

## 6. 备选与被否决方案

- **Workers + Vectorize + Neon（全 Cloudflare）——否决**：后端要重写成 JS/TS，等于放弃 Java，违反需求 3；数据也要从 pgvector 迁到 Vectorize，检索代码重写。
- **Cloudflare Containers——观察项**：理论上能跑 JVM 镜像，但需 Workers Paid 付费计划（$5/月起）；按需启停、闲置休眠的模型对常驻型个人后端不友好，且引入月成本；**结论仍为"观察项，上线前复核价格与配额"**（列入本文待办）。
  - v3 注记（2026-12-09，第 14 章）：Containers 不再考虑（02·14.3 的 v3 注记），本条作废。
- **经典 VPS + Nginx + certbot——兜底**：若 Tunnel 方案遇到问题（如到 Cloudflare 边缘链路不稳），退回传统方式：VPS 上 Nginx 反代后端，certbot 签证书；代价是需要公网 IP 并开放 443 端口。

## 7. 上线步骤

> v3 注记（2026-12-09，第 14 章）：本节被第 14 章取代（源站已定京东云服务器、同机同域、数据库在 Neon），仅存档；现行的上线做法见 14.3、14.5、14.8。

1. **拍板 §10 五个决策项**。
2. **域名 NS 切到 Cloudflare**（免费版即可），等待 NS 生效。
3. **创建 Tunnel**：Zero Trust 控制台创建，记录 `TUNNEL_TOKEN`。
4. **源站就绪**：安装 Docker，clone 仓库，写 `.env`（生产库密码、`TUNNEL_TOKEN`、`DEEPSEEK_API_KEY`、`ZAI_API_KEY`），确认 `.gitignore` 覆盖 `.env`。
5. **起服务**：`docker compose -f docker-compose.prod.yml up -d`；compose 内已声明依赖顺序 postgres → backend → cloudflared。
6. **绑定 API 域名**：Tunnel 公共主机名 `kb-api.<域名>` → `http://backend:8080`。
7. **部署前端**：Pages 连 Git 构建，注入 `VITE_API_BASE_URL`，绑定 `kb.<域名>`。
8. **端到端验收**：新建知识库类型 → 上传文档 → 网页入库 → 查看 chunks → 带知识库会话且引用生效。
9. **备份与观测就位**：配置每日 cron `pg_dump` 到第二目录并上传 R2，做一次恢复演练；确认 Cloudflare Analytics、Tunnel 健康状态、后端 `/actuator/health` 三处可见。

## 8. 安全清单

> v3 注记（2026-12-09，第 14 章）：“访问范围为私人时启用 Cloudflare Access”已定启用（14.4）；“后端至少做 Token 鉴权”按 02·20.6 的结论执行（Access 在前 + 端口不暴露；共享反代形态下建议开可选加固，见 14.4 第 6 条）；“生产 postgres 不映射任何端口”在 v3 下自动满足（服务器上没有 postgres，数据库在 Neon）。

- 所有 Key 只存源站 `.env`；`.gitignore` 必须覆盖 `.env`，提交前检查一遍。
- 生产 postgres **不映射任何端口**到宿主机 / 公网，仅 compose 内网可达。
- 访问范围为私人时启用 Cloudflare Access（§10 待确认）。
- 后端至少做 Token 鉴权，不能裸奔公网。
- DeepSeek / 智谱 Key 每季度轮换一次。
- 生产不激活 `mock` profile（技术方案 §10.5）：部署环境必须使用真实模型，部署脚本不得激活该 profile。
- Windows 源站补齐自恢复三件套，见 §8.1。

### 8.1 Windows 源站补充

> v3 注记（2026-12-09，第 14 章）：本节随源站选型存档备查（源站已定 Linux 的京东云服务器）；Linux 下的自恢复是 14.5 第 7 步的 restart 策略与 Docker 服务自启，无 Windows 三件套问题。

若源站选家用 Windows 电脑，需保证断电或重启后无人值守自动恢复：

- BIOS / UEFI 开启**来电自动开机**（Restore on AC Power Loss）。
- Docker Desktop 设置随系统**自动启动**。
- compose 所有服务写 `restart: unless-stopped`，容器随 Docker 自动拉起。

三者齐了以后，Windows 更新强制重启也能自动回到服务状态。

## 9. 回滚与观测

**回滚**

- 前端：Pages 保留部署历史，一键回滚到上一个版本。
  - v3 注记（2026-12-09，第 14 章）：同机同域后不再有 Pages 的部署历史；前端退回=重建上一版静态文件（14.9）。
- 后端：镜像一律按 tag 发布（禁用 `latest`）；回滚就是把 compose 里的 tag 改回上一版，再 `up -d`。
- 数据库：表结构由 Flyway / Liquibase 管理，变更可追溯；回滚应用时同步确认 schema 兼容。
- 灾备恢复：用最近的 `pg_dump` 恢复到全新容器，验证 `vector` 扩展已建、抽查检索结果正常。

**观测**

- Cloudflare Analytics：流量与错误率。
- Tunnel 健康状态：Zero Trust 控制台可见隧道在线情况。
- 后端 `/actuator/health`：应用健康检查。
- 可选：上线时用 Orca 自动化定时 curl 健康接口，异常时提醒 Owner。

## 10. 待确认事项（Owner，上线前拍板即可，不阻塞开发）

| # | 事项 | 选项 / 动作 | 说明 |
|---|---|---|---|
| 1 | 源站选型 | 家用常开电脑 / 廉价 VPS | 对比见 §4.5 |
| 2 | 域名 | 已有域名 / 新购一个 | NS 需托管到 Cloudflare |
| 3 | 访问范围 | 私人使用 → 启用 Cloudflare Access；公开 → 后端加鉴权 | 影响安全配置 |
| 4 | API Key 申请 | DeepSeek、智谱各一个，Owner 本人申请 | 只进源站 `.env`，不发群聊 |
| 5 | 备份策略 | 每日 `pg_dump` → 第二目录 + Cloudflare R2 | 确认 R2 开通与额度 |

**v3 回填（2026-12-09，第 14 章）**：上表 1-5 项全部有关闭答复：① 源站=老板的京东云服务器（02·20.1 的 D78；4 核 8 GB、磁盘可用 100+ GB、上面还跑着别的服务，不能动它们）；② 域名=zhaoruixi.com，已备案；③ 访问范围=私人使用，Access 已定启用（14.4）；④ API Key 已在用（v2 交付）；⑤ 备份做法定稿见 14.6、14.7（部署当天执行）。仍开着的清单见 14.13。

## 11. CI/CD 建议

个人项目保持简单，不引 K8s：

- 前端：直接用 Cloudflare Pages 的 Git 集成，推主分支自动构建发布，无需额外流水线。
- 后端：GitHub Actions 构建镜像（模板见附录 C），打 tag 推到 GHCR；源站 `docker compose pull && docker compose up -d` 完成更新。
- 不引入 Kubernetes 或复杂编排，一台源站加 compose 足够。

## 12. 成本估算

> v3 注记（2026-12-09，第 14 章）：“VPS（可选）约 ¥30–60/月”的口径被 v3 决定取代：服务器是老板自己的京东云，费用以项目经理向老板问的答复为准；Pages 行作废（前端同机发布，14.1）；其余照旧。

| 项目 | 费用 | 说明 |
|---|---|---|
| Pages / Tunnel / R2（10GB）/ Access | ≈ 0 | 免费额度内 |
| 域名 | 约 ¥60/年 | 一次性年费 |
| VPS（可选） | 约 ¥30–60/月 | 仅源站选 VPS 时产生 |
| LLM API（DeepSeek / 智谱） | 按量付费 | 用多少付多少 |

个人自用场景下，固定成本基本只有域名；源站选家用常开电脑则没有 VPS 月费。

## 13. MCP 服务（Cloudflare Workers）：部署与卸载

> 本章是 v2 追加（2026-12-06），2026-12-07 按 02·v2.0.4 修订连接与本地测试相关条目。设计依据：
> 《02-技术方案》v2.0.4 第 16 章（16.2 工程形态、16.3 协议、16.5 访问令牌、16.6 数据库连接、
> 16.8 运行日志、16.18 M3 测试策略）。外部事实出处与查阅日期见 docs/02 的 16.17。
> 文中 `<域名>` 表示老板已托管在 Cloudflare 的自有域名。
> 02 的 16.14 技术验证（V-1 至 V-3）已于 2026-12-06 完成（结论与遗留见 02·16.14 v0 验证结果块；
> V-1 数据回环待 Neon 有向量数据后补验），执行本章前先看该结果块。

### 13.1 组成与前提

| 项 | 内容 |
| --- | --- |
| 部署单元 | 一个 Worker：仓库 `mcp/` 目录，名称建议 `kb-mcp` |
| 账号与套餐 | 老板已有 Cloudflare 账号；Workers 免费套餐可跑（无状态服务，无 Durable Object） |
| 数据库 | 现有 Neon 库，不新建库；为 MCP 建专用角色 mcp_ro（只读+日志写入，见 02 的 16.1 权限清单） |
| 连接方式 | Hyperdrive + 原生驱动 pg（02 的 16.6）；开发与测试一律连本地测试库 kb-dev-v2（02 的 16.6/16.18），绝不连 Neon |
| 域名 | 绑定自定义域名 `mcp.<域名>`（Workers Custom Domain） |
| 本地工具 | Node 24 LTS + pnpm；wrangler 为 mcp 工程开发依赖（固定 4.171.0），经 `pnpm exec wrangler` 执行（M3 交付口径，README 第十节），不做全局安装 |
| 前置条件 | 02 第 16.10/16.11 的 V4/V5 迁移已交付（描述向量表）、V6 迁移已交付（MCP 两张表）、V0 技术验证（V-1~V-3）已完成（2026-12-06，v0 报告：V-1 数据回环待数据就绪补验；Claude Code 接入验收由老板亲自执行，见 13.5） |

### 13.2 准备工作（一次性）

1. `wrangler login`（`cd mcp && corepack pnpm install` 之后 `pnpm exec wrangler login`，浏览器授权 Cloudflare 账号）。**升级部署时才做**；开发与测试不登录 Cloudflare、不连 Neon。
2. 在 Neon 为库创建专用角色 `mcp_ro`（SQL 编辑器，以库 Owner 身份执行；权限清单见 02 的 16.1）：

   ```sql
   CREATE ROLE mcp_ro LOGIN PASSWORD '<强密码>';
   GRANT CONNECT ON DATABASE <库名> TO mcp_ro;
   GRANT USAGE ON SCHEMA public TO mcp_ro;
   GRANT SELECT ON kb_category, kb_document, kb_chunk, kb_category_embedding, kb_mcp_token, kb_memo, kb_memo_fact, kb_memo_fact_revision, kb_deleted_memo_fact TO mcp_ro;
   GRANT SELECT (document_id) ON kb_memo_image TO mcp_ro;
   GRANT INSERT, SELECT ON kb_mcp_call_log TO mcp_ro;
   ```

   与 `scripts/dev-db-mcp-role.ps1|sh` 同口径（2026-12-11 里程碑五核对）：`kb_memo_image` 只授 `document_id` 列，仅用于数图片张数，不授整表、不授 `storage_key`/识别文字等其他列。执行前确认主应用迁移已到 V18（`kb_memo_image` 已存在）；授权是部署时的人工步骤，不进迁移脚本。

   保存其非池化连接串（形如 postgresql://mcp_ro:密码@ep-xxx.neon.tech/knowledge_base，末尾带 ?sslmode=require）。
   连接串含 mcp_ro 密码，**存老板本机的密码管理器或本地文件**——不进聊天记录、不进任何被跟踪的文件、不进汇报；
   进 Hyperdrive 命令时按 13.2 第 4 步的写法引用，不让密码出现在命令行上。销毁路径：卸载执行附录 F A 段
   DROP ROLE 后该凭据即自然失效，无需另行处理；中途怀疑泄漏就重置该角色密码（重置后连接串随之更新，
   Hyperdrive 配置需重建，见 13.8 步骤 3/6）。不要复用主应用的数据库账号。
3. 确认主应用迁移已执行（授权对象存在；`kb_memo_image` 需主应用迁移到 V18，`kb_deleted_memo_fact` 需 V17）：
4. 创建 Hyperdrive 配置（升级部署时执行）：连接串（含 mcp_ro 密码）**不进命令行**——先读进 shell 变量再引用，
   shell 历史里只留不含密码的命令模板：

   ```bash
   CONN="$(cat <老板本机的连接串文件路径>)"   # 或 read -s CONN 由老板临时键入
   pnpm exec wrangler hyperdrive create kb-mcp-hd --connection-string="$CONN"
   unset CONN
   ```

   记录命令输出里的配置 id，**部署前把它写进 mcp/wrangler.jsonc 的 hyperdrive[0].id**（替换 placeholder-local-dev-only
   占位值，文件内有注释标注），否则 `wrangler deploy` 会因绑定引用不存在的配置而失败。
   Neon 指南要求非池化连接串（Hyperdrive 自管池化 [N1]）；Hyperdrive 免费版可用 [CF6]；
   连接串存于配置内，Worker 经 HYPERDRIVE 绑定取用（02·16.6）。

> v3 注记（2026-12-09，第 14 章）：按《02》18 章，线上允许列表要加主应用正式域名（14.8 第 1 项）；另建关闭查询缓存的 Hyperdrive 配置与备忘两张表的读授权在里程碑五部署日做（14.8 第 2、3 项）。（v3.2 注记（2026-12-10）：上线计划搁置——允许列表加正式域名、另建无缓存 Hyperdrive 配置、重新部署【上线搁置】归入搁置的上线计划，重新讨论上线时再做；MCP 线上照旧不重新部署。读授权里 `kb_memo`/`kb_memo_fact`/`kb_memo_fact_revision` 的 SELECT 在本地测试库上也要授（本地 MCP 验收要用），做法照 18.7、脚本见 scripts/dev-db-mcp-role.sh；脚本与 13.2 的八表清单同口径，缺表或漏授权时用只读角色跑工具级命中备忘测试会直接报 SQL_FAILED。）


### 13.3 访问令牌：签发与作废

令牌机制见《02-技术方案》16.5：库里只存 SHA-256 哈希。所有 SQL 在 Neon 控制台（或 psql 连 Neon）执行：

```sql
-- 签发：先在本地生成随机令牌，再存哈希
-- 令牌生成（Git Bash）：
--   TOKEN="kbmcp_$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=')"
--   HASH=$(printf '%s' "$TOKEN" | sha256sum | cut -d' ' -f1)
-- 令牌生成（PowerShell；必须用 .NET 加密安全随机源——Get-Random 是伪随机、非加密安全，
--   Microsoft 官方文档明示 "generates pseudorandom numbers, which isn't cryptographically secure"：
--   https://learn.microsoft.com/en-us/powershell/module/microsoft.powershell.utility/get-random ，2026-12-06 查阅；
--   下述命令已在 Windows PowerShell 5.1 实测可用，产出 43 字符 Base64URL（无填充），与 02·16.5 声明的令牌格式一致）：
--   $b=[byte[]]::new(32);[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
--   $t='kbmcp_'+[Convert]::ToBase64String($b).TrimEnd('=').Replace('+','-').Replace('/','_')
--   $h = [BitConverter]::ToString([Security.Cryptography.SHA256]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes($t))).Replace('-','').ToLower()
INSERT INTO kb_mcp_token (id, token_hash, label)
VALUES (gen_random_uuid(), '<上面算出的 64 位十六进制哈希>', '<使用者标签，如 owner>');
-- 签发后把 TOKEN 明文交付本人（一次性），不留存
-- label 必须唯一：作废按 label 匹配会命中全部同名未作废行，两人用同一 label 会一次作废两人
```

令牌明文与连接串同一存放口径：**由使用者在本地密码管理器存**——不进聊天记录、不进任何被跟踪的文件、
不进汇报；怀疑泄漏立即按上行 SQL 作废并重签；卸载（附录 F A 段删 kb_mcp_token 表）后全体令牌自然失效。
签发时告知使用者：任何有效令牌都能拉取全部调用方的运行日志（含问题摘要 200 字；互见口径见 02·16.8）。

```sql
-- 作废其中一个人（立即生效，不影响其他人）
UPDATE kb_mcp_token SET revoked_at = now() WHERE label = '<使用者标签>' AND revoked_at IS NULL;
-- 查看令牌清单（不含明文）
SELECT label, created_at, revoked_at FROM kb_mcp_token;
```

### 13.4 部署步骤

| 步骤 | 命令 / 操作 | 说明 |
| --- | --- | --- |
| 1 | `cd mcp && pnpm install` | 安装依赖（Node 24 + pnpm，非全局） |
| 2 | 写 `mcp/.dev.vars`（本地测试用，gitignore） | 只放 ZAI_API_KEY、MCP_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173；**数据库连接串不进 .dev.vars**：本地连 kb-dev-v2，连接串经环境变量 CLOUDFLARE_HYPERDRIVE_LOCAL_CONNECTION_STRING_HYPERDRIVE 注入（02·16.6/16.18、README 第十节），绝不连 Neon |
| 3 | `pnpm exec wrangler secret put ZAI_API_KEY` | 线上密钥，交互输入 |
| 4 | 连接串不进命令行（读进 shell 变量再引用，写法见 13.2 第 4 步）：`pnpm exec wrangler hyperdrive create kb-mcp-hd --connection-string="$CONN"` | 建 Hyperdrive 配置（免费版可用 [CF6]）；Neon 指南要求非池化连接串 [N1]；连接串存配置内，Worker 经 HYPERDRIVE 绑定取用（02·16.6）；**记录返回的配置 id，部署前写进 mcp/wrangler.jsonc 的 hyperdrive[0].id**（替换 placeholder-local-dev-only 占位值，文件内有注释标注），否则 deploy 因绑定引用不存在的配置而失败；与 13.2 第 4 步是同一件事，此处为部署流程内的执行点 |
| 5 | 核对 `mcp/wrangler.jsonc` 的 `vars`（仓库已提交，部署当天无需动手写） | 值与 02·16.4/16.3 默认一致即过：MCP_ALLOWED_ORIGINS（本地前端两个来源）、KB_MATCH_TOP_N=3、KB_MATCH_MIN_SIMILARITY=0.50、RAG_TOP_K=5、RAG_MIN_SIMILARITY=0.5、RAG_CANDIDATE_LIMIT=10（02·16.4/16.9 参数默认值；相似度门槛经 16.14 V-8 校准后可调）、MCP_RATE_LIMIT_PER_MIN=60（限流，02·16.3）；线上允许列表同样配本地前端两个来源（管理页只跑在本地） |
| 6 | `pnpm exec wrangler deploy` | 部署到 `*.workers.dev/mcp`（部署前 hyperdrive[0].id 已是真实配置 id，见第 4 步说明） |
| 7 | 绑定自定义域名 `mcp.<域名>` | 控制台：Workers & Pages → kb-mcp → Settings → Domains & Routes → Add Custom Domain；或 wrangler.jsonc 的 routes 配 `custom_domain: true` 后重新 deploy。部署当天的顺序按 13.8：绑定排在卸载演练之后、探活与验收之前（`wrangler delete` 会连自定义域一并删除，演练后再绑定只需绑一次、证书只等一次） |
| 8 | 线上 URL | `https://mcp.<域名>/mcp` |

> v3 注记（2026-12-09，第 14 章）：第 5 步的 `MCP_ALLOWED_ORIGINS` 还要加主应用正式域名——这步重部署已提前到里程碑二部署日（项目经理 2026-12-09 定，14.8 第 1 项）；关闭查询缓存的 Hyperdrive 配置与读授权仍在里程碑五部署日（14.8 第 2-4 项）。（v3.2 注记（2026-12-10）：上线计划搁置——加正式域名与重新部署【上线搁置】归入搁置的上线计划，重新讨论上线时再做；MCP 线上照旧不重新部署。读授权里备忘两表的 SELECT 在本地测试库上也要授（本地 MCP 验收要用）。）

注：第 5 步的配置项说明见 02 的 16.4 参数表与 16.3（限流变量）；wrangler.jsonc 的 routes 自定义域名写法见 Cloudflare 官方 Custom Domains 文档（02 的 [CF4]）。

### 13.5 线上验收（老板亲自执行）

> **v0 验证后的调整（2026-12-06）**：本节原写“命令行自动添加 + 自动化验收”。v0 技术验证实测，
> 非交互（自动化）跑 Claude Code 接入被三件事挡住：① 项目级作用域（-s project）添加的服务器
> 要交互式批准一次（`claude mcp list` 显示 "⏸ Pending approval"）；② 老板本机 oh-my-claudecode
> 插件的 PreToolUse hook 在非交互模式下崩溃，拦掉所有工具调用；③ 用 `--bare` 跳过插件后
> MCP 工具不注册。因此接入验收由老板亲自在自己的终端里做；自动化只用会话级加载
> （`claude --mcp-config <.mcp.json> --strict-mcp-config`，不依赖项目级审批；02·16.5）。
> 本节命令都由老板本人执行。

1. 添加：`claude mcp add --transport http kb https://mcp.<域名>/mcp --header "Authorization: Bearer <访问令牌>"`。
   不带 `-s` 时默认 local 作用域（写老板个人配置），无批准环节；若改用 `-s project`（写共享的
   .mcp.json），首次使用前需交互式运行 `claude` 按提示批准一次（`claude mcp list` 显示
   "⏸ Pending approval (run `claude` to approve)"，批准状态写 ~/.claude.json；02·16.5）。
2. `claude mcp list` 显示 kb 已连接。
3. 让 Claude 分别调用三个工具各一次（老板亲自发起，逐项记录返回）：
   - list_knowledge_bases：返回库清单（id、名称、描述、文档数）；
   - search_knowledge_base：给一个明确属于某库的问题，返回片段；给一个与所有库都不相关的问题，返回"未匹配到知识库"提示；
   - search_knowledge_base_in：传一个有效 id 检索成功；传一个不存在的 id，返回可读的"知识库不存在"报错。
4. 令牌校验：用错误令牌（或已作废令牌）添加，应连接失败（401）。
5. 管理页：本地起前端（5173），MCP 管理页输入 `https://mcp.<域名>/mcp`（或输入 `mcp.<域名>` 由地址解析补全）+ 访问令牌，能连接、看工具清单、试调、看日志。

> **令牌安全提醒（v0 实测）**：`claude mcp get kb` 会明文打印 Authorization 头里的完整令牌。
> 不要在别人看得到的地方（共享屏幕、演示、录屏）运行；排障输出贴到报告或聊天前，
> 把令牌替换成"已隐去"。依据与细节见 02·16.5 的令牌明文提醒。

### 13.6 线上卸载（可拆干净）

| 步骤 | 操作 | 说明 |
| --- | --- | --- |
| 1 | `pnpm exec wrangler delete` | 删 Worker，secrets、vars、routes/自定义域一并删除 |
| 2 | `pnpm exec wrangler hyperdrive delete kb-mcp-hd` | 删 Hyperdrive 配置（v0.8 起 MCP 建有该配置，见 13.2/13.4；官方删除命令见 Neon 指南 [N1]） |
| 3 | dashboard 复核 | Workers & Pages 列表无 kb-mcp；Hyperdrive 页无 kb-mcp-hd；无残留 Domains & Routes 与 secrets；**DNS 页无 mcp.<域名> 残留记录**（Custom Domain 创建时 Cloudflare 自动建 DNS 记录，删 Worker 后官方未明说是否随删，卸载复核确认） |
| 4 | `claude mcp remove kb` | 清理各调用方的客户端配置 |
| 5 | 执行附录 F **A 段**卸载 SQL | 判 MCP 两张表 + 撤销并删除 mcp_ro 角色（见附录 F）；**默认只执行 A 段**，主应用不受影响 |
| 6 | 删除本地 `mcp/.dev.vars` | 本地密钥文件（v0.8 起只放 ZAI_API_KEY 与 MCP_ALLOWED_ORIGINS；本地库连接串走环境变量，见 13.7） |

> **只卸 MCP ≠ v2 全量回退**：验收 H7 的"照着做能拆干净"按"只卸 MCP、主应用不受影响"理解，A 段执行完毕即拆干净 MCP 相关部分。附录 F 的 B 段（v2 全量回退）**默认不执行**：仅当主应用也回退 v2 版本时才执行；主应用 v2 仍在运行时执行 B 段会损坏描述向量化与多选会话功能（02·16.10/16.11）。

**Hyperdrive 备注（v0.8 更新）**：本方案建有 Hyperdrive 配置 kb-mcp-hd，卸载清单相应多一条（上表第 2 步）；开发/测试期间未创建任何 Cloudflare 资源（创建与删除都发生在升级部署阶段，13.2/13.4）。

### 13.7 本地测试的启动与卸载

**启动**：

1. `cd mcp && pnpm install`，写好 `.dev.vars`（同 13.4 第 2 步：只放 ZAI_API_KEY 与 MCP_ALLOWED_ORIGINS）。
2. 设本地库连接串环境变量 CLOUDFLARE_HYPERDRIVE_LOCAL_CONNECTION_STRING_HYPERDRIVE=<kb-dev-v2 连接串>（README 第十节）后 `pnpm exec wrangler dev`（终端显示 Ready on http://localhost:8788）；Hyperdrive 本地模拟连 kb-dev-v2，同一代码路径，绝不连 Neon。
3. Claude Code 添加：`claude mcp add --transport http kb-local http://localhost:8788/mcp --header "Authorization: Bearer <访问令牌>"`。
4. 列出工具并试调一次 list_knowledge_bases 即视为本地闭环可用（接入验证由老板亲自在
   交互终端执行，同 13.5 的调整口径；自动化只用会话级加载做协议级检查，02·16.5）。

**卸载**：

1. 停掉 wrangler dev 进程（终端 Ctrl+C）。
2. `claude mcp remove kb-local` 清理客户端配置。
3. 删除 `mcp/` 目录（node_modules 随目录删除，无全局安装、无服务残留）。
4. npm 缓存里的 wrangler 副本属 npm 全局缓存，可按需 `npm cache clean`（可选）。

**为什么本地也走 wrangler dev**：本地 = workerd 本地模拟 + 本地测试库 kb-dev-v2（经 Hyperdrive 本地模拟，同一代码路径），与线上行为一致，验收路径统一——并且数据回环闭合在本地：主应用（8081）写、MCP（8788）读同一个库，老板本地验收读到的就是真实数据（02·16.18）。

### 13.8 部署当天操作清单（M6）

> 依据 13.2–13.6 与 2026-12-07 M6 预备批次的核对与演练（本清单由该批次产出）；2026-12-07 评审批次按评审报告
> （outbox/review-m6-prep.md）重排流程：卸载演练挪到令牌签发之前（令牌只签一次、调用方只配置一次）、
> 探活与验收一律用正式域名（workers.dev 只作备选探活点）、连接串与令牌的存放销毁口径补齐（13.2/13.3）。
> 角色标记：**[老板]**＝老板亲自做；**[worker]**＝运维开发做；**[批准]**＝该步会改动 Neon 或 Cloudflare 上的资源，执行前须老板点头。
> 命令都在仓库根目录（或注明 mcp/ 目录）执行；wrangler 一律 `pnpm exec wrangler`（mcp 工程固定版本）。
> 文中 `<域名>` 对本项目即 zhaoruixi.com，线上地址为 https://mcp.zhaoruixi.com/mcp。

**三组怎么读**：A 组（老板到场之前）是 worker 可以独立完成的准备与自检，零线上变更、不需要批准；
B 组必须老板在场——wrangler login 之后 worker 是在用老板的账号权限创建和删除线上资源，所以 B 组每一步
会改动 Neon 或 Cloudflare 的操作都标 [批准]，老板逐项点头后 worker 才执行；登录与验收由老板亲自做。
C 组是全部完成后的收尾，不动线上资源。

**老板在场时长估计：约 45–60 分钟**，集中在中段：wrangler login 浏览器授权约 5 分钟；各步批准穿插约 5 分钟；
自定义域名证书等待约 10 分钟（可与数据库核验并行等待）；13.5 验收约 15–20 分钟；提供输入（label 名单、智谱密钥）约 5 分钟。

**需要老板事先提供的输入**：① Cloudflare 账号登录（部署当天在场）；② Neon 的 mcp_ro 非池化连接串
（步骤 3 生成后由老板保存，**步骤 6 建 Hyperdrive 配置时要用**；步骤 4 只查表，不用连接串）；
③ 线上令牌的使用者名单与各自 label（步骤 10；label 必须唯一，见 13.3）；④ 自定义域名 `mcp.<域名>`（步骤 12）。

**需要老板事先批准的改动**：步骤 3（Neon 建角色）、步骤 5（Neon 补迁移）、步骤 6（建 Hyperdrive 配置）、
步骤 7（写 secret）、步骤 8（部署 Worker）、步骤 10（Neon 令牌表写入）、步骤 12（绑定自定义域名）、
步骤 13（卸载演练会删 Cloudflare 资源与库对象后重装）——与表中 [批准] 标记一一对应。

**A 组：老板到场之前 worker 可以做的（零线上变更）**

| 顺序 | 谁 | 操作 | 成功标准 | 失败时 |
| --- | --- | --- | --- | --- |
| A-1 | worker | 核对 main 已含 M6 预备批次与本评审批次改动（docs/03 第 13 章与附录 F 已对齐实现；评审报告第三节 13 处对照全部通过） | 本清单与仓库一致 | 停下来先对齐文档 |
| A-2 | worker | 门禁自检重跑（基线＝评审报告第六节数字：mcp lint/tsc/vitest 32 例全过、后端 verify 326 例全过、前端 lint/typecheck/build/test 全过）——本批只改文档，数字应与基线一致 | 与基线一致 | 数字不一致停下来查明原因再部署 |
| A-2b | worker | 确认 kb-dev-v2 演练结论仍适用（无需操作；2026-12-07 预备批次与评审批次两轮实测） | 无 | 无 |
| A-3 | worker | 把上方输入清单提前发给老板（label 名单、自定义域名、智谱密钥当天由老板亲自提供，worker 不经手明文）；备好每步命令模板（不含任何真实密钥与密码） | 老板确认当天在场、输入齐备 | 缺输入当天临时补会拖长在场时长 |

**B 组：必须老板在场**

> **老板登录 Cloudflare 意味着什么**：步骤 1 的 `wrangler login` 把 Cloudflare 账号凭据写进**老板用户目录**下的 wrangler 凭据文件；此后 worker 在本机执行的每一条 wrangler 命令（建/删 Worker、Hyperdrive、secret、绑定域名）都是在用老板的账号权限创建和删除线上资源。因此 B 组每一步会改动 Neon 或 Cloudflare 的操作都标 [批准]，老板逐项点头后 worker 才执行；登录与验收由老板亲自做（[老板]）。

| 顺序 | 原步骤号 | 谁 | 操作 | 成功标准 | 失败时 |
| --- | --- | --- | --- | --- | --- |
| B-1 | 1 | [老板] | `cd mcp && corepack pnpm install` 后 `pnpm exec wrangler login`（浏览器授权 Cloudflare 账号） | `pnpm exec wrangler whoami` 显示老板账号 | 浏览器打不开就走 `wrangler login` 的备用 URL 流程；仍不行则当天中止 |
| B-2 | 3 | [批准] | 按 13.2 第 2 步 SQL 在 Neon 建 mcp_ro（五条授权一条不落） | 五条 GRANT 全成功，非池化连接串由老板保存（存放口径见 13.2 第 2 步） | 权限不足换库 Owner 身份重跑；连接串遗失可重置角色密码后重存；全新空库 GRANT 报"关系不存在"时先做步骤 5 再回来重跑授权 SQL |
| B-3 | 4 | worker | 确认 Neon 已有 V4/V5/V6 三类表（kb_category_embedding、chat_session_category、kb_mcp_token/kb_mcp_call_log） | 查表返回全部存在（截至 2026-12-07 Neon 已执行到 V6，本步通常直接过） | 缺表进步骤 5，齐了跳过步骤 5 |
| B-4 | 5 | [批准] | （仅缺表时）主应用后端连 Neon 启动一次让 Flyway 建表（README 第十节的五个 DB 变量指向 Neon 连接参数），建完立即停 | flyway_schema_history 到 V6 | 手工 SQL 备选见 4.3 方案 B 注意事项（不推荐）；建表后必须复核三张表齐全 |
| B-5 | 6 | [批准] | 建 Hyperdrive 配置：连接串不进命令行（13.2 第 4 步写法）——`CONN="$(cat <老板本机连接串文件>)"` 后 `pnpm exec wrangler hyperdrive create kb-mcp-hd --connection-string="$CONN"` | 命令输出配置 id | 连接串类型错（池化）会建得成但连不上——必须非池化；失败先核对连接串 |
| B-6 | 6b | worker | 把配置 id 写进 mcp/wrangler.jsonc 的 hyperdrive[0].id（替换 placeholder-local-dev-only）并提交 | 文件里不再是占位值 | id 错了 deploy 会报"找不到配置"，回本步重填 |
| B-7 | 7 | [批准] | `pnpm exec wrangler secret put ZAI_API_KEY`（交互输入，密钥值由老板亲自键入，worker 不经手明文） | 提示 Success | 输错重跑本命令覆盖；若报 Worker 不存在，先执行步骤 8 再回来 put（部署后再 put 效果一样：secret put 会立即生成新版本并部署） |
| B-8 | 8 | [批准] | `pnpm exec wrangler deploy`（mcp/ 目录） | 部署成功，输出 workers.dev URL | hyperdrive id 未回填会在此步失败——回 6b |
| B-9 | 13 | [批准] | **卸载演练（证明可拆干净）**：① 按 13.6 全六步执行：删 Worker → 删 Hyperdrive 配置 → dashboard 复核（含 DNS 页）→ claude mcp remove（此时调用方尚未配置，报不存在属正常）→ 附录 F **A 段**（整块一次执行）→ 删本地 .dev.vars；② 核 MCP 两表已删、角色已删、主应用表数据原样；③ 重放清单（此时库里无令牌，无需重签）：**5′ → 3 → 6 → 6b → 7 → 8**——5′＝先 `DELETE FROM flyway_schema_history WHERE version='6'` 再启动后端让 Flyway 重新执行 V6（不删历史行只重启不够——Flyway 只 validate 不重放，2026-12-07 本地演练实测）；3＝重跑 13.2 第 2 步 SQL 重建角色与五条授权（两表已在，一次成功——授权 SQL 要求 MCP 表已存在，所以先重建表再重建角色） | 卸载核验全过，重放六步全过 | A 段 DROP ROLE 报"cannot be dropped"→附录 F 的残留授权排查；5′ 重启后日志只有 validate 没有 Migrating → 确认 DELETE 确实删到了 V6 行（`SELECT version FROM flyway_schema_history ORDER BY installed_rank`）；重装失败→按步骤 8 的失败处理 |
| B-10 | 12 | [老板] | 绑定自定义域名 mcp.<域名>（控制台 Workers & Pages → kb-mcp → Settings → Domains & Routes → Add Custom Domain；wrangler.jsonc routes 配 custom_domain 需改代码文件，属代码改动须老板另行批准，当天默认控制台方式） | 域名出现在 Domains & Routes 列表，证书状态就绪（一般几分钟） | 证书未就绪等几分钟重试；探活在下一步统一做 |
| B-11 | 9 | worker | 探活：`curl -s -o /dev/null -w "%{http_code}" https://mcp.<域名>/mcp`（无令牌请求，预期 4xx——本服务无令牌回 401，说明服务在线且鉴权在工作） | 返回 401（或 4xx），非 5xx/超时 | **先区分网络不可达与服务出错**：再探 workers.dev 备选点（`curl -s -o /dev/null -w "%{http_code}" https://<workers.dev 域名>/mcp`）——workers.dev 通而正式域名不通→域名/DNS/证书链路问题（等证书几分钟重试）；两边都不通→服务错误，`pnpm exec wrangler tail` 看实时日志定位；workers.dev 在大陆可能整体不可达（02·16.14 V-4/V-5），不可达≠服务故障 |
| B-12 | 10 | [批准] | 按 13.3 对每个使用者签发线上令牌并一次性交付（label 名单老板提供；label 必须唯一，见 13.3；明文只显示一次，存放与销毁口径见 13.3） | INSERT 成功，明文只显示一次 | 明文没记住就作废重签（UPDATE revoked_at 后重签） |
| B-13 | 11 | [老板] | 按 13.5 做线上验收（正式域名）：claude mcp add + mcp list + 三工具各调一次 + 错令牌 401 + 管理页连一次 | 13.5 各条全过 | 401→令牌没签对（回 10）；403→允许列表（查 13.4 第 5 步）；连不上→按步骤 9 的网络/服务判别法先定位（workers.dev 备选探活点），服务正常则属链路可达性（V-4/V-5 保留项），可暂用 workers.dev 验收并记录 |

**C 组：做完之后 worker 收尾**

| 顺序 | 原步骤号 | 谁 | 操作 | 成功标准 | 失败时 |
| --- | --- | --- | --- | --- | --- |
| C-1 | 14 | worker | 收尾：删本地 mcp/.dev.vars（当天生成过才删）；验收记录回填 docs/04；16.14 的 V-1 数据回环补验（探针代码在 v0 spike 分支 voidvvv/v0-mcp-spike 6fe5b0c，按 16.14 口径届时取回执行）；复核 DNS 页无 mcp.<域名> 残留（13.6 第 3 步口径） | 记录与补验完成；线上无残留 | 补验失败记录现象，不阻塞交付 |

> **失败退路**：A 段失败按附录 F 逐项排查（整块单事务执行失败整块回滚、可重跑）；重装失败按步骤 8 的失败处理；验收 401 回步骤 10；403 查允许列表（13.4 第 5 步）；连不上按步骤 9 的网络/服务判别法先定位再处理。

## 14. v3：主应用部署到老板的京东云服务器并加登录（手机备忘的前置）【上线搁置】

> 【上线搁置】本章随上线计划搁置：老板 2026-12-10 决定上线计划搁置，以本地局域网验收为标准（见第 15 章），本章讲的主应用上公网（部署到京东云服务器并加登录）重新讨论上线时再做。内容原样保留，不删不改写，只加标记。
>
> 本章是 v3 追加（2026-12-09）。落实《02》第 20 章留给部署侧（03）的部分：服务器上的安装运行步骤、Cloudflare 控制台的操作、备份与迁移的执行做法、卸载做法。设计依据：02·20.3（部署形态）、20.4（同机同域）、20.5（图片磁盘加备份、V9）、20.6（Access 登录、可选加固）、20.7（公网安全清单应用侧）、20.8（巡检与 Neon 免费额度）、20.9/20.10（里程碑一、二的验收条款）、20.11（新配置项）。里程碑条款对齐《01》（分支 voidvvv/v3-doc-01，提交 f71b929）第 12 章的里程碑一、二。
>
> 执行人：老板的同事照本章照着做（部署由老板的同事动手，2026-12-09 定）。标【老板到场】的环节必须有老板在场：Cloudflare 控制台的操作与登录、wrangler login、Neon 第一次执行迁移前的批准；其余环节同事做。
>
> 服务器信息（2026-12-09 老板答复，项目经理转达）：Linux，中国大陆；4 核 8 GB 内存，磁盘可用 100+ GB；**上面还跑着别的服务，不能动它们**；域名 zhaoruixi.com 已 ICP 备案；部署由老板的同事动手（老板提供 SSH 连接方式）；Neon 保持免费套餐，容量目标降为 5 万切片以内，用满再考虑升级。
>
> 命令按 Debian 系（apt）写；**第 1 步就是确认发行版与版本**（非 Debian 系时把 apt 换成对应包管理器）。外部事实都是 2026-12-09 打开官方页面核实的（出处与日期见 14.14）；没有核实的写“未能核实”；命令示例标【示意，以服务器的实际情况为准】。

### 14.1 部署形态总表【上线搁置】

与《02》20.3 的部署形态表一致，本表补部署侧执行口径。应用侧硬要求（02·20.3）：对外只留经 Cloudflare 一条入口，后端端口不对公网开放。

| 组件 | 运行位置 | 部署侧执行口径 |
| --- | --- | --- |
| Java 后端 | 京东云服务器 | 容器化（附录 C 的多阶段构建）；只监听内部端口（示意 127.0.0.1:18080→容器 8080，端口选服务器上空闲的），由服务器上已有的反向代理转发；compose 见附录 G |
| 前端 | 同一台服务器，同一个域名 | 构建产物 dist/ 由服务器上已有的反向代理发布（目录或反代），与 /api/ 同源；构建命令 pnpm build；构建时不注入 VITE_API_BASE_URL（同源，02·20.4） |
| 图片文件 | 服务器磁盘 | 上传目录（文档与备忘图片都在里面）；每日备份（14.7） |
| 数据库 | Neon（免费套餐） | 五个 DB 变量指向 Neon；服务器上不跑 postgres；容量目标 5 万切片以内，用满再考虑升级（2026-12-09 老板定） |
| MCP | Cloudflare Workers（现有 kb-mcp） | 不动；v3 的三件事见 14.8 |
| 登录 | Cloudflare Access | 套住主应用域名整体；MCP 域名不套（02·20.6 的路径表） |
| 对外接入 | 只留经 Cloudflare 一条入口 | 域名已备案 → 解析直连+代理（14.3 路线 A）；Tunnel 为备选（14.3 备选段） |

请求路径：浏览器 → Cloudflare 边缘（TLS 与 Access 判定）→ 服务器 443（服务器上已有的反向代理，kb.zhaoruixi.com 站点）→ 静态文件或 /api/ 反代 → 127.0.0.1:18080（后端容器）。后端端口只绑回环地址，公网侧碰不到；服务器 80/443 归服务器上已有的服务与反向代理管，主应用不占它们。

### 14.2 前置条件【上线搁置】

**第一步确认两件事（同事登录服务器后先做）**：① `cat /etc/os-release` 确认发行版与版本（非 Debian 系把 apt 换成对应包管理器）；② 摸清 80/443 的占用与已有的反向代理：`ss -tlnp | grep -E ':80 |:443 '`，`docker ps`【示意】。80/443 很可能已被占用——主应用不抢，主应用的一切端口都挂在内部端口上，由已有的反代转发。

**服务器上要有什么**：

| 软件 | 用途 | 确认方法 |
| --- | --- | --- |
| Docker Engine（含 Compose 插件） | 跑后端容器 | docker --version、docker compose version 出版本号 |
| Git | 取代码 | git --version |
| 服务器上已有的反向代理（nginx 或同类） | 发布静态文件、转发 /api/ | ss -tlnp 看监听者；没有才新装（14.5 第 5 步） |
| postgresql-client（含 pg_dump、psql） | 备份与版本核对 | pg_dump --version、psql --version |
| Node 24 LTS + corepack pnpm | 构建前端 | node -v、corepack pnpm -v；8 GB 内存构建前端够用【示意】 |

**老板手里要有的几样东西（同事开工前向老板要）**：

| # | 东西 | 用在哪 |
| --- | --- | --- |
| 1 | SSH 地址与登录方式（老板提供） | 全程 |
| 2 | Cloudflare 账号 | 【老板到场】环节：DNS/SSL/Access 控制台操作、wrangler login |
| 3 | Neon 的主应用连接信息（五个 DB 变量的值；非池化连接串） | .env、备份、迁移核对 |
| 4 | 两个模型密钥（DEEPSEEK_API_KEY、ZAI_API_KEY），老板本人申请并亲自键入，同事不经手明文 | .env |
| 5 | 老板的邮箱 | Access 策略里唯一放行的邮箱 |
| 6 | 主应用的正式子域：kb.zhaoruixi.com（老板 2026-12-09 已定） | DNS、反代站点、Access 应用、MCP 允许列表 |

密钥与连接信息在服务器上怎么放：全部进部署目录下的 .env（chmod 600，属主为部署用户）；.gitignore 已覆盖 .env（README“使用托管数据库”节）；连接串不进命令行（13.2 的写法）；密钥只经环境变量进后端进程，启动校验缺密钥拒绝启动（02·10.4）；生产激活 prod profile（14.5 第 6 步）；不进日志（02·10.3）。

### 14.3 域名接入服务器（域名已备案 → 路线 A）【上线搁置】

**判断规则**：域名已 ICP 备案（2026-12-09 老板答复）→ 走路线 A：Cloudflare 的解析直接指到服务器并开代理。Tunnel 降为备选（本节末尾的备选段）。

**路线 A 的做法**：

| 顺序 | 谁 | 做什么 | 怎么确认做对了 |
| --- | --- | --- | --- |
| A1 | 【老板到场】 | Cloudflare 控制台 → zhaoruixi.com 的 DNS 页 → Add record：类型 A，名称 kb（正式子域 kb.zhaoruixi.com，2026-12-09 已定），内容=服务器公网 IP，代理状态开（橙色云朵）【示意】 | DNS 页出现记录；`dig kb.zhaoruixi.com +short` 返回 Cloudflare 边缘 IP 而非服务器 IP【示意】 |
| A2 | 【老板到场】 | 查当前 SSL/TLS 模式（SSL/TLS → Overview）。已是 Full (strict) 就不动；不是时改之前先确认同一域名（zone）下其他站点回源不受影响（mcp 子域由 Workers 直接响应、没有源站，不受影响），确认不了就用备选：kb.zhaoruixi.com 单独装公网可信证书、模式不动【示意】 | 控制台显示 Full (strict)，且其他站点与 mcp.zhaoruixi.com 照常 |
| A3 | 【老板到场】 | 签发源站证书：SSL/T → Origin Server → Origin Certificates → Create Certificate（主机名默认覆盖区域顶点与一级通配，覆盖 kb.zhaoruixi.com）→ 选有效期 → Create → PEM 证书与私钥交给同事放到服务器上反代的证书目录（权限 600） | 反代配置检查通过（nginx 用 nginx -t）；官方明示 Origin CA 证书不发送到期通知，到期日记进巡检（14.10） |
| A4 | 同事 | 已有反代加 kb.zhaoruixi.com 站点：80 跳转 443；443 终结 TLS；发布 dist 目录；/api/ 反代到 127.0.0.1:18080【示意】（配置块见附录 G 的反代段） | 服务器本机 curl 探后端健康接口返回 200（后端起来后）；反代配置检查通过 |
| A5 | 同事 | 安全组与服务器防火墙维持“80/443 归已有服务、SSH 放行”的现状，不给主应用新开公网端口 | 从老板电脑直连服务器 8080（或 18080)不通（验收第 2 条的预期） |

**证书怎么办**：边缘证书由 Cloudflare 自动签发（通用 SSL 覆盖一级子域；更深层子域要另购高级证书，官方 Tunnel 文档注明）。源站证书用 Cloudflare Origin CA（免费档可用，兼容 Full (strict)，见 A3；官方明示不发送到期通知，到期日记进巡检）。

**大陆访问链路质量**：大陆用户到 Cloudflare 边缘、服务器到 Neon 美东的链路质量没有核实过，不下结论——列为里程碑一第②项实测（14.12 ②），结论记进验收记录。

**备选：Cloudflare Tunnel（什么情况下才改用它）**：出现任一情况就改走 Tunnel：① 443 的转发能力无法协调（已有服务不能让，反代加不了 kb.zhaoruixi.com 站点）；② 与服务器上其他服务的端口策略冲突且无法调和；③ 备案状态变化。做法照《02》4.2 的步骤 1-2：Zero Trust → Networks → Tunnels → Create a tunnel（Cloudflared 连接器）→ 服务器装 cloudflared（pkg.cloudflare.com 软件源，any 套件 2026-04-30 移除，按发行版套件装）【示意】→ 控制台发布应用路由（子域 kb + 域名 + 服务 HTTP + URL http://localhost:18080【示意】）→ 服务器防火墙只留 SSH，80/443 不对公网开。改用 Tunnel 时，Access 应用与策略的配置不变（14.4），只换接入链路。

### 14.4 登录：Cloudflare Access 放在主应用前面【上线搁置】

> 前提：Zero Trust 团队不存在时先开通（Cloudflare 控制台 → Zero Trust → 选团队名，免费档）【老板到场】【示意，以控制台当天为准】。旧口径与新口径的一处重要差异：**新组织不再自动带 OTP 登录方式，必须显式添加**（官方 OTP 页，2026-12-09 查）。

| 顺序 | 谁 | 做什么 | 怎么确认做对了 |
| --- | --- | --- | --- |
| L1 | 【老板到场】 | 添加 OTP 登录方式：Zero Trust → Integrations → Identity providers → Add new identity provider → One-time PIN | Identity providers 列表里出现 One-time PIN |
| L2 | 【老板到场】 | 建 Access 应用：Zero Trust → Access controls → Applications → Create new application → Self-hosted and private → Add public hostname：应用名（示意 kb-main）；Domain：子域 kb + zhaoruixi.com（套住整个子域，不按路径分叉，02·20.6 的路径表）；Session Duration：24 小时（默认；可 15 分钟到一个月，官方会话页） | 应用出现在 Applications 列表 |
| L3 | 【老板到场】 | 建策略：Add policy → 名称（示意 owner-only）→ Action: Allow → Include → Selector: Emails → 值=老板邮箱（唯一放行）。Access 应用默认拒绝，用户必须匹配 Allow 策略才放行（官方口径）；登录方式只选 One-time PIN（应用配置里的身份源选择；单 IdP 可按官方建议开 instant authentication，可选） | 策略出现在应用详情；从老板电脑开 https://kb.zhaoruixi.com 弹出 OTP 登录页 |
| L4 | 同事 | 部署侧决定可选加固：**共享反代形态下建议开** ACCESS_JWT_VALIDATION_ENABLED=true（源站 443 是服务器上所有站点共享的，知道服务器 IP 的人可以忽略证书告警直连 kb.zhaoruixi.com 站点绕过 Access——JWT 校验是独立于网络配置的兜底；02·20.6 第 1 条）。开它要在 .env 加团队域名与 AUD tag（非密钥，Access 应用详情页可见；02·20.11） | 后端启动日志无配置校验报错；带 Access 的 Cookie/头访问接口正常，不带时 401（里程碑一第①项里验） |
| L5 | 同事 | 退出登录：应用侧在顶栏加「退出」入口跳 `<应用域名>/cdn-cgi/access/logout`（可带 returnTo；官方会话页；应用侧改动见 19.4/02·20.6 第 4 条）。部署侧只验证地址可达 | 登录后访问 /cdn-cgi/access/logout 跳回登录入口；再访问主应用重新要求登录 |
| L6 | 【老板到场】 | 会话时长调整（可选）：24 小时默认够用；要改在应用配置的 Session Duration 改 | 手机杀浏览器重开不再要求登录（14.11 第 4 条验） |

防绕过靠两层：接入层的端口策略（14.3 A5）与 JWT 校验加固（L4）；从外网直连服务器端口不通是验收第 2 条。

与 MCP 访问令牌各管什么（一句话）：主应用登录（Access）管“人用浏览器进主应用”，MCP 访问令牌管“AI 客户端调 MCP 的只读检索”，互不依赖——拿令牌进不了主应用，过了 Access 也拿不到 MCP 令牌（02·20.6 的对比表）。

### 14.5 部署步骤清单【上线搁置】

**部署版本范围说明（先读这一段再动手）**：入库巡检的间隔现在是固定 60 秒（源码核对 `app.ingest.inspection-interval-ms`，02·20.8）；按 02·20.8 的估算，60 秒巡检会让数据库常醒，每月约 183 CU-hours，超出 Neon 免费套餐 100 CU-hours 的上限——计算时长被巡检单独耗尽，月底写库全部失败，受影响的是老板正在用的库。02·20.8/20.11 已把间隔改成配置项 `INGEST_INSPECTION_INTERVAL_MS`（默认 900000，15 分钟），但这项代码在备忘批次才合入。项目经理 2026-12-09 裁决取方案（b）：**里程碑二部署的版本=从 main 拉分支，只带这一处改动**——巡检间隔做成配置项、默认值照 02·20.11 的 900000，其余备忘功能一律不进这个版本；这个分支照常评审、老板验收后合入 main，再从 main 打部署 tag 上线。部署当天第 2 步 checkout 的就是这个 tag。

**步骤 1-10**（同事执行，标【老板到场】的除外；命令按 14.2 确认出的发行版调整【示意，以服务器的实际情况为准】）：

| 步 | 做什么 | 怎么确认做对了 |
| --- | --- | --- |
| 1 | 确认发行版与端口占用（14.2 第一步）：`cat /etc/os-release`；`ss -tlnp` 看 80/443 的监听者；`docker ps`【示意】 | 发行版与版本、80/443 的监听者、已有的反代各记进部署记录 |
| 2 | 取代码：部署目录 git clone 仓库【示意】；`git fetch --tags && git checkout <部署 tag>`，tag=14.5 开头版本范围说明里定的部署版本 | `git log -1` 显示部署 tag 的提交；`git status` 干净 |
| 3 | 写 `.env`（chmod 600）：五个 DB 变量=Neon 直连（非池化）值；`DEEPSEEK_API_KEY`、`ZAI_API_KEY` 老板本人键入；`CORS_ALLOWED_ORIGINS=https://kb.zhaoruixi.com`；`JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=60.0`（8 GB 共享内存，容器限 3 GB 时堆约 1.8 GB，给服务器上其他服务留余量） | `docker compose config` 不报变量缺失；文件权限 `-rw-------` |
| 4 | 构建前端：`corepack pnpm install && corepack pnpm build`【示意】，产物 dist/；不注入 `VITE_API_BASE_URL`（同源，02·20.4） | dist/index.html 存在，引用的资源路径相对（同源口径） |
| 5 | 后端镜像：照附录 C 写 Dockerfile、照附录 G 写 compose；`docker compose build` | build 成功；`docker images` 有新镜像 |
| 6 | 反向代理站点与接入（14.3 A1-A4 的产物）：反代站点的静态发布与 `/api/` 反代就位；边缘证书与源站证书已配 | 服务器本机 `curl -i https://kb.zhaoruixi.com/` 经反代返回应用页【示意】；反代配置检查通过（nginx 用 `nginx -t`）|
| 7 | 安全组与服务器防火墙维持「80/443 归已有服务、SSH 放行」的现状（14.3 A5） | 从老板电脑直连服务器后端端口不通（验收第 2 条的预期；验收在 14.11） |
| 8 | 启动：`docker compose up -d`；**首次启动会执行 Flyway 迁移（写 Neon），批准与核对流程照 14.6 先行** | `docker compose ps` 显示 backend 运行中；容器日志出现 Spring Boot 启动完成行【示意】 |
| 9 | 自启与拉起：compose 全部服务写 `restart: unless-stopped`（Docker 官方文档 [CF-D1]）；核对 Docker 服务开机自启（`systemctl is-enabled docker`【示意】，非 enabled 就 `systemctl enable docker`） | 服务器重启后容器自动运行（14.11 第 7 条验）；`docker inspect --format '{{.HostConfig.RestartPolicy.Name}}' <容器名>`【示意】返回 unless-stopped |
| 10 | 日志与磁盘：compose 的 logging 写 json-file、max-size=10m、max-file=3（Docker 官方文档 [CF-D2]）【示意，以服务器的实际情况为准】；14.7 的每日备份与磁盘检查脚本挂进 crontab | `docker logs <容器名> --tail 50` 有输出；`crontab -l`【示意】列出备份任务；磁盘检查能算出上传目录所在分区的剩余空间 |

### 14.6 数据库迁移与回退保护【上线搁置】

> 迁移由后端启动时 Flyway 自动执行；线上的库是 Neon（老板正在用的库）。项目硬规矩：开发测试只连本地 kb-dev-v2，在 Neon 上执行迁移要老板单独批准。本节把「第一次启动」按两个版本分开写：里程碑二版本（14.5 开头说明）与备忘版本（里程碑三批次的部署版本，V7/V8/V9 随它上线）。

**两次「第一次启动」**：

| 版本 | 迁移目录状态 | 这次启动做什么 |
| --- | --- | --- |
| 里程碑二版本 | V1-V6 已在线上应用过，本版本无新迁移 | Flyway 只校验（validate）不写库；**仍要老板批准后才启动**——首次把生产后端接到老板在用的 Neon，按规矩批准在前，不是「不写库就不用批」 |
| 备忘版本（里程碑三批次） | V7/V8/V9 未应用 | 应用三个迁移，批准在前（见下） |

**启动之前**（两个版本都做）：

1. **备份**：`pg_dump -Fc`；Neon 官方口径：备份用非池化连接串，`pg_dumpall`/`-C` 不支持 [N3]。命令示意：`pg_dump -Fc -h <Neon 主机> -U <用户> -d <库名> -f backup_<日期>.dump`【示意，以服务器的实际情况为准】；密码与连接信息走环境变量或 `.pgpass`，不进命令行、不进日志（13.2 的口径）；备份文件放服务器备份目录（14.7）或老板电脑，不进仓库目录。
2. **确认版本**：`psql -c "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank"`【示意】。里程碑二版本=到 6、success 全真；备忘版本=到 6，即将应用 7/8/9；有 success=false 的行先处理（思路同附录 F「重装必读」）再启动。
3. **批准**：把这次启动将执行的迁移编号与内容给老板过目，老板批准后才 `docker compose up -d`【批准】【老板到场】；里程碑二版本无新迁移也要走这一步，理由见上表。

**启动后核对**（备忘版本；里程碑二版本只核对日志无 Migrating 行）：

1. 容器日志出现 `Migrating schema to version 7/8/9` 与 `Successfully applied 3 migrations`【示意，以日志为准】。
2. flyway_schema_history 到 9、success 全真。
3. 预置「备忘」知识库行在 kb_category（02·17.2.5 的预置 INSERT）。
4. `kb_document.ingest_revision` 列在（V7）；`kb_memo_image` 表在（V9）。

**失败处理**：启动后迁移失败，**先 `docker compose stop backend`**——`restart: unless-stopped` 会把退出的容器反复拉起，停掉容器防止反复重启再排查；日志与 flyway_schema_history 的状态记进部署记录；修复后重启前再查一次 flyway_schema_history，有失败行按附录 F「重装必读」同款思路处理（删失败行再重启重放）。

**回退保护**：备忘数据的回退按《02》17.2.5 的三步（备份导出→老板明确确认→执行回退块），库里有备忘时回退块自带的护栏先拒绝；删 Flyway 历史行的写法**以《02》17.2.5 修订后的为准**——原文 `IN ('7','8')` 写于 V9 定稿前，V9 上线后回退还要删历史行 9，否则旧版后端 Flyway 校验失败起不来。回退前先撤销 mcp_ro 对备忘两张表的授权（14.8 第 3 项的 REVOKE）。

### 14.7 图片文件与数据库备份【上线搁置】

> 备份范围两样：上传目录与数据库导出。上传目录：`STORAGE_LOCAL_DIR` 默认 `./data/uploads`，容器内是 /app/data，宿主机挂载 `./backend/data`（14.5 第 3 步的 .env 与附录 G）；文档与备忘图片都在里面。数据库导出同 14.6 第 1 步的 pg_dump。每日一次，14.5 第 10 步挂进 crontab。

**每日备份两件事**（同一台服务器上，顺序执行；脚本示意，以服务器的实际情况为准）：

| # | 做什么 | 怎么确认做对了 |
| --- | --- | --- |
| 1 | 数据库导出：14.6 第 1 步的 `pg_dump -Fc` → 备份目录 | 当日 dump 文件生成、大小与前日同量级；`pg_restore --list`【示意】能列出内容 |
| 2 | 上传目录打包：`tar czf backup_upload_<日期>.tar.gz -C <部署目录> backend/data`【示意】 | 当日 tar 文件生成；`tar tzf <文件>`【示意】能列出文件名（能读通） |

> **v3 修订（2026-12-09 对齐批次）**：原第三件事“异地副本到 R2”这次不做——2026-12-09 定 R2 只是备选，这次不开通。备份只落在服务器本机的备份目录。**没有异地副本的风险**：服务器级的故障（磁盘损坏、机器损毁、部署目录被误删）会把数据与备份一起带走，恢复点随备份一起消失。开通 R2 后，把“异地副本到 R2”加回每日备份的第三件事（原表第三行：当日 dump 与 tar 上传到 R2 一份，走 S3 兼容接口，用支持 S3 的客户端；工具与配置【示意，以服务器的实际情况为准】），开通与否见 14.13。
>
> 原第三件事的额度事实备查（官方定价页，2026-12-09 查，转引 02·20.5）：免费额度每月 10 GB-月存储、出网免费；开通时要不要先绑付款方式官方文档没写明，未能核实，开通时以控制台为准。

**保留策略**：备份目录保留最近 14 天【示意，以服务器的实际情况为准】。清理动作放进每日备份脚本末尾，删前先确认当日两份新文件已生成。

**恢复与演练**（14.11 第 9 条的演练按这里做；里程碑二验收时做一次，之后每半年一次【示意，以服务器的实际情况为准】）：

1. 数据库恢复：把备份 dump 恢复进一个全新的本地 postgres 容器（镜像 pgvector/pgvector:pg17，跑完即删；`pg_restore` 带 `-O`，Neon 官方口径 [N3]）；核对 vector 扩展在、行数对得上、抽查一条文档检索有结果（§9 的灾备恢复口径）。
2. 上传目录恢复：把 tar 解到临时目录核对文件数与总大小，再决定是否解回原路径（真恢复时才解回）。
3. 演练结论记进部署记录：可用=行数对得上、抽查检索有结果；不可用=报老板（备份与数据在同一台服务器上，没有第二份副本可拉，见上文的 v3 修订）。

**磁盘满的处理顺序**（检查挂进每日 crontab；应用侧先给出明确错误，部署侧负责盯盘与清理）：

1. 应用侧先报：上传目录所在分区可用空间低于 `MEMO_IMAGE_MIN_FREE_BYTES`（默认 1 GB，02·20.11）时，保存或追加图片被拒绝，返回 `STORAGE_FULL`（HTTP 507，02·20.5）——这是老板能看到的信号。
2. 部署侧排查：`df -h` 看哪个分区满【示意】；`du -x -d 2 -h <挂载点>`【示意】分层定位大头（通常是旧备份与 Docker 的镜像构建缓存）。
3. 清理顺序：删本地旧备份前先确认当日两份新文件已生成（保留策略内不动）；Docker 清理只用 `docker image prune -f`（只删悬空镜像）【示意】——共享服务器上不用 `-a`、不用 `docker system prune`，可能动到服务器上其他服务的镜像。
4. 清完仍满：报告老板，扩盘或调 `MEMO_IMAGE_MIN_FREE_BYTES`（20.11），由老板定。

### 14.8 MCP 这一边跟着要改的（分两批）【上线搁置】

> 时序（项目经理 2026-12-09 定）：第 1 项随**里程碑二部署日**做，老板到场重新部署 MCP——里程碑二验收第 3 条「登录后电脑全功能」里，从正式域名打开应用时 MCP 管理页照常可用才成立；第 2、3、4 项在**里程碑五部署日**做（届时备忘版本已上线、kb_memo 等表已存在，授权与无缓存绑定才有落点）。wrangler 命令的口径照第 13 章：`pnpm exec wrangler ...`，老板机器上执行【老板到场】。

| # | 批次 | 做什么 | 怎么确认做对了 |
| --- | --- | --- | --- |
| 1 | 里程碑二部署日 | 允许列表加正式域名：`mcp/wrangler.jsonc` 的 `MCP_ALLOWED_ORIGINS` 加 `https://kb.zhaoruixi.com`（原有本地两个来源保留）；`pnpm exec wrangler deploy`【批准】 | 重部署后，从正式域名打开应用进 MCP 管理页能连接、看工具清单（14.11 第 3 条的口径） |
| 2 | 里程碑五部署日 | Hyperdrive 无缓存配置（D38 核对在前）：`pnpm exec wrangler hyperdrive list` 与现有配置详情核对有没有关缓存（老板 2026-12-09 答不知道）；**已关→沿用现配置、只改绑定名；未关→新建 kb-mcp-hd-nocache**（非池化连接串，`--caching-disabled` 旗标 [CF-H1]）；备选 `update --caching-disabled` 与 18.6「另建」不一致，须老板同意改设计才用（默认另建） | hyperdrive list 显示新配置（或详情显示缓存已关）；时效性验收过（第 4 项） |
| 3 | 里程碑五部署日 | 读授权【批准】：`GRANT SELECT ON kb_memo, kb_memo_fact, kb_memo_fact_revision, kb_deleted_memo_fact TO mcp_ro; GRANT SELECT (document_id) ON kb_memo_image TO mcp_ro;`（02·18.7；MCP 检索要 JOIN kb_memo、读 kb_memo_fact 与 V15 区间快照，`kb_deleted_memo_fact` 是 V17 删除标记表，图片只授 `document_id` 列数张数；缺任一张都会 SQL_FAILED）；kb_document 的新列与预置「备忘」行自动在既有表级 SELECT 内，核对即可 | 用 mcp_ro 连库各查一张表 LIMIT 1 成功；再用该角色跑一次工具级 `search_knowledge_base_in` 命中备忘，并确认 `UPDATE kb_memo` 被拒（只读角色）【示意】 |
| 4 | 里程碑五部署日 | 重部署【老板到场】【批准】：带新绑定 `pnpm exec wrangler deploy`；验收照 13.5 的五步（老板亲自）+ 18.6 的两条时效性验收：改完备忘马上经 MCP 查，结果里没有旧的；令牌作废马上 401 | 两条时效性验收全过并记进验收记录 |

卸载衔接：第 2 项新建的 Hyperdrive 配置在 13.6 的卸载清单里多一条删除（`pnpm exec wrangler hyperdrive delete kb-mcp-hd-nocache`【示意】）；第 3 项的授权在附录 F 回退或 13.6 卸载前撤销（14.6 回退保护同口径）。

### 14.9 更新与退回【上线搁置】

**更新**（以后出了新版本；每步怎么确认做对了照 14.5 同名步骤）：

1. 取代码 checkout 新部署 tag（版本口径照 14.5 开头：上线版本一律从 main 打 tag）。
2. 构建前端（`pnpm build`）与后端镜像（`docker compose build`）；把新 dist 替换到反代发布目录（静态部分即换即生效，零停机）。
3. 新版本带迁移时：先走 14.6 的「启动之前」（备份、确认版本、批准【批准】【老板到场】）。
4. `docker compose up -d`；容器重建期间后端短暂不可用，停机秒级到分钟级【示意，以服务器的实际情况为准】。
5. 启动后照 14.6 的「启动后核对」；带迁移的版本再核对迁移行（14.11 第 7 条重启恢复一并验）。

**退回**（更新出了问题；分两种情形）：

| 情形 | 做法 | 说明 |
| --- | --- | --- |
| 新版本没带迁移 | `git checkout <上一部署 tag>`、重建镜像、`up -d`（14.5 同款）；前端=重建上一版 dist 替换回发布目录 | 应用层退回即可，库不动 |
| 新版本带了迁移 | **先库后应用**：先按《02》17.2.5 回退（14.6 回退保护的三步与护栏；删 Flyway 历史行以 02 修订后的为准），再退应用版本 | 备忘数据回退即删，**不会回来**（02·17.2.5 原口径）；执行前把这一点给老板确认【批准】 |

迁移不跟应用退回自动退：Flyway 只校验不重放（附录 F「重装必读」），库结构回退是 17.2.5 的人工步骤；只想临时回退应用、不动库时，先确认旧版后端对现有库结构能过 Flyway 校验，过不了就按 17.2.5 回退库再退应用。

### 14.10 安全清单（部署侧）【上线搁置】

> 应用侧的清单在 02·20.7（逐条对着源码）；本节只写部署侧配套，两条合起来是上线前的核对单。

| # | 项 | 部署侧做法 |
| --- | --- | --- |
| 1 | 防火墙与安全组 | 维持「80/443 归已有服务、SSH 放行」的现状（14.3 A5、14.5 第 7 步），主应用不给公网新开端口；后端容器只绑回环地址（14.1 的 127.0.0.1:18080【示意】） |
| 2 | SSH 加固 | 密钥登录、root 不用密码登录；要不要改端口、装 fail2ban 由同事按服务器现状定【示意，以服务器的实际情况为准】——服务器上还跑着别的服务，改动前与老板确认 |
| 3 | 系统与依赖更新 | 按服务器现有的更新节奏打补丁【示意】；更新重启后核对主应用容器与服务器上其他服务都正常（14.11 第 7 条同款核对） |
| 4 | Origin CA 证书到期 | 官方明示 Origin CA 证书不发送到期通知（[CF-S2]），签发日期与有效期记进巡检；到期前照 14.3 A3 换发 |
| 5 | Cloudflare 侧 | Access 已配（14.4）；SSL 模式 Full (strict)（14.3 A2）；WAF 管理页免费档能不能用**未能核实**，要用时以控制台当天为准 |
| 6 | 密钥不进日志 | 应用侧口径 02·10.3（日志、异常、健康检查、状态接口一律不输出密钥）；部署侧：连接串不进命令行（13.2 口径）、`.env` 权限 600（14.5 第 3 步）、排查贴出的日志先隐去密钥与令牌 |

### 14.11 验收清单（11 条）【上线搁置】

> 与 02·20.10 的十条逐条对应（第 11 条退出登录是 20.6 第 4 条的部署侧核对），执行人是老板与同事；MCP 的线上调用照 13.5 由老板亲自做。前置：14.5 的步骤走完、14.8 第 1 项（允许列表）已部署。

| # | 用例 | 做法 | 通过标准 |
| --- | --- | --- | --- |
| 1 | 未登录拦截（20.10 #1） | 从公网用正式域名访问任意页面与接口 | 都被 Access 登录页拦下（3xx 跳团队域名）【示意，以实际响应为准】 |
| 2 | 不能绕过（20.10 #2） | 从外网直连服务器公网 IP 的后端端口（18080 与 8080【示意】） | 都不通；公网侧可见的只有 Cloudflare 边缘 |
| 3 | 登录后电脑全功能（20.10 #3） | 登录后在电脑上把现有功能走一遍：上传、网页采集、流式回答、MCP 管理页 | 全部照常；MCP 管理页从正式域名打开可用（14.8 第 1 项已部署） |
| 4 | 手机流量登录（20.10 #4） | 手机关无线局域网用流量，浏览器打开正式域名登录；各段耗时记进验收记录（NFR-30） | 登录页打得开、验证码到达、登录成功；杀浏览器重开不再要求登录（会话保持） |
| 5 | 接口文档（20.10 #5） | 未登录打开接口文档路径；登录后再打开 | 登录前被 Access 拦下（3xx）；登录后 404（prod profile 已关 springdoc，双保险） |
| 6 | MCP 照常（20.10 #6） | 老板按 13.5 的方式复核一次线上调用（三个工具各调一次） | 原有三个工具照常可用；错令牌 401 |
| 7 | 重启恢复（20.10 #7） | 服务器重启 | 主应用容器自动运行；重启前上传的文档与采集的网页还在、能检索（备忘的对应条款在里程碑四真机验收） |
| 8 | 限流与真实 IP（20.10 #8） | 连续请求超过阈值；电脑与手机各试一轮 | 429 带 `Retry-After`；限流按真实客户端 IP 分桶——电脑被打满时手机照常（反代后识别复验，02·20.7 第 3 条） |
| 9 | 备份与恢复（20.10 #9） | 按 14.7 的「恢复与演练」做一次 | 备份把上传目录与数据库导出都做了；恢复演练通过、结论记进部署记录 |
| 10 | 巡检与 Neon 用量（20.10 #10） | 按新巡检间隔（15 分钟，14.5 开头的版本范围）运行半天到一天，看 Neon 控制台用量页 | 折算回月度不超过免费额度；计算规格不是 0.25 CU 时按实际规格折算（02·20.8） |
| 11 | 退出登录（20.6 第 4 条） | 登录后访问 `<应用域名>/cdn-cgi/access/logout`（14.4 L5） | 跳回登录入口；再访问主应用重新要求登录 |

### 14.12 里程碑一的四个验证项【上线搁置】

> 对齐 02·20.9 的四项（结论各记「通过」或「不通过并附替代做法」，带截图与耗时数字，记进验收记录）。四项里只有 ①②③ 涉及部署；④不依赖部署。临时接入的东西测完全拆（见 ① 的「测完拆」）。

**临时接入（①② 前置，测完拆）**：在服务器上用临时 Tunnel 把主应用接到 Cloudflare，前面挡一个 Access 应用：临时子域（示意 dev.<域名>）+ 临时 Access 应用（策略只放老板邮箱，做法照 14.4）+ 临时 Tunnel（做法照 14.3 备选段；02·20.9 ②的口径「做法照《03》4.2」即此）。**临时构建要老板点头才连 Neon**【批准】【老板到场】——这是把生产后端第一次接到老板在用的库。测完拆：删临时 Tunnel 与临时 Access 应用（13.6 的同款思路）、DNS 记录一并删（13.6 第 3 步的 DNS 复核口径），并复核 DNS 页无 dev 子域残留。

| # | 验证项 | 怎么做 | 看什么结果 |
| --- | --- | --- | --- |
| ① | 手机流量登录 | 老板的手机关无线局域网用流量，浏览器打开临时子域：Access 登录页、输邮箱、收验证码、进入应用；各段耗时记进验收记录 | 登录页打得开；验证码邮件到达（记耗时）；登录后进得去现有页面；杀浏览器重开不再要求登录。不过的替代做法：应用内单用户登录（02·20.6 的落点段） |
| ② | 经 Cloudflare 测流式对话与数据库往返 | 手机流量与电脑网络各问一个长问题；顺带记一次「数据库刚从暂停唤醒」的提问耗时（02·20.8）；服务器→Neon 往返在服务器上用 psql 计一个数：`psql ... -c "SELECT 1"` 计时【示意，以服务器的实际情况为准】 | 流式逐字出现、不整段卡顿；长回答不被 100 秒超时掐断（524）；从提问到第一个字的耗时记下。不过的替代做法：先调反代设置（本侧），再退回非流式 |
| ③ | 手机拍照上传 | **临时构建的做法（项目经理 2026-12-09 定）**：在一个**不合并的临时分支**上做，带临时测试页与一个临时上传接口（同域、在 Access 后），只用于这项验证；这是里程碑一执行时项目经理**另派活**的内容，不在 14.5 的部署版本里。要达成什么：手机相册的格式（如 HEIC）浏览器能读出并压缩成功；文件经 multipart 交到临时接口。验证什么结果：拍照与选图都能拿到文件；压缩后大小与画质记录（压缩起点值调不调此时定，02·19.7）；临时接口按白名单收 JPEG、PNG、WebP（02·20.5 的清单）；iPhone 与安卓各一遍。**验证完删临时分支与临时构建**，代码不进 main | 两台真机各上传成功；相册格式能读出；压缩参数记录在案；测完临时分支已删、main 上没有这段代码 |
| ④ | 视觉模型识别效果 | 不依赖部署：从开发机直接调视觉模型接口，名片、白板、聊天截图各十几张真实类型的照片；识别准确度由老板人工判读 | 单张耗时、免费额度与限流、一次多张是否支持（02·17.9.1 的依赖项）、压缩到多大还能认准（与第③项的记录对照）各记进验收记录；结论回填 `MEMO_VISION_MODEL` 的默认值，D35 关闭。不过的替代做法：换候选模型或关闭识别默认值（老板定） |

### 14.13 要老板拍板的事【上线搁置】

> §10 原五项已全部关闭（§10 表后的 v3 回填块）。部署前没有还开着的拍板项。已定的四件写在下面备查；已由项目经理裁决的（版本范围取方案 b、MCP 允许列表的时序、M1 ③ 临时构建的做法）分别见 14.5 开头、14.8、14.12 ③。
>
> 部署当天同事第一步确认发行版（14.2 第一步；非 Debian 系把 apt 换成对应包管理器）。

**已定并写实的四件**：

| 事项 | 定论 | 按此写在哪 |
| --- | --- | --- |
| 主应用正式子域 | kb.zhaoruixi.com（老板 2026-12-09 定） | 14.2 第 6 样东西、14.3、14.5 第 3 步、14.8 第 1 项 |
| R2 | 这次不开通；备份=每日数据库导出加上传目录打包，落在本机备份目录，没有异地副本的风险见 14.7 | 14.7 的 v3 修订 |
| Hyperdrive | 按 02·18.6 另建一个关闭查询缓存的配置，不改现有的那个 | 14.8 第 2 项 |
| 版本范围 | main 加巡检间隔一处改动（INGEST_INSPECTION_INTERVAL_MS） | 14.5 开头 |

### 14.14 本章出处（外部事实，均 2026-12-09 打开官方页面核实）【上线搁置】

| 编号 | 事实 | 来源 |
| --- | --- | --- |
| [CF-T1] | Tunnel 控制台创建流程 | https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/get-started/create-remote-tunnel/ |
| [CF-T2] | cloudflared 安装走 pkg.cloudflare.com 软件源（any 套件 2026-04-30 移除，按发行版套件装） | https://pkg.cloudflare.com/ |
| [CF-A7] | 新组织不再自动添加 OTP，要显式添加（Integrations→Identity providers→Add new→One-time PIN） | https://developers.cloudflare.com/cloudflare-one/integrations/identity-providers/one-time-pin/ |
| [CF-A8] | Access 应用创建与策略（默认拒绝；per-app 身份源选择；instant auth；会话时长在应用配置） | https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/self-hosted-public-app/ |
| [CF-S1] | SSL 模式是 zone 级；Full (strict) 推荐 | https://developers.cloudflare.com/ssl/origin-configuration/ssl-modes/ |
| [CF-S2] | Origin CA 免费档可用、兼容 Full (strict)、不发送到期通知 | https://developers.cloudflare.com/ssl/origin-configuration/origin-ca/ |
| [CF-I1] | Cloudflare IP 段官方列表 | https://www.cloudflare.com/ips/ |
| [CF-H1] | Hyperdrive 查询缓存（默认 60 秒加 15 秒 SWR；写后不清缓存；create --caching-disabled、update --caching-disabled） | https://developers.cloudflare.com/hyperdrive/concepts/query-caching/ |
| [N3] | Neon 的 pg_dump 用 -Fc 与非池化连接串；pg_dumpall/-C 不支持；pg_restore 带 -O | https://neon.com/docs/import/import-from-postgres |
| [CF-D1] | Docker 容器重启策略（restart: unless-stopped） | https://docs.docker.com/engine/containers/start-containers-automatically/ |
| [CF-D2] | Docker 日志 json-file 默认不轮转；log-opts 的 max-size/max-file | https://docs.docker.com/engine/logging/configure/ |

## 15. v3.2：局域网验收环境怎么搭（2026-12-10 上线计划搁置后）

> 读者：老板本人，或经老板书面同意、照着做的同事。这一章是逐步清单；技术依据与出处见《02》第 21 章。验收环境：主应用运行在老板自己的电脑上，手机和电脑连同一个局域网，手机用浏览器访问电脑上的应用；数据库用本地测试库（Docker 容器 kb-dev-v2），开发和验收都不连 Neon。第 14 章（主应用上公网）随上线计划搁置，不在这一章。

### 15.1 要老板批准或老板亲自做的事（先列出来）

| # | 事项 | 为什么需要老板定 | 建议 |
| --- | --- | --- | --- |
| 1 | 加 Windows 防火墙入站规则：允许 TCP 5173（主应用，常设）；允许 TCP 5199（临时验证页——验收期临时，验证完删规则） | 改老板电脑的系统配置，不在仓库里。按口径：必须老板批准，由老板亲手加，或老板书面同意后由同事加；同事没有得到批准不许自己动 | 老板亲手加最省事；每条规则放行哪个端口见 15.2 第 4 步 |
| 2 | 确认或切换电脑的网络配置文件为“专用网络” | 切换网络档改变电脑在局域网里的暴露面，也是系统配置，同样要老板批准 | 验收期间切“专用”，验收后可切回 |
| 3 | （拍照需要时）在手机上装开发根证书，或（安卓）把局域网地址设为“当作安全来源” | 装根 CA 后手机会信任该 CA 签发的证书，是有安全影响的操作；用哪个做法老板定 | 先试不装证书能不能用；拍照用不了再按《02》21.3 选做法 |
| 4 | 验收用本地测试库（kb-dev-v2）而不是真实数据 | 按口径，开发和验收都不连 Neon；老板的真实数据仍在 Neon 上，这一版不动它 | 知情即可，无需操作 |

### 15.2 每次验收的步骤

1. **先开 Docker Desktop**，等它完全启动（托盘图标稳定）。Docker Desktop 没开时，后面每一步启动脚本都会报错退出（不是静默失败）。
2. 起本地测试库：仓库根目录执行 `sh scripts/dev-db.sh up`（容器 kb-dev-v2，端口 5433）。已在运行会直接提示无需重复启动。
3. 启动应用（局域网验收模式）：Git Bash 执行 `sh scripts/start.sh --lan`；PowerShell 执行 `powershell -ExecutionPolicy Bypass -File scripts\start.ps1 -LanProfile`（PS 5.1 调脚本传参的引号注意见脚本用法注释）。脚本自己先起本地测试库 kb-dev-v2（5433）、把数据库连接指向它、前端以 `--host` 监听局域网，并按当时的局域网地址放行手机来源的写请求（`CORS_ALLOWED_ORIGINS`），启动完屏幕上会打印「手机请访问：http://<电脑局域网地址>:5173」，地址每次启动现取（《02》21.2、21.6）。注意 `sh scripts/start.sh --lan` 不能与 `--mock` 同时传（脚本只认第一个参数），局域网验收要用真实的模型接口；PowerShell 的 `-LanProfile` 与 `-MockProfile` 是独立开关，可同时用。（v3.2 注记（2026-12-10）：日常默认模式照旧：`sh scripts/start.sh`（或 `--mock` 无密钥模式）按 .env 的 DB_HOST 自行起库或跳过，再起后端（8080）与前端（5173）。）
4. （一次性）防火墙规则，老板批准后执行：Windows 安全中心 → 防火墙和网络保护 → 高级设置 → 入站规则 → 新建规则 → 端口：
   - 规则一（常设）：TCP 5173 → 允许连接 → 勾选当前网络档（专用；公用档要覆盖时老板定）→ 命名（如 `kb-局域网验收-5173`）。这是主应用，手机访问它。
   - 规则二（验收期临时，验证完删规则）：TCP 5199 → 允许连接 → 勾选当前网络档 → 命名（如 `kb-局域网验收-5199-临时`）。这是临时验证页，手机直达 5199 不经前端代理。
5. （一次性）确认网络档：PowerShell 执行 `Get-NetConnectionProfile`，`NetworkCategory` 不是 Private 时，老板批准后执行 `Set-NetConnectionProfile` 切成 Private（《02》21.4）。
6. 看电脑当时的局域网地址：`ipconfig`，找 WLAN 或以太网适配器的 IPv4 地址（形如 `192.168.x.x`）。地址会变（DHCP），每次验收先看一眼。
7. 手机连**同一个** Wi-Fi，浏览器打开 `http://<电脑地址>:5173`。第一次访问如果转圈不通，先回到第 4、5 步检查防火墙与网络档。（v3.2 注记（2026-12-10）：局域网验收期间应用没有登录，同一个 Wi-Fi 下的别的设备也能调用写接口，所以验收要在自己家的或者可信的 Wi-Fi 上做，不要在公共场所的网络上做。）
8. 手机上走验收用例（《01》验收清单 J 组、K 组；《02》21.7 的里程碑一三项）。摄像头、添加到主屏幕、离线缓存受安全上下文限制，按《02》21.3 的做法处理。
9. MCP 的验收：老板亲自用 Claude Code，连本地运行的 MCP、本地测试库（方式沿 13.5 的步骤，地址换成本地）；线上 MCP 照旧，不重新部署。
10. 收尾：`sh scripts/start.sh stop` 停应用（PowerShell 路径：关闭后端/前端两个 PowerShell 窗口，或在窗口里 Ctrl+C）；库容器留着（下次验收直接用）或 `sh scripts/dev-db.sh down` 卸载（删容器、数据卷、网络；PowerShell：`dev-db.ps1 -Mode down`）。装过开发证书的手机，验收完把证书删掉。

### 15.3 打不开时先看这几处

- Docker Desktop 开了没有（第 1 步）；
- 应用起了没有（`http://localhost:5173` 在电脑本机能不能打开；不能开是应用的问题，能开是局域网的问题）；
- 手机和电脑是不是连的同一个 Wi-Fi（访客网络常和主网络隔离）；
- 防火墙规则加没加、网络档是不是专用（第 4、5 步）；
- 电脑的局域网地址是不是变了（第 6 步重新看一眼，手机地址栏改成新地址）。

## 待办

- architect / dev 确认后端最终形态：`rag_learning` 目前是纯 Java CLI，转 Spring Boot 后本文档 §4.2 / 附录 B / 附录 C 需复核修订。
- 上线前重新确认 Cloudflare Containers 的产品状态与免费额度（§6 观察项）。
  - v3 注记（2026-12-09，第 14 章）：Containers 不再考虑（02·14.3 的 v3 注记），本条作废。
- Owner 确认 §10 后把决策结果回填正文。
  - v3 注记（2026-12-09，第 14 章）：已按答复回填（§10 表后的 v3 回填块与 14.13）；仍开着的清单见 14.13【上线搁置】。
- **v3.2 待办注记（2026-12-10）**：上线计划搁置（老板 2026-12-10 决定）：第 14 章与附录 G、H 随上线计划搁置，重新讨论上线时再做；局域网验收环境怎么搭见第 15 章；MCP 线上照旧不重新部署，MCP 验收改在本地（老板亲自用 Claude Code，连本地测试库）。第 13 章（MCP 线上部署与卸载）是已完成的既有章节，不随上线计划搁置。
- v2（MCP 部署）：执行第 13 章前先完成《02-技术方案》16.14 的 V-1~V-3 技术验证；部署后在验收记录里回填 workers.dev 与自定义域名的大陆可达性实测结论（16.14 的 V-4/V-5 保留项）。

**v0.2 待办了结（v0.3）**：《02-技术方案》v1.1 已发布，本文档本版已对照复核；`ZHIPU_API_KEY` 命名已在 v1.1 统一为 `ZAI_API_KEY`，过期备注随之删除。

## 附录 A：本地 dev 环境（以 deploy/ 实际文件为准）

- 部署配置在仓库 `deploy/docker-compose.yml`，**以实际文件为准**，本文档不复述其内容。
- 仓库根 `.env` 提供 `DB_USER` / `DB_PASSWORD` / `DB_NAME` / `DB_PORT`，已被 `.gitignore` 覆盖；模板见 `.env.example`。
- `deploy/init/01-init.sql`：建库时创建 `vector` 扩展。
- 启动（仓库根目录执行）：`docker compose --env-file .env -f deploy/docker-compose.yml up -d`。
- 现状：容器 `kb-postgres` 运行中，端口 5432，数据库 `knowledge_base`，明细见 §3.1。

## 附录 B：docker-compose.prod.yml 骨架

目标形态（转 Spring Boot 后按实际工程调整）；`${...}` 全部来自源站 `.env`：

```yaml
services:
  postgres:
    image: pgvector/pgvector:pg17
    restart: unless-stopped
    environment:
      POSTGRES_DB: knowledge_base
      POSTGRES_USER: kb
      POSTGRES_PASSWORD: ${POSTGRES_PASSWORD}
    volumes:
      - kb_pgdata:/var/lib/postgresql/data
      - ./init:/docker-entrypoint-initdb.d:ro   # 首次建卷时执行，含创建 vector 扩展
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U kb -d knowledge_base"]
      interval: 5s
      timeout: 3s
      retries: 12
    # 不写 ports：数据库仅在 compose 内网可达

  backend:
    build: ./backend        # Dockerfile 见附录 C
    restart: unless-stopped
    environment:
      DB_HOST: postgres
      DB_PORT: 5432
      DB_NAME: knowledge_base
      DB_USER: kb
      DB_PASSWORD: ${POSTGRES_PASSWORD}
      DEEPSEEK_API_KEY: ${DEEPSEEK_API_KEY}
      ZAI_API_KEY: ${ZAI_API_KEY}
      CORS_ALLOWED_ORIGINS: ${CORS_ALLOWED_ORIGINS:-}
      # 生产激活 prod profile：关闭 springdoc 接口文档（backend/application-prod.yml）
      SPRING_PROFILES_ACTIVE: prod
    volumes:
      - ./backend/data:/app/data   # STORAGE_LOCAL_DIR 默认 ./data/uploads（相对运行目录）；上传文件是私有数据，必须持久化
    depends_on:
      postgres:
        condition: service_healthy
    # 不写 ports：cloudflared 经 compose 网络访问 backend:8080

  cloudflared:
    image: cloudflare/cloudflared:latest
    restart: unless-stopped
    command: tunnel --token ${TUNNEL_TOKEN} run
    depends_on:
      - backend

volumes:
  kb_pgdata:
```

依赖顺序：postgres（healthy）→ backend → cloudflared；数据库与后端均不向宿主机暴露端口。

## 附录 C：后端 Dockerfile 模板

多阶段构建：构建阶段用 Maven 加 JDK 25，运行阶段只带 JRE，镜像更小：

```dockerfile
# ---- 构建阶段 ----
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B -DskipTests package

# ---- 运行阶段 ----
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
```

## 附录 D：cloudflared token 模式

- 采用**控制台托管（token 模式）**：Tunnel 的路由与公共主机名绑定全部在 Zero Trust 控制台配置，源站不写 `config.yml`。
- 源站只需一条命令：`tunnel --token ${TUNNEL_TOKEN} run`，token 来自源站 `.env`。
- 调整绑定（如改 `kb-api.<域名>` 的指向）在控制台操作，源站无需重启容器。

## 附录 E：前端 Pages 构建与 SPA 回退

- SPA 回退文件：仓库放 `frontend/public/_redirects`，内容一行：

  ```
  /* /index.html 200
  ```

  Vite 构建会把它带进 `dist/`，前端路由刷新不再 404。
- 环境变量：Pages 构建设置里配 `VITE_API_BASE_URL`，只填后端地址（如 `https://kb-api.<域名>`）。
- 构建命令 `pnpm build`（pnpm 12.x，lockfile `pnpm-lock.yaml`），产物目录 `dist/`。

---

维护者：运维；变更记录 v0.1 2026-12-05；v0.2 2026-12-05 对齐《02-技术方案》v1.0；v0.3 2026-12-05 对齐《02-技术方案》v1.1：删去 ZHIPU_API_KEY 过期备注，补会话清理定时任务说明（启动 1 分钟后一次、每天 03:30），上传限额对策对齐技术方案默认值，补 CORS 配套与 mock profile 生产禁用；v0.4 2026-12-06 对齐《02-技术方案》v1.1.2：附录 B 补 SPRING_PROFILES_ACTIVE=prod（生产关闭 springdoc）。；v0.5 2026-12-06 新增第 13 章（MCP 服务部署与卸载）与附录 F（v2 数据库卸载 SQL），对齐《02-技术方案》v2.0.0 第 16 章；v0.6 2026-12-06 按 v2 对齐评审修订：13.3 令牌生成改用 .NET CSPRNG（RandomNumberGenerator）并产出 43 字符 Base64URL（Get-Random 非加密安全，弃用；Microsoft 官方文档 2026-12-06 查阅），13.6 与附录 F 拆 A/B 段（默认只卸 MCP、v2 全量回退须主应用同时回退才执行）并补 mcp_ro 角色清理（REVOKE 后 DROP ROLE，PostgreSQL 官方文档 2026-12-06 查阅），13.4 步骤 5 补阈值默认值与限流变量，13.3 补签发告知（日志互见口径，对齐 02·16.8）；v0.7/v0.8 修订内容见版本行；v0.9 2026-12-07 M6 预备批次：第 13 章与附录 F 对照实现逐条核对修订（wrangler 全部改 pnpm exec、13.2 补 Neon 角色 SQL、13.4 补配置 id 回填与 RAG_CANDIDATE_LIMIT、附录 F A 段补库级 CONNECT 撤销——本地卸载演练实测发现），新增 13.8 部署当天操作清单；v0.10 2026-12-07 M6 预备批次评审批次：按评审报告修订——13.8 重写三组结构并重排流程（演练挪到令牌签发前、探活/验收用正式域名、workers.dev 只作备选），重放清单改 5′→3→6→6b→7→8（先删 V6 历史行再重启后端，实测走通），13.2/13.4/13.8 补连接串不进命令行与存放销毁口径，13.3 补 label 唯一与令牌存放，13.6 复核加 DNS 页，README 第十节 npx 残留对齐；v0.11 2026-12-09 v3 部署批次：新增第 14 章（章头、14.1-14.14）与附录 G、H，第 14 章前四节与 18 处原处注记为上一批（96bbee8）所写，本批写完 14.5-14.14 与附录 G、H，四处项目经理裁决落实（版本范围、MCP 时序、回退口径、临时构建做法），13.4 的 v3 注记同步新时序；v0.12 2026-12-09 三份文档对齐批次：14.7 每日备份改两件事（R2 这次不开通，没有异地副本的风险写明）、14.13 更新为已定四件备查（正式子域 kb.zhaoruixi.com、R2 不开通、Hyperdrive 另建无缓存配置、版本范围）、第 14 章与附录 G、H 的正式子域写实 kb.zhaoruixi.com。

## 附录 F：v2 数据库卸载 SQL

> 由主应用侧执行（psql 连 Neon 或 Neon 控制台）。分 A/B 两段：**A 段只卸 MCP（13.6 默认）**，业务表不动；**B 段是 v2 全量回退**，仅当主应用也回退 v2 版本时才执行。执行前先备份。

> **警告（评审发现 2）**：主应用 v2 仍在运行时执行 B 段，会损坏仍在使用的功能——描述向量化（02·16.10：建库/改描述写向量失败、启动回填巡检报错）与多选会话（02·16.11：多选会话查表报错）。

**A 段：只卸 MCP（默认；主应用不动）**——**整块一次执行**：在 psql（单条命令串或单事务）下六条语句原子，
任何一步失败整块回滚、可安全重跑（2026-12-07 卸载演练实测）；Neon SQL Editor 等逐句自动提交的执行器若中途
失败会留下"表已删、角色还在"的半卸载状态，此时按下方"仍报 role cannot be dropped"的逐项排查继续。

```sql
-- 1) MCP 两张表
DROP TABLE IF EXISTS kb_mcp_call_log;
DROP TABLE IF EXISTS kb_mcp_token;

-- 2) 撤销并删除 13.2 创建的 mcp_ro 角色（评审发现 3：卸载后不留仍能直读全部知识数据的数据库凭据）
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM mcp_ro;
REVOKE SELECT (document_id) ON kb_memo_image FROM mcp_ro;
REVOKE ALL ON SCHEMA public FROM mcp_ro;
REVOKE CONNECT ON DATABASE <库名> FROM mcp_ro;
DROP ROLE IF EXISTS mcp_ro;
```

**重装必读（F1，2026-12-07 本地演练实测）**：A 段删掉的两张 MCP 表**不会**因主应用后端重启而自动重建——
flyway_schema_history 里 V6 的记录还在，Flyway 启动只 validate 不重放（实测重启后日志只有
`Successfully validated 6 migrations`，无 Migrating 行）；正确做法是先
`DELETE FROM flyway_schema_history WHERE version='6'` 删掉历史行，再启动一次后端让 Flyway 重新执行 V6
（实测日志出现 `Migrating schema to version 6 - mcp tables`，两表重建）。完整重装顺序见 13.8 步骤 13 的
重放清单——重建两表在先（5′）、重建角色在后（3）：13.2 的授权 SQL 要求 MCP 表已存在，反过来 GRANT 会报
"关系不存在"。

REVOKE / DROP ROLE 语义见 PostgreSQL 官方文档（https://www.postgresql.org/docs/current/sql-droprole.html ，2026-12-06 查阅；2026-12-07 卸载演练实测复证）：角色仍有已授予的权限时 DROP ROLE 报错（"before dropping the role, you must ... revoke any privileges the role has been granted on other objects"），所以先 REVOKE 再 DROP ROLE。**库级 CONNECT 也是依赖**：13.2 的角色授权 SQL（与仓库 scripts/dev-db-mcp-role.* 一致）显式授予了 CONNECT ON DATABASE，缺 `REVOKE CONNECT ON DATABASE <库名>` 时 DROP ROLE 报
`ERROR: role "..." cannot be dropped because some objects depend on it. DETAIL: privileges for database <库名>`——2026-12-07 在 kb-dev-v2 自建库上按 A 段原文实测即此错，补上 CONNECT 撤销后通过。若仍报"role cannot be dropped"，说明还有残留授权，逐项撤销后重试。

**B 段：v2 全量回退（默认不执行；仅当主应用也回退 v2 版本时才执行）**

```sql
-- 1) 删描述向量表
DROP TABLE IF EXISTS kb_category_embedding;

-- 2) 恢复 chat_session.category_id（从关联表回填，恢复 v1 单选结构）
ALTER TABLE chat_session ADD COLUMN category_id uuid;
UPDATE chat_session
SET category_id = (SELECT c.category_id FROM chat_session_category c WHERE c.session_id = chat_session.id LIMIT 1);
DELETE FROM chat_session WHERE NOT EXISTS (SELECT 1 FROM chat_session_category WHERE session_id = chat_session.id);
ALTER TABLE chat_session ALTER COLUMN category_id SET NOT NULL;
ALTER TABLE chat_session ADD CONSTRAINT fk_session_category FOREIGN KEY (category_id)
    REFERENCES kb_category (id) ON DELETE CASCADE;
CREATE INDEX idx_session_category_updated
    ON chat_session (category_id, updated_at DESC, id);
DROP TABLE IF EXISTS chat_session_category;
```

执行后核对（仅 B 段涉及）：chat_session 表结构与 V1__init.sql 的原始定义一致。

## 附录 G：v3 生产 compose 骨架（京东云服务器）【上线搁置】

> 只有一个服务：数据库在 Neon，接入走服务器上已有的反向代理（14.3 路线 A），所以没有 postgres 与 cloudflared 服务（对比附录 B 的 v2 形态）。`${...}` 全部来自部署目录 `.env`（14.5 第 3 步）；跑 Tunnel 备选时另加 cloudflared 服务（照附录 B 的 cloudflared 段）。

```yaml
services:
  backend:
    build: ./backend        # Dockerfile 见附录 C
    restart: unless-stopped
    mem_limit: 3g           # 8 GB 共享内存上给其他服务留余量
    cpus: 2.0               # 4 核共享
    environment:
      DB_HOST: ${DB_HOST}
      DB_PORT: ${DB_PORT}
      DB_NAME: ${DB_NAME}
      DB_USER: ${DB_USER}
      DB_PASSWORD: ${DB_PASSWORD}
      DEEPSEEK_API_KEY: ${DEEPSEEK_API_KEY}
      ZAI_API_KEY: ${ZAI_API_KEY}
      CORS_ALLOWED_ORIGINS: https://kb.zhaoruixi.com
      SPRING_PROFILES_ACTIVE: prod   # 关 springdoc 接口文档（02·20.7 第 5 条）
      JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=60.0
    ports:
      - "127.0.0.1:18080:8080"   # 只绑回环地址【示意，以服务器的实际情况为准】
    volumes:
      - ./backend/data:/app/data   # STORAGE_LOCAL_DIR 默认 ./data/uploads；上传文件是私有数据，必须持久化
    logging:
      driver: json-file
      options:
        max-size: "10m"
        max-file: "3"
```

## 附录 H：v3 卸载与退回（主应用）【上线搁置】

> 接着附录 F 与 13.6 的写法：卸载要拆得干净，但**不删数据**。顺序：先 Cloudflare 侧（下线入口），再服务器侧（停服务、清部署痕迹），数据默认保留。Cloudflare 控制台操作由老板执行【老板到场】。

**Cloudflare 侧**：

| 步 | 操作 | 说明 |
| --- | --- | --- |
| 1 | 删 Access 应用：Zero Trust → Applications → 删正式域名的应用（14.4 L2 建的） | 主应用域名回到无登录状态，卸载期间同事先做完服务器侧再删，或删完立即下线站点（下表第 2 步起） |
| 2 | DNS 页删正式子域的 A 记录（14.3 A1 建的） | 删后 `dig kb.zhaoruixi.com`【示意】不再解析 |
| 3 | 若走了 Tunnel 备选：删 Tunnel（Zero Trust → Networks → Tunnels） | 路线 A 为主时跳过 |
| 4 | 若 14.3 A2 本次改过 SSL 模式：恢复原模式 | 本次没动过就跳过；zone 级设置，恢复避免影响其他站点 |
| 5 | MCP 允许列表移除正式域名并重部署【批准】 | 14.8 第 1 项加过 `https://kb.zhaoruixi.com`；卸载主应用后从 `MCP_ALLOWED_ORIGINS` 移除，`pnpm exec wrangler deploy`（老板机器） |

**服务器侧**（同事执行）：

| 步 | 操作 | 说明 |
| --- | --- | --- |
| 1 | `docker compose down`（部署目录） | 容器停掉并移除；网络随 compose 删除【示意，以服务器的实际情况为准】 |
| 2 | 镜像清理：`docker rmi <backend 镜像>`【示意】 | 只删主应用的镜像；共享服务器上不用 `docker system prune`（14.7 同口径） |
| 3 | cron 清理：`crontab -e` 删每日备份与磁盘检查两行 | `crontab -l`【示意】确认无残留 |
| 4 | 反代摘除：反代配置里删主应用的站点块，重载反代 | 配置检查通过；其他服务不受影响 |

**不删的**（默认保留；要处置先经老板同意【批准】）：

- Neon 里的数据（老板在用的库）；服务器上本来就没有 postgres，卸载不碰库。
- 备份：第二目录的历史备份与 R2 副本默认保留；老板决定处置时再删。
- 上传目录 `./backend/data`：历史文档与图片在里面，默认保留；部署目录删不删由老板定，删时先把上传目录与 `.env` 摘出来。
