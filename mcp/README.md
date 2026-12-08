# MCP 服务接入指南（个人知识库）

本文件写给两类读者：拿到访问令牌、想把本服务的 MCP 装进 AI 工具的使用者；以及以后维护
本服务的人。安装到具体 AI 工具的步骤见第三节和第四节；本地开发、测试、部署见第七节，
不在这里重复。

## 一、这是什么

**个人知识库 MCP 服务**：把你的个人知识库暴露为 MCP（Model Context Protocol）检索服务，
供 Claude Code 等支持 MCP 的 AI 工具调用，在对话里直接检索你的知识库。

| 项 | 值 |
| --- | --- |
| 线上地址 | `https://mcp.zhaoruixi.com/mcp` |
| 协议 | MCP Streamable HTTP（无状态，单端点，仅 POST） |
| 认证 | 静态 Bearer 令牌，每请求校验 |
| 限流 | 60 次/分钟/令牌，超限回 429 |
| 能力 | 只读检索服务：三个工具全部只读，不会修改知识库内容 |

> 地址细节：单端点 `POST /mcp`（`GET`/`DELETE` 回 405，属协议允许的形态）。服务无状态，
> 不发 `Mcp-Session-Id`；协议版本支持 2025-06-18 与 2025-11-25（设计见 `docs/02` 16.3）。
> workers.dev 默认地址在中国大陆访问不通，接入一律用上面的正式域名。

三个工具（工具名、入参出参的设计依据是 `docs/02` 16.4）：

| 工具 | 做什么 | 什么时候用 |
| --- | --- | --- |
| `search_knowledge_base` | 输入原始问题，自动匹配最相关的知识库并检索文档片段 | 不知道有哪些知识库、或不确定该用哪个时；直接问问题 |
| `search_knowledge_base_in` | 在指定的知识库（可传多个 id）里检索文档片段 | 已经知道目标库 id 时，跳过自动匹配 |
| `list_knowledge_bases` | 返回知识库清单（id、名称、描述、文档数） | 先看有哪些库、拿到 id 再检索；也是自动匹配未命中时的兜底 |

在 AI 工具的对话里可以这样问（以 Claude Code 为例）：

- 「列出我的知识库」→ 调用 `list_knowledge_bases`；
- 「在知识库里查一下：FastAPI 怎么定义路由？」→ 调用 `search_knowledge_base`，问题原话直接传；
- 「在知识库 id 为 `<uuid>` 的库里查一下：…」→ 范围更准，调用 `search_knowledge_base_in`。

服务端对问题是否命中的判定：只有相似度 ≥ 0.50 的库才进匹配结果，一个都不过线时返回
「未匹配到知识库」的提示（并建议先调 `list_knowledge_bases`）。

## 二、开始之前：你需要什么

**访问令牌**——唯一需要的凭证。

| 项 | 说明 |
| --- | --- |
| 格式 | `kbmcp_` 前缀 + 43 位随机串（Base64URL，256 位熵） |
| 向谁要 | 本项目的令牌签发人（项目 owner）。每人一个，按使用者标签（label）管理 |
| 怎样保管 | 存你本机的密码管理器；**不进代码仓库、不进截图、不进聊天记录**、不进任何被跟踪的文件 |
| 明文可见次数 | 令牌明文只在你收到的那一次能看到（服务端只存 SHA-256 哈希，签发人也找不回） |
| 丢了怎么办 | 找签发人把你的 label 作废并重签，立即生效；作废只影响你一个人 |

令牌即权限。任何有效令牌都能检索全部知识库内容，并查看调用日志（含问题摘要 200 字，
调用方之间互见）。所以：

- 不要把令牌写进任何会进 git 的文件；示例与文档一律用 `<你的访问令牌>` 这类占位符；
- 不要把令牌贴进截图、演示、录屏、群聊；
- 怀疑泄漏：立刻找签发人作废重签（常见问题一节有完整流程）。

## 三、安装到 Claude Code

**1) 添加**

```bash
claude mcp add --transport http kb https://mcp.zhaoruixi.com/mcp --header "Authorization: Bearer <你的访问令牌>"
```

- `kb` 是你在 Claude Code 里给本服务起的名字，可换；本文件示例统一用 `kb`。
- 添加命令只写配置，不校验令牌：令牌错了要到调用时才报 401。这条命令的形式已由项目
  owner 实测可用。
- 不带 `--scope` 时写入 **local 作用域**（写进你个人配置 `~/.claude.json` 里当前项目的条目），
  无批准环节，加完即用。

**2) 确认已连接**

```bash
claude mcp list     # kb 应显示 ✔ Connected
claude mcp get kb   # 查看该服务器详情与状态
```

会话内输入 `/mcp` 可查看连接状态与工具清单（应有 3 个工具）。

**3) 调用**

对话里直接说，例如：

- 「列出我的知识库」
- 「在知识库里查一下：〈你的问题〉」

**4) 移除**

```bash
claude mcp remove kb
```

### 三·1 三种作用域

`claude mcp add` 用 `--scope`（简写 `-s`）指定配置写到哪、对谁生效：

| 作用域 | 写到哪 | 对谁生效 |
| --- | --- | --- |
| `local`（默认） | 你个人配置 `~/.claude.json` 中当前项目的条目 | 只对**执行添加命令的那个目录**里的会话生效，只对你自己可见 |
| `project` | 项目根的 `.mcp.json`（随 git 共享给整个团队） | 同目录的会话；首次使用前须交互式批准（见三·2） |
| `user` | 你个人配置 `~/.claude.json` 的顶层条目 | 所有项目可用，只对你自己可见。想跨项目使用就选它 |

> `.mcp.json` 条目必须有 `"type": "http"` 字段（远程 MCP 写 `http`，等价别名 `streamable-http`）。
> 只有 `url` 没有 `type` 的条目会被当成 stdio 本地服务器处理而报错——这是 Claude Code 的
> 配置校验规则，不是本服务的限制。

### 三·2 项目级作用域的批准门槛

`--scope project` 把配置写进项目根的 `.mcp.json`（通常随 git 提交共享）。出于安全考虑，
Claude Code 对 `.mcp.json` 里的服务器有批准门槛：

- 首次使用前须**交互式运行一次 `claude`**，按提示批准该服务器；
- 批准前 `claude mcp list` 会显示 ``⏸ Pending approval (run `claude` to approve)``；
- 批准状态记在你个人配置 `~/.claude.json`（按项目路径分别记）；`claude mcp reset-project-choices`
  可重置批准选择。

`.mcp.json` 示例（手动维护该文件时照此写；注意 `type` 不能省）：

```json
{
  "mcpServers": {
    "kb": {
      "type": "http",
      "url": "https://mcp.zhaoruixi.com/mcp",
      "headers": { "Authorization": "Bearer <你的访问令牌>" }
    }
  }
}
```

> 令牌明文会落进 `.mcp.json`（项目根、通常随 git 共享）。提交前想清楚：要么不提交令牌
> 版本（用 `${VAR}` 引用环境变量，如 `"Bearer ${KB_MCP_TOKEN}"`，Claude Code 支持该写法），
> 要么干脆用 local/user 作用域，配置留在你自己机器上。
>
> 设了 `${VAR}` 引用就必须真的设变量：未设置时 Claude Code 会在 `claude mcp list` 里给
> 一条变量缺失的警告，然后带着未展开的字面文本（服务端收到 `${KB_MCP_TOKEN}` 字面量）
> 去请求——结果也是 401。

### 三·3 无头/自动化场景：会话级加载

无头（非交互）或自动化场景不走项目级审批，用会话级加载：准备一个 MCP 配置文件（内容
即上方 `.mcp.json` 示例），启动时带上两个参数：

```bash
claude --mcp-config <配置文件路径> --strict-mcp-config
```

### 三·4 令牌明文提醒

**`claude mcp get kb` 会明文打印 Authorization 头里的完整令牌**。演示、录屏、排障贴输出时
先隐去令牌；共享屏幕上不要运行验证令牌的命令。

## 四、安装到别的 AI 工具

> 每个小节标注了核实情况：**已按官方文档核实**（附出处与查阅日期）或**未能核实**。
> 核实 = 亲自打开该工具的官方文档页，读到的写法与本文一致。工具迭代快，本文的核实
> 日期仅供参考；以各工具当前官方文档为准。

### 4.1 Codex（OpenAI）

> **已按官方文档核实**：developers.openai.com/codex/mcp/（2026-12-08 查阅）。

**配置文件在哪**：`~/.codex/config.toml`（全局）；或项目 `.codex/config.toml`（仅受信项目）。
CLI 与 IDE 扩展共用同一份配置。

**写法**（TOML）——本服务是 Streamable HTTP 服务器，用 `url` + `bearer_token_env_var`：

```toml
[mcp_servers.kb]
url = "https://mcp.zhaoruixi.com/mcp"
bearer_token_env_var = "KB_MCP_TOKEN"
```

令牌须先设进环境变量 KB_MCP_TOKEN：值是裸令牌（`kbmcp_…` 开头），**不带 Bearer 前缀**
——Codex 自己在 Authorization 头里拼上 Bearer。两种常见错法都表现为 401：没设变量
（请求不带令牌）；把 Bearer 开头的整串设进变量（请求头变成 `Bearer Bearer …`）。

**怎样确认连上**：codex 终端界面（TUI）里输入 `/mcp`，应列出 kb 与其工具。

### 4.2 Claude 桌面应用（Claude Desktop）

> **已按官方文档核实**：claude.com/docs/connectors/custom/remote-mcp（2026-12-08 查阅）。

Claude 桌面应用与 claude.ai 共用同一套「连接器」体系。步骤（Free/Pro/Max 计划直接可加；
Team/Enterprise 需 Owner 在 Organization settings > Connectors 先加）：

1. 打开 **Customize > Connectors**（设置里的连接器页）；
2. 点 **Add custom connector**，MCP server URL 填 `https://mcp.zhaoruixi.com/mcp`；
3. 认证选 **No sign-in**（本服务不支持 OAuth，只用静态令牌）；
4. **Request headers** 添加 `authorization` = `Bearer <你的访问令牌>`（Claude 不替你补
   `Bearer` 前缀，前缀和空格都要自己带上；保存后 Claude 不再显示该值）；
5. 保存。聊天输入框旁 "+" → Connectors 里启用后即可用。

> 认证设置（OAuth 凭证与请求头）保存后不可改：要改只能删除连接器重新添加。
> 桌面应用与 claude.ai 网页版共用连接器列表，加一次两边都有。

### 4.3 Cursor

> **已按官方文档核实**：cursor.com/docs/context/mcp（2026-12-08 查阅）。

**配置文件在哪**：全局 `~/.cursor/mcp.json`（所有项目生效）；项目级 `.cursor/mcp.json`
（仅当前项目）。也可在 Cursor 的 Customize 页里管理。

**写法**：

```json
{
  "mcpServers": {
    "kb": {
      "url": "https://mcp.zhaoruixi.com/mcp",
      "headers": { "Authorization": "Bearer ${env:KB_MCP_TOKEN}" }
    }
  }
}
```

- `${env:KB_MCP_TOKEN}` 由 Cursor 解析为你环境里的变量值，令牌不落配置文件明文
  （Cursor 对 `url`/`headers` 支持该插值语法）。
- 令牌须先设进环境变量 KB_MCP_TOKEN。

**怎样确认连上**：保存后重启 Cursor，Customize 页的 MCP 列表里 kb 已启用；或直接在
对话里按第五节问一句，能调出工具即已连上。

### 4.4 Windsurf

> **已按官方文档核实**：docs.windsurf.com/windsurf/cascade/mcp（2026-12-08 查阅）。

**配置文件在哪**：`~/.codeium/windsurf/mcp_config.json`。

**写法**（远程 HTTP 服务器用 `serverUrl`/`url` + `headers`）：

```json
{
  "mcpServers": {
    "kb": {
      "serverUrl": "https://mcp.zhaoruixi.com/mcp",
      "headers": { "Authorization": "Bearer ${env:KB_MCP_TOKEN}" }
    }
  }
}
```

- Windsurf 对 `headers` 支持 `${env:VAR}` 与 `${file:<路径>}` 插值；`${file:...}` 可把
  令牌放本机文件里（路径支持 `~`），比环境变量更隐蔽。
- `${file:...}` 引用的文件读不到时该写法原样保留，连不上时先查文件路径。
- 令牌须先设进环境变量 KB_MCP_TOKEN：**变量未设置时 `${env:VAR}` 解析为空字符串**，表现为 401，且本地无任何报错。

**怎样确认连上**：Cascade 面板右上角 MCPs 图标 → kb 条目下应列出 3 个工具；之后可在
对话里直接用。

### 4.5 Gemini CLI

> **已按官方文档核实**：google-gemini/gemini-cli 官方仓库文档，raw.githubusercontent.com/google-gemini/gemini-cli/main/docs/tools/mcp-server.md
> 与 docs/cli/settings.md（2026-12-08 查阅）。

**配置文件在哪**：用户级 `~/.gemini/settings.json`；项目级 `<项目>/.gemini/settings.json`。

**写法**——注意用 `httpUrl`（`url` 字段是 SSE 端点专用，本服务不支持 SSE）：

```json
{
  "mcpServers": {
    "kb": {
      "httpUrl": "https://mcp.zhaoruixi.com/mcp",
      "headers": { "Authorization": "Bearer <你的访问令牌>" }
    }
  }
}
```

**怎样确认连上**：会话里输入 `/mcp`，应列出 kb 与 3 个工具。

> 令牌在 settings.json 里是明文（Gemini CLI 文档只演示了 `env` 块的环境变量展开，
> `headers` 未演示展开）。settings.json 在你用户目录下，注意文件权限；演示、截图前
> 先检查该文件不会入镜。

### 4.6 OpenCode

> **已按官方文档核实**：opencode.ai/docs/mcp-servers/（2026-12-08 查阅）。

**配置文件在哪**：项目 `opencode.json` / `opencode.jsonc`；或用 CLI 添加（`--global`
写入全局配置，每个项目都可用）。

**写法一：CLI**

```bash
opencode mcp add kb --global --url https://mcp.zhaoruixi.com/mcp --header "Authorization=Bearer {env:KB_MCP_TOKEN}"
```

- 引号让 `{env:KB_MCP_TOKEN}` 字面写入配置，由 OpenCode 在连接时解析为环境变量值。
- 令牌须先设进环境变量 KB_MCP_TOKEN：**变量未设置时 `{env:...}` 解析为空值**，表现为 401，且本地无任何报错。

**写法二：手写 opencode.jsonc**

```jsonc
{
  "$schema": "https://opencode.ai/config.json",
  "mcp": {
    "servers": {
      "kb": {
        "type": "remote",
        "url": "https://mcp.zhaoruixi.com/mcp",
        "oauth": false,
        "headers": { "Authorization": "Bearer {env:KB_MCP_TOKEN}" }
      }
    }
  }
}
```

**怎样确认连上**：`opencode mcp list`（或会话里 `/mcps`），kb 应显示已连接。

> `oauth: false` 明确关闭 OAuth 协商——本服务只收静态令牌、不提供 OAuth；不关的话
> OpenCode 默认会对远程服务器走 OAuth 探测并显示 needs authentication。

### 4.7 其他工具（通用做法）

本服务只支持静态 Bearer 令牌，不支持 OAuth。任何支持「远程 MCP（Streamable HTTP）」
的工具都能按三步接：

1. 服务器地址填 `https://mcp.zhaoruixi.com/mcp`；
2. 认证方式选「API key / Bearer / 自定义请求头」，请求头里填
   `Authorization: Bearer <你的访问令牌>`（含 `Bearer` 前缀与空格）；
3. 填完按第五节确认连接；遇到 401/403/连不上按第六节排查。

> 只支持 OAuth、不支持自定义请求头的工具，当前接不了本服务；OAuth 是本服务的后续
> 升级路径（见 `docs/02` 16.5）。

## 五、怎样确认装好了

装好后问三句话（Claude Code 里对话直接说；其他工具同理）：

| 工具 | 问法 | 预期返回 |
| --- | --- | --- |
| `list_knowledge_bases` | 「用 list_knowledge_bases 列出我的知识库」 | 返回库清单（id、名称、描述、文档数）；当前线上只有一个默认知识库（描述为空、文档数为 0），应能在清单里看到它 |
| `search_knowledge_base` | 「用 search_knowledge_base 检索：〈一个与库内容无关的问题〉」 | 返回「未匹配到知识库」的提示，并建议先调 `list_knowledge_bases`。因为目前库里还没有文档 |
| `search_knowledge_base_in` | 「用 search_knowledge_base_in 在 id 为 〈list 返回的 id〉 的库里检索：〈问题〉」 | 传有效 id 正常返回（当前没有文档，chunks 为空数组）；传不存在的 id 会返回「知识库不存在」的明确报错 |

**如实说明：目前线上数据的情况**——目前只有一个默认知识库，还没有描述和文档：
查知识库列表能看到它，提问会提示「未匹配到知识库」。**这是数据没准备好，不是安装
有问题**。等主应用把文档入库（并补上知识库描述）后，检索才有实质结果。

**数据就绪后**，同样三句问法：
- `list_knowledge_bases` → 清单里库有描述、文档数 > 0；
- `search_knowledge_base` → 返回片段列表（rank、相似度、文档标题、标题路径、正文）；
- `search_knowledge_base_in` → 传有效 id 返回片段列表。

管理页（备选）：主应用前端的「MCP 管理」页（`/mcp` 页，本地 5173）输入地址与令牌，
能连接、看工具清单、试调工具、看调用日志；令牌只在当次页面会话内保留，刷新要重输
（见 `docs/02` 16.12）。

## 六、常见问题

**连接失败或 401**——令牌不对或已作废。
- 先查请求头格式：`Authorization: Bearer kbmcp_…`（`Bearer` 与令牌之间一个空格，别漏）；
- 令牌抄错、带进换行/空格，或已作废都会 401。找签发人确认你的 label 是否仍有效；
- 注意 `claude mcp get kb` 明文显示令牌——排障输出贴给别人看前先隐去。

**403（只出现在浏览器类调用方）**——来源（Origin）校验不通过。本服务按 MCP 规范对
带 Origin 头的请求做来源校验，不在允许列表直接 403。**命令行工具（Claude Code/Codex
/Gemini CLI 等）不发 Origin 头，不受影响**；浏览器侧只有本地管理页（`http://localhost:5173`
与 `http://127.0.0.1:5173`）在允许列表里，其他网页、浏览器扩展直接调线上 MCP 会 403，
这是预期行为，不是故障。

**连不上地址**——网络问题。
- 先确认用正式域名 `https://mcp.zhaoruixi.com/mcp`：workers.dev 默认地址在大陆访问
  不通（部署会话实测复证），不要用它接入；
- 代理/防火墙拦截也会表现为连不上，换网络再试。

**429**——触发了限流：60 次/分钟/令牌。稍等再试；高频自动化调用请放慢节奏。

**Claude Code 里显示待批准（Pending approval）**——你用的是 project 作用域：`.mcp.json`
里的服务器首次使用前须交互式运行一次 `claude` 按提示批准（详见三·2）；不想走批准，
改用 local/user 作用域，或自动化场景用三·3 的会话级加载。

**怀疑令牌泄露了怎么办**——立刻找签发人**作废并重签**：
1. 告知签发人你的 label；
2. 签发人按 label 作废（UPDATE … SET revoked_at = now()，立即生效，不影响别人）；
3. 签发人重签发一个新令牌，你更新客户端配置；
4. 排查泄漏源（截图、聊天记录、被跟踪的文件、`claude mcp get` 输出等）。
服务端只存哈希，作废只改一行数据；泄漏的旧令牌作废后即失效。

**想撤掉怎么办**——
- Claude Code：`claude mcp remove kb`；
- 其他工具：删掉对应配置文件里的条目（Cursor/Windsurf/Gemini CLI/OpenCode）或删除
  连接器（Claude 桌面应用）；
- 撤掉客户端配置不影响服务端；调用日志仍按 30 天的保留期存在服务端（依据 `docs/02` 16.8）。整服务下线与卸载见 `docs/03` 第 13.6 节。

**工具返回「未匹配到知识库」**——不是安装问题：目前线上还没有文档数据（见第五节）。
先调 `list_knowledge_bases` 确认库在；等主应用入库文档、补上知识库描述后检索才有结果。

## 七、本地开发、测试、部署与维护

使用者到这里就够了；以下是维护者的入口，本文不重复仓库里已有的操作文档：

| 主题 | 去哪看 |
| --- | --- |
| MCP 本地开发与测试（连本地测试库 kb-dev-v2，绝不连 Neon） | 仓库根 `README.md` 第十节（“MCP 的本地开发和测试”与“MCP 本地测试”两小节） |
| 部署、线上验收（13.5）、卸载（13.6）、部署当天清单（13.8） | `docs/03-部署方案-Cloudflare.md` 第 13 章 |
| 设计依据（协议 16.3、工具 16.4、令牌 16.5、数据库连接 16.6、运行日志 16.8、管理页 16.12） | `docs/02-技术方案.md` 第 16 章 |
| 令牌签发与作废（签发人） | `docs/03` 13.3（SQL 命令与存放口径） |
| 开发进度与验收证据 | `docs/04-开发进度.md` |

令牌签发命令（本地测试库）：`node scripts/issue-local-token.mjs --label <标签> --db <库名>`
（在 `mcp/` 目录下执行；只对本地测试库，明文只显示一次）。

## 八、文档信息

| 项 | 值 |
| --- | --- |
| 文档版本 | v1.0（2026-12-08） |
| 适用服务 | Worker `kb-mcp`（线上地址 `https://mcp.zhaoruixi.com/mcp`；配置见 `mcp/wrangler.jsonc`） |
| 工具名与参数依据 | `docs/02` 16.4；实现见 `mcp/src/tools.ts` |
| 核实说明 | 第四节的每个工具小节都标注了核实情况、官方文档出处与查阅日期 |

**各工具官方文档核实清单**（均在 2026-12-08 查阅）：

| 工具 | 出处（均在 2026-12-08 查阅） | 结论 |
| --- | --- | --- |
| Claude Code | code.claude.com/docs/en/mcp.md | 已按官方文档核实 |
| Codex | developers.openai.com/codex/mcp/ | 已按官方文档核实 |
| Claude Desktop | claude.com/docs/connectors/custom/remote-mcp | 已按官方文档核实 |
| Cursor | cursor.com/docs/context/mcp | 已按官方文档核实 |
| Windsurf | docs.windsurf.com/windsurf/cascade/mcp | 已按官方文档核实 |
| Gemini CLI | google-gemini/gemini-cli 仓库 docs/tools/mcp-server.md 与 docs/cli/settings.md | 已按官方文档核实 |
| OpenCode | opencode.ai/docs/mcp-servers/ | 已按官方文档核实 |

> 核实方式：逐个打开对应官方文档页，确认配置文件位置、远程服务器字段（`url`/`httpUrl`/
> `bearer_token_env_var` 等）与请求头写法和本文一致后落笔；七个工具全部核实通过
> （Claude Code 在第三节，其余六个在第四节），无「未能核实」条目。Cursor 文档站近期
> 改版，页面经 cursor.com/docs/context/mcp 可达。
