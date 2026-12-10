# 交接：手机备忘 · 里程碑三 · 第三批（后端部分）

分支 `voidvvv/alice-m3-memo`（基于 v3-dev @ 9d36550）。从最后一个提交接着做（提交号见仓库）。
详细结果见报告 `C:/Users/PC/.orca/bots/bot/outbox/alice-m3-3a/report.md`。

## 已做完（第三批范围）

1. 并回 MCP 分支（合并提交 4fa5684）。
2. 夹具三条确认（删 q10、s13 复用 q5 加 note、defaultAsOf 两侧读夹具）。
3. 日期型时间点规则（asOfDayStart，两侧一致，16 场景不变，3 个新集成用例）。
4. 两侧契约比对（B）：Java 契约测试扩为 16 场景，s7–s16 带来源类型与记录时间与 TS 快照逐条相同；
   记录时间快照口径＝恒带毫秒三位的 UTC ISO 字符串（Java 按 yyyy-MM-dd'T'HH:mm:ss.SSS'Z' 输出）。
5. 提示词（17.7）四处改动落地，PromptAssemblerTest 7 用例；对话用例全量重跑结果见报告。
6. 引用响应加 sourceType/recordedAt（17.2.4，老引用为 null）；ArchUnit 纳入 memo 模块（20.2）。

## 还剩什么（给下一批）

1. **C 真实向量接口冒烟（18.2 末尾，本批没做完）**。密钥变量名 `ZAI_API_KEY`（.env 的 ZHIPU_API_KEY 是空占位）。
   硬规矩：系统环境变量里有老板线上库（Neon）参数（DB_HOST/DB_NAME/DB_USER/DB_PASSWORD/DB_URI），
   起任何连库进程前必须在同一命令里显式覆盖为本地测试库 kb-dev-v2（localhost:5433，取值见 .env.dev.example），
   DB_URI 置空，起来后确认实际连的是 localhost:5433；绝不连 Neon。看脚本用读文件的办法，不执行试探。
   做法照《03》13.7/16.6：MCP 本地运行（空闲端口）连 kb-dev-v2，三次检索（带备忘库/只选文档库/带时间范围；
   库里没备忘先造几条、验完删掉），记下入参和返回。
2. 前端（备忘页面、统计数、引用面板展示、手机适配 FR-N8、PWA 外壳）。
3. 端到端（17.12.2 #14/#15 浏览器用例、导航 6 项断言）。
4. 文档回填（报告第四节清单，含日期型时间点规则回填 17.6.6 的原文）。

## 踩过的坑（第三批新踩的）

- TS SQL 位置参数按编号绑定：params 数组顺序必须与占位符 $1..$n 编号一致（asOfDayStart 是第 11 个）。
- Edit 工具长块编辑易出乱码（占位词泄漏、丢字、丢括号）：小步编辑、改完读回或立即编译核对。
- shell 双引号里的 $11 会被展开成 1——需要字面量时用单引号。
- 其余沿用第二批的坑（细节见第二批报告 outbox/alice-m3-2/report.md）。

## 跑测试的确切命令

```
cd backend && ./mvnw verify
cd mcp && pnpm exec tsc --noEmit && pnpm exec eslint src test --max-warnings=0 && pnpm exec vitest run
./mvnw test -Dtest="MemoRetrievalIntegrationTest"   # 14 用例（含日期型时间点 3 个新用例）
./mvnw test -Dtest="McpContractSnapshotTest"        # Java 侧 16 场景契约比对
```

集成测试用 Testcontainers（需 Docker），不依赖 kb-dev-v2，也不连 Neon；
mcp 契约测试连 kb-dev-v2（localhost:5433）自建夹具库，随测试创建与删除。
