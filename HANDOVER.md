# 交接：手机备忘 · 里程碑三 · 第四批（前端界面 + 端到端 + 冒烟）

分支 voidvvv/alice-m3-memo（基于 v3-dev @ 9d36550）。本批提交：a16eee0（前端显示批次）、5e90c7a（TimeParseService NPE 修复）、本批最后提交（e2e 用例 + 模型替身 + 本交接，提交号见仓库）。
详细报告：C:/Users/PC/.orca/bots/bot/outbox/alice-m3-4/report.md

## 已做完（第四批范围）

1. A 引用面板（FR-N6/17.6.6）：sources 事件解析 sourceType/recordedAt/timeFilter；引用卡片带文档/备忘徽标与时间（北京时间，Intl 固定 Asia/Shanghai，不随浏览器时区）；老引用两项为空按文档处理、不显示时间；面板上方「已按时间筛选」横幅；缩略图与点进备忘详情留给里程碑四。
2. B 统计口径三处（D33/17.10 第 8、9 行）：知识库表格加备忘数列、总览页备忘数单独成卡（共 5 张）、对话页左栏合计带备忘数；删除确认如实显示后端文案（后端 message 原样展示，补测试固化）。
3. C 真实浏览器 e2e（17.12.2 #14/#15）：e2e/memo-time.spec.ts 两用例全过。模型替身 frontend/e2e/tools/fake-chat-server.mjs（DeepSeek 协议本地假服务，12.5.4 的本地假服务做法），后端 DEEPSEEK_BASE_URL 指过去；向量化用真实智谱 embedding；后端进程带 RAG_MEMO_MIN_SIMILARITY=0.1（17.11 配置项：短问句与备忘的真实相似度不过默认 0.5 档，调低让时间维度断言不落在相似度运气上）。记录时间是文档行创建时间、接口给不出过去的日期，用 docker 手术写 kb_document.created_at（照 kb-description.spec 的做法）；上周/上个月的日期在测试里按北京时间现算。
4. D 冒烟（18.2 末尾）：MCP wrangler dev 8796 连 knowledge_base_m3b4（127.0.0.1:5433，DB_URI 置空）。检索一/二走 HTTP 工具（带备忘库/只选文档库），检索三（时间范围）在检索函数层直接调用（时间参数属里程碑五 D48/D50，本批不可经工具暴露）。三次都真实向量化 + 真实 pgvector，入参返回记录在报告。数据验完已删（冒烟库 force 删、m3b4-smoke 令牌行删、临时脚本删）。
5. e2e 期间发现并修复后端缺陷：TimeParseService.validate 对真实模型偶发的「无 type 字段 JSON」switch(null) NPE（5e90c7a，含 2 个新测试变体；回退语义本就安全，修的是校验分支与日志口径）。

## 还剩什么（给下一批：文档回填与收尾）

1. 文档回填：docs/ 的逐条清单在本批报告第四节 + 第三批报告 outbox/alice-m3-3a/report.md 第四节（未回填项照录）。
2. 里程碑四（备忘页面、PWA 外壳、拍照压缩、本地草稿）尚未开工，从本批最后提交接着做。
3. e2e/冒烟用过的库 knowledge_base_m3b4 留在 kb-dev-v2（localhost:5433），e2e 数据已自建自清，库里只剩 Flyway 表与预置库；下一批不需要可直接 DROP DATABASE knowledge_base_m3b4。
4. 重跑 e2e 的起法：先 node frontend/e2e/tools/fake-chat-server.mjs 18099，后端带 DB_* 覆写 kb-dev-v2（localhost:5433）+ DB_URI 置空 + DEEPSEEK_BASE_URL=http://127.0.0.1:18099 + RAG_MEMO_MIN_SIMILARITY=0.1 + RATE_LIMIT_* 放宽 + CORS_ALLOWED_ORIGINS 带上前端端口，再跑 KB_PROXY_TARGET/KB_E2E_API_ORIGIN/KB_E2E_FRONT_ORIGIN=前端端口 + KB_E2E_DB_NAME=knowledge_base_m3b4 pnpm e2e。真实密钥链路的既有用例（rag-boundary/core-flow）则不带 DEEPSEEK_BASE_URL 覆写。

## 踩过的坑（第四批新踩的）

- wrangler dev 重启时旧 workerd 可能逃过整树杀：先按端口杀 node 包装进程，再把 8796 上的所有 workerd 监听进程逐个 taskkill，确认端口空闲再重启；否则两个 workerd 打架、请求挂起。
- 直接调 TS 检索函数冒烟时：pg 裸客户端要包一层（query 返回 rows 数组才算 DbClient）；智谱 REST 向量化必须带 dimensions:1024（默认维度与库不一致会 SQL 失败）。
- 引用面板横幅的「至」端显示的是换算后的右开边界本身（如上周显示「11-30 至 12-08」），含 12-07 全天；需要更口语的显示口径时属界面微调，回填文档时可一并写明。
- 本机终端直接 curl 带中文 JSON 会因编码错位打不进替身分支，探针用 node fetch 发 UTF-8。

## 跑测试的确切命令

前端门禁（frontend/）：pnpm typecheck && pnpm lint && pnpm test && pnpm test:coverage && pnpm build
后端门禁（backend/）：./mvnw verify（Testcontainers 需 Docker）
MCP 门禁（mcp/）：pnpm exec tsc --noEmit && pnpm exec eslint src test --max-warnings=0 && pnpm exec vitest run
备忘时间 e2e：见上文第 4 点与报告第二节。