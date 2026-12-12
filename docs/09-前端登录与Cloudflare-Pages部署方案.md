# 09 前端登录与 Cloudflare Pages 部署方案

> 适用基线：`acaa2f9`。前端部署到 Cloudflare Pages 的新独立 Git 项目，私有 API 经同域
> Pages Functions 代理到现有 `https://zhaoruixi.com/personal-kb` 后端。
>
> 本文只描述架构与部署步骤，不含任何凭据、账号标识、真实业务数据或验收截图数据。

---

## 1. 目标架构

```
浏览器（https://kb.zhaoruixi.com）
  │  只发同源 HTTPS 请求
  ├── GET  /                      → Pages 静态资源（Vite dist）
  ├── GET  /login                 → 中文登录页
  ├── GET  /api/session           → Pages Function：查询签名会话
  ├── POST /api/session           → Pages Function：校验 kb 凭据，签发 HttpOnly Cookie
  ├── DELETE /api/session         → Pages Function：注销 + 清 Cookie + Clear-Site-Data
  └── *  /personal-kb/api/v1/*    → Pages Function：会话校验 + 固定代理
                                        │ HTTPS + Basic（服务端 Secret 注入）
                                        ▼
                              https://zhaoruixi.com/personal-kb/api/v1/*
                              （现有 nginx Basic + Java 后端）
```

- 前后端同域：浏览器不接触上游 origin，也不接触上游 Basic 凭据。
- Pages 只对 `/api/*` 与 `/personal-kb/*` 调用 Functions（`public/_routes.json`），静态资源走 CDN。
- 不新增 Worker、KV、D1、R2、Neon 或服务器资源；不修改现有 Pages 项目。
- 后端现有 GitHub Actions（构建 JAR / 发布 SHA pre-release）不受影响。

---

## 2. 登录与会话

| 项 | 设计 |
| --- | --- |
| 登录页 | `/login`，中文，沿用现有紫色设计令牌；桌面/移动/深色均已适配 |
| 凭据来源 | 用户名 = `PKB_UPSTREAM_USER`（默认 `kb`）；网页登录口令优先 `PKB_LOGIN_PASSWORD`（独立 Secret），未设置时回退现有 `PKB_UPSTREAM_PASSWORD` |
| 校验位置 | Pages Function 内做常量时间比较：用户名 = `PKB_UPSTREAM_USER`，口令 = `PKB_LOGIN_PASSWORD` 优先、否则 `PKB_UPSTREAM_PASSWORD`；不回源、不写日志、不写任何存储 |
| 会话 Cookie | 线上 `__Host-pkb_session`：`Secure; HttpOnly; SameSite=Strict; Path=/; Max-Age=43200`，无 Domain（host-only） |
| 会话内容 | `v1.<base64url(payload)>.<HMAC-SHA256>`；payload 仅 `v/sub/iat/exp/jti`，不含口令或上游凭据 |
| 签名密钥 | `SESSION_SECRET`，仅 Production Secret；长度不足 32 视为未配置，登录与代理均 503 |
| 有效期 | 默认 12 小时绝对有效；`SESSION_TTL_SECONDS` 可在 5 分钟–24 小时之间收紧或放宽；越界回退默认 |
| 注销 | `DELETE /api/session` → `Set-Cookie: Max-Age=0` + `Clear-Site-Data: "cache", "storage"`；前端清本应用缓存与私有视图 |
| 注销失败 | 网络异常或非 2xx 时仍清本机私有视图，但明确提示“服务器未确认注销，会话可能仍有效”，并保留重试入口；页面刷新不会静默自动登录 |
| 会话过期 / 401 | 清 React Query 内存缓存与本应用浏览器数据，回到登录页 |
| CSRF | SameSite=Strict + 写请求必须带 `X-KB-Client: web` + Origin/Sec-Fetch-Site 精确校验；不应答任何 CORS |
| 域名限制 | 请求 URL 的 origin 必须是正式域名；`*.pages.dev` 预览域即使伪造正式 `Origin` 也拒绝登录、会话与代理 |
| 限速 | 登录 5 次 / 5 分钟 / IP；代理 1200 次 / 分钟 / IP；超限 429 + `Retry-After` |
| 错误信息 | 登录失败统一中文提示，不区分用户名/口令错误；不回显口令 |

### 2.1 已知边界

- 会话是无状态 HMAC，**没有服务端全局吊销表**。主动退出依赖服务端清 Cookie；如需“所有设备立即下线”，需要额外 KV/Durable Object。
- 限速是 Worker isolate 内的 best effort，**不是全局精确速率限制**；生产建议再加 Cloudflare Rate Limiting 规则（见 §5.6）。
- 口令常量时间比较只消除按内容提前返回的时序差异；长度差仍会提前结束，属于常规边界。

### 2.2 独立登录口令（推荐，可自行轮换）

`PKB_LOGIN_PASSWORD` 是仅用于网页登录的 Cloudflare Secret（加密存储，保存后不可回读）。
它把“网页登录口令”和“上游 Basic 口令”解耦，因此不必为了换一个好输入的口令去改 nginx：

- **设置非空白值后**：`POST /api/session` 只接受该口令；`PKB_UPSTREAM_PASSWORD`（旧口令）
  立即不能再用于网页登录。
- **未设置 / 空值 / 仅空白**：回退 `PKB_UPSTREAM_PASSWORD`，现有登录保持不变。
- **空值防护**：空口令输入始终 400；空白 Secret 不会被当成有效口令，也不会让空口令通过。
- **首尾空白**：`PKB_LOGIN_PASSWORD` 的首尾空白会被忽略；请只填口令本身，仅空白视为未设置。
- **代理不受影响**：上游 Basic 始终注入 `PKB_UPSTREAM_PASSWORD`，改登录口令不会导致
  API 401/502。
- **上游 Basic 是另一道门**：旧 `PKB_UPSTREAM_PASSWORD` 若已泄漏，它仍可能直接访问
  `zhaoruixi.com/personal-kb` 的 Basic 保护；担心泄漏时请同时轮换 nginx 口令并同步更新
  `PKB_UPSTREAM_PASSWORD`，再重新部署。
- **不落盘**：口令只在 Worker 内存中做常量时间比较，不写 Cookie/日志/存储，也不回显。
- **会话不自动吊销**：会话是无状态 HMAC，改登录口令不会让已签发的会话失效；需要所有
  设备立即下线时，轮换 `SESSION_SECRET` 并重新部署。

**操作（Production，口令由你自行选择，不要发给任何人或写进仓库）：**

1. Cloudflare Dashboard → Workers & Pages → `personal-kb-web` → Settings →
   Variables and Secrets → Production → Add。
2. 名称填 `PKB_LOGIN_PASSWORD`，值填新口令，选择 **Encrypt** 保存为 Secret。
3. **重新部署才生效**：保存 Secret 不会自动进入已经运行的 Functions。到 Deployments →
   最新 Production deployment → Retry deployment（或让 `main` 产生新提交触发自动部署）。
   在部署完成前，旧运行实例仍按旧值校验。
4. 部署完成后验证：打开 `https://kb.zhaoruixi.com/login`，用户名 `kb`（或你设置的
   `PKB_UPSTREAM_USER`）+ 新口令 → 200；旧 `PKB_UPSTREAM_PASSWORD` 口令 → 401；登录后
   API 仍正常。
5. 再次修改：重复 1–3。删除 `PKB_LOGIN_PASSWORD` 后重新部署会回退旧上游口令；若怀疑
   泄露，不建议只删除它，应同时轮换上游口令和 nginx 配置。

CLI 方式（交互输入，口令不落命令行）：

```powershell
cd frontend
pnpm dlx wrangler@4.171.0 pages secret put PKB_LOGIN_PASSWORD --project-name personal-kb-web
```

> 为什么不能直接改 `PKB_UPSTREAM_PASSWORD`：该 Secret 同时用于代理注入上游 Basic。
> 只改它而不改 nginx，会让登录成功但 API 全部 401/502；因此网页登录使用独立的
> `PKB_LOGIN_PASSWORD`。

---

## 3. 私有 API 代理安全边界

入口：`frontend/functions/personal-kb/[[path]].ts` → `functions/_lib/proxy.ts`。

| 边界 | 规则 |
| --- | --- |
| 目标 origin | 代码常量 `https://zhaoruixi.com`，不可由环境变量、请求头或查询参数改写（防 SSRF） |
| 目标路径 | 必须以 `/personal-kb/api/v1/` 开头；actuator、静态页、管理端、swagger、MCP 全部 404/403 |
| 方法 | 只允许 `GET/HEAD/POST/PUT/PATCH/DELETE`；其余 405 |
| 路径穿越 | URL 规范化后再校验前缀；拒绝编码斜杠/反斜杠、双斜杠、控制字符、超长路径与查询 |
| 会话 | 无有效会话一律 401（清 Cookie），不把匿名请求传到上游 |
| 域名 | 请求 URL origin 必须是正式域名；预览域/任意绑定域 403 |
| 来源 | 写请求 Origin 必须精确等于正式域，且 `Sec-Fetch-Site` 为 same-origin/none；否则 403 |
| CSRF | 写请求必须带 `X-KB-Client: web`；缺失 403 |
| 请求头 | 白名单：`accept, accept-language, cache-control, content-type, if-modified-since, if-none-match, last-event-id, range, x-request-id`；丢弃 Cookie/Authorization/Origin/Host/X-Forwarded-* |
| 上游认证 | 服务端注入 `Authorization: Basic <Secret>`；该头永不回传 |
| 响应头 | 白名单：`content-type, content-disposition, content-range, accept-ranges, etag, last-modified, retry-after, x-request-id`；丢弃 Set-Cookie/CORS/Server |
| 缓存 | API 一律 `Cache-Control: no-store`；SSE 加 `no-cache, no-store, no-transform` + `X-Accel-Buffering: no` |
| 跳转 | `redirect: 'manual'`；上游 3xx 转 502，不回传 Location |
| 上游鉴权失败 | 上游 401/403 转 502，不向浏览器暴露 Basic 挑战 |
| SSE | 响应体直接流式回传，不缓冲；客户端断开通过 `request.signal` 传播；不设总时长超时 |
| 下载 | 透传 `Content-Disposition`（含 RFC 5987 文件名） |
| 上传 | multipart 请求体流式转发；后端既有的 20MB/文件、100MB/请求上限不变 |
| 图片 | 原始字节透传，保留 `Content-Type`；`no-store` 防止私有图片进入共享缓存 |
| 登录请求体 | 流式读取，实际字节超过 4096 立即 413，不先完整读入内存；`Content-Length` 只作提前拒绝快路径 |

---

## 4. 本地开发

### 4.1 `pnpm dev`（本地直连）

```powershell
cd frontend
pnpm dev            # 5173，/api 与 /actuator 仍代理到 http://localhost:8080
```

- 保持原有体验；`/api/session` 返回 `{authenticated:true, mode:"local"}`，不显示登录门禁。
- 不需要任何凭据，不访问远端。

### 4.2 `pnpm dev:remote`（真实远端、仅回环）

```powershell
pnpm dev:remote
# 等价于 powershell -NoProfile -ExecutionPolicy Bypass -File scripts/dev-remote.ps1
```

- 仅监听 `127.0.0.1:5179`（`strictPort`）；`allowedHosts` 只放行回环，防 DNS rebinding。
- Vite 服务端中间件复用 `functions/_lib` 的会话与代理逻辑，与线上行为一致。
- 凭据读取：Windows 凭据管理器目标 `personal-kb-nginx`，用户 `kb`；口令只写入 Vite 进程环境
  `KB_REMOTE_PASSWORD`，脚本退出时清除。不写日志、不写磁盘、不进命令行、不进 `VITE_*`。
- 浏览器只请求 `http://127.0.0.1:5179/personal-kb/...`；DevTools 中看不到上游 Basic。
- 未注入凭据时仍可打开登录页（登录返回 503 “服务未完成安全配置”），便于只做 UI 截图。

### 4.3 端口

- `pnpm dev`：5173（默认）。
- `pnpm dev:remote`：5179（专用）。
- 测试/截图临时端口用过 18099；结束按 PID 释放，不占用 8080。

---

## 5. Cloudflare Pages 部署

### 5.1 新建独立项目

| 配置 | 值 |
| --- | --- |
| 项目类型 | Pages → Connect to Git（新建，不复用现有项目） |
| 项目名 | `personal-kb-web`（与 `frontend/wrangler.toml` 一致） |
| 仓库 / 生产分支 | `voidvvv/personal-knowledge-base` / `main` |
| Root directory | `frontend` |
| Build command | `corepack enable && corepack prepare pnpm@12.21.0 --activate && pnpm install --frozen-lockfile && pnpm build` |
| Build output | `dist` |
| Node | `NODE_VERSION=22`（Vite 8 要求 `^20.19.0 || >=22.12.0`；pnpm 12.21.0 要求 Node ≥18） |
| Functions | `frontend/functions/` 自动打包；`wrangler.toml` 已声明 `pages_build_output_dir = "dist"` |
| 构建时变量 | 不需要 dashboard 注入：`.env.production` 已写 `VITE_API_BASE_URL=/personal-kb`（仅路径，非密钥） |

> 官方 API 的 `POST /accounts/{account_id}/pages/projects` 支持 `source.type = "github"` 与
> `source.config`，需要 `Pages Write`；Git 集成能否成功还取决于 Cloudflare GitHub App 是否
> 已获得本仓库权限。若 App 未覆盖本仓库，需先在 Cloudflare 控制台授权。

### 5.2 生产 Secret（只放 Production）

在 Pages 项目 → Settings → Environment variables，**Production 环境**：

| 名称 | 类型 | 值 |
| --- | --- | --- |
| `SESSION_SECRET` | Secret | 32 字节以上随机值（建议 48 字节） |
| `PKB_UPSTREAM_USER` | Plain | `kb` |
| `PKB_UPSTREAM_PASSWORD` | Secret | 现有 `kb` 用户的真实口令（代理注入上游 Basic，不能随意改） |
| `PKB_LOGIN_PASSWORD` | Secret（可选，推荐） | 仅网页登录使用的独立口令；设置后旧上游口令不能再登录；不设/空白则回退 `PKB_UPSTREAM_PASSWORD` |

- **不要**在 Preview 环境配置这些值；缺少 Secret 时登录与代理 503 fail closed。
- 不要把 Secret 写进 `.env*`、`wrangler.toml`、GitHub Actions 或代码。
- 本地生成 `SESSION_SECRET`（输出不要贴到聊天或仓库）：
  ```powershell
  [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(48))
  ```
- CLI 方式（本机 wrangler OAuth 可用）：
  ```powershell
  cd frontend
  pnpm dlx wrangler@4.171.0 pages secret put SESSION_SECRET --project-name personal-kb-web
  pnpm dlx wrangler@4.171.0 pages secret put PKB_UPSTREAM_PASSWORD --project-name personal-kb-web
  pnpm dlx wrangler@4.171.0 pages secret put PKB_LOGIN_PASSWORD --project-name personal-kb-web
  ```
  交互输入，口令不落命令行。
- **生效条件**：新增/修改任何 Secret 后都必须重新部署（Retry deployment 或新提交触发），
  部署完成才替换运行中的 Functions；Secret 本身保存后不会热更新。

> 轮换：只改网页登录口令 → 更新 `PKB_LOGIN_PASSWORD` 并重新部署；改 nginx `kb` 口令 →
> 同步更新 `PKB_UPSTREAM_PASSWORD` 并重新部署；改 `SESSION_SECRET` 会立即使所有现有会话失效。

### 5.3 自动部署

- Pages Git 集成：`main` 有新提交 → 自动构建 `frontend` → 部署生产。
- 不需要新增 GitHub Actions；现有后端 workflow 不动。
- 生产域名在首次成功部署后绑定；`*.pages.dev` 只作内部探活。

### 5.4 绑定 `kb.zhaoruixi.com`

1. Pages 项目 → Custom domains → Set up a custom domain → `kb.zhaoruixi.com`。
2. 官方 API `POST /accounts/{account_id}/pages/projects/{project_name}/domains` 需要 `Pages Write`；
   但 DNS 记录需要另行创建。当前 wrangler OAuth 只有 zone read，若不能写 DNS，请在控制台绑定或
   临时授予 DNS 编辑权限。
3. 验证：
   ```powershell
   Resolve-DnsName kb.zhaoruixi.com
   curl.exe -I https://kb.zhaoruixi.com/
   ```

### 5.5 上线验收清单

| # | 检查 | 期望 |
| --- | --- | --- |
| 1 | 未登录访问首页 | 跳转 `/login`，中文紫色登录页 |
| 2 | 错误口令 | 401 中文提示，不签发 Cookie |
| 3 | 正确 `kb` 凭据 | 登录成功，跳回 `next`；Cookie 为 `__Host-pkb_session`，JS 不可读 |
| 4 | 登录后总览 | 数据来自真实后端（只读 GET） |
| 5 | 匿名请求 `/personal-kb/api/v1/...` | 401，无 CORS 头 |
| 6 | 预览域 `*.pages.dev` | 登录/会话/代理均 403 或 503，不泄露配置 |
| 7 | 退出登录 | 清 Cookie、回登录页；私有本地数据清除、主题保留 |
| 8 | 退出失败（断网模拟） | 明确警告会话可能仍有效；刷新不自动登录；重试可恢复 |
| 9 | 文档下载 / 图片 | 200；下载文件名正确；图片字节完整 |
| 10 | 自动部署 | push main 后 Pages 自动构建成功 |
| 11 | 现有资源 | 其他 Pages 项目、后端 Actions、Neon、R2、服务器均未动 |
| 12 | 独立登录口令 | 设置 `PKB_LOGIN_PASSWORD` 并重新部署后，新口令 200、旧上游口令 401，代理 API 仍正常 |

> SSE 真实问答属于写操作；上线验收默认只做只读项。流式透传由单测覆盖。

### 5.6 建议的 Cloudflare Rate Limiting 规则

代码内限速是 per-isolate 的 best effort。建议在控制台增加：

- `POST /api/session`：5 次 / 分钟 / IP，超限阻断 10 分钟；
- `/personal-kb/*`：按图片/详情页实际请求量设 300–1200 次 / 分钟 / IP。

是否可用取决于账号套餐；未配置时仍保留代码内限速。

### 5.7 回滚

1. Pages → Deployments → 选择上一个成功部署 → Rollback。
2. 下线：解绑 `kb.zhaoruixi.com`，按需删除 DNS 记录（需要 DNS 写权限）。
3. 删除 Pages 项目仅在确认不再使用时执行；不要影响其他 Pages 项目。
4. 后端与数据库无需回滚：本方案不新增表、不迁移、不改后端配置。

---

## 6. 测试与截图

| 命令 | 结果 |
| --- | --- |
| `pnpm exec tsc -b` | 通过（app + node + functions/server） |
| `pnpm exec eslint .` | 通过，0 error 0 warning |
| `pnpm exec vitest run --pool=threads` | **76 个测试文件，607 个用例全部通过**（沙箱内用 `--pool=threads` 规避子进程管道限制；标准 `pnpm test` 等价） |
| `pnpm exec vitest run --coverage --pool=threads` | 通过：statements 92.34% / branches 84.39% / functions 93% / lines 92.46%（阈值 80%） |
| `pnpm build` | 通过；`dist/` 含 `_headers`、`_redirects`、`_routes.json`、`theme-init.js`、favicon/图标 |

### 6.1 自动化覆盖

- 服务端：
  - 会话签名/篡改/过期/未来签发/Cookie 属性；
  - 路径白名单与穿越、方法限制、请求/响应头过滤；
  - 匿名 401、跨站 403、缺 CSRF 头 403、预览域 403、限速 429、上游 3xx→502、上游 401→502、网络错误 502；
  - 登录成功/失败/常量时间比较/未配置 Secret 503；
  - 独立登录口令：新口令优先、旧上游口令禁用、未设置/空白回退、空口令与空白 Secret 防护、
    代理 Basic 仍使用上游口令；
  - 登录体流式限长（含不关闭的流也立即返回、恰好 4096 不误判）；
  - SSE 逐块透传、下载头保留、无 Origin 的图片/下载 GET；
  - Functions 目录结构守卫：测试与辅助文件仅在 `_lib/` 下，不注册为路由。
- 前端：
  - 登录页中文渲染、空输入、错误提示、站内 `next`、开放重定向拒绝；
  - 401 广播、登录/退出状态、退出失败警告与重试、刷新不自动登录；
  - 只清本应用 `kb.*`、`kb-/pkb-` 前缀缓存与 IndexedDB，保留主题与其他应用数据；
  - 既有 500+ 用例回归通过。

### 6.2 截图（`docs/screenshots/`）

| 文件 | 内容 |
| --- | --- |
| `10-登录页-桌面.png` | 1440×900 未登录桌面登录页 |
| `11-登录页-移动端.png` | 390×844（2x）未登录移动端登录页 |
| `12-登录页-深色.png` | 1440×900 深色未登录登录页 |

> 截图由 `frontend/scripts/login-screenshots.mjs` 在**无凭据、未登录**的本地前端生成，只含界面像素，
> 不含账号、文档、备忘或验收数据。

---

## 7. 维护要点

1. 生产 Secret 只在 Cloudflare Production 环境；Preview 保持为空。
2. 网页登录口令优先用独立 Secret `PKB_LOGIN_PASSWORD`，改完必须重新部署才生效；未设置时回退
   `PKB_UPSTREAM_PASSWORD`。改上游口令要同步 nginx；怀疑泄露时轮换 `SESSION_SECRET`
   强制全体下线。
3. 会话 Cookie 依赖 `https` 与 `__Host-` 前缀；本地 dev:remote 使用普通 Cookie 名并只在回环 HTTP 下工作。
4. 代理目标 origin/path 是代码常量；新增后端路径时只放行 `/personal-kb/api/v1/` 下明确段名，避免把管理端点带出去。
5. 若未来引入 Service Worker 或 IndexedDB，缓存/库名请使用 `kb-`/`pkb-` 前缀，退出清理才能覆盖且不误删其他应用数据。
