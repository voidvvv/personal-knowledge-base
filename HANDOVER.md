# 交接：手机备忘 · 里程碑三 · 第二批

分支 `voidvvv/alice-m3-memo`（基于 v3-dev @ 9d36550）。第二批交付后从最后一个提交接着做（提交号见本文件末尾，以仓库为准）。

## 已做完（第二批范围）

1. **入库接入（17.5.1/17.5.3/17.13.1）**：`document/domain/MemoContentReader` SPI
   （按文档编号返回合成文字，Optional.empty = 备忘行缺失按失败处理），
   memo 模块 `MemoContentReaderBridge`（JdbcClient 直查 kb_memo.content）实现；
   `IngestionWorker`/`DocumentProcessingService`：认领改 `DocumentRepository.Claim`
   （RETURNING attempts+ingest_revision），写前核对从两项变三项（+ingest_revision），
   markFailed/markReady/心跳都带代号；正文读取按来源分派（UPLOAD 文件解析 / WEB 网页块 / MEMO 走 SPI），
   合成文字为空→不写切片、直接 READY、切片数 0（17.5.1 末尾例外）；
   `updateWebContentForReprocess` 加 `ingest_revision+1`；巡检间隔默认 900000ms（20.8/D94）。
2. **检索（17.6.1–17.6.5）**：`searchRelevant(RetrievalQuery)` 一条 SQL 完成过滤/阈值/限额/排序
   （内层 LEFT JOIN kb_memo 有效性谓词 + 时间范围左闭右开 + scope/kept CTE + memo_rank 限额；
   并列 similarity DESC, recorded_at DESC, id ASC；可空参数显式 `CAST(... AS timestamptz)`，
   timestamptz 列读回经 `getTimestamp().toInstant()`——pg 驱动不支持 getObject(Instant.class)）。
   RelevantChunk/RetrievedChunk 带 sourceType/recordedAt；去重排序加记录时间降序（17.6.5）；
   “现在”在 ChatOrchestrationService 一次请求取一次传入。
   `RAG_MEMO_MIN_SIMILARITY=0.5`、`RAG_MEMO_MAX_IN_CONTEXT=0`（0 或 >topK → SQL 传 null）在 RagProperties 紧凑构造器校验。
   相似切片 `GET /api/v1/chunks/{id}/similar?includeInvalid=`（默认带有效性条件；
   true 时每项带 memoStatus/memoValidFrom/memoValidUntil/memoSupersededBy，17.10 第 2 行）。
3. **时间解析（17.6.6）**：`chat/application/TimeParseService`——词表子串命中才调模型
   （与改写同法，历史同样截断 400 字/条，问题包 `<current_question>` 并剥伪结束标签）；
   输出三型 JSON 四项校验，任何不过 → 当作 none + warn 日志；模型失败不筛选不重试。
   换算：point 日期取当天 23:59:59、range from 取 00:00、to 取次日 00:00（左闭右开），
   下限 2000-01-01 北京时间为常量。
   “现在”共用请求级 now（第三批拼提示词时也用它，PromptAssembler 尚未动）。
   `RAG_TIME_PARSE_ENABLED=true`、`RAG_TIME_KEYWORDS`（13 词默认）。
   sources 事件多带 timeFilter（type/at/from/to，无时间意图时整个字段不出现）与每项 sourceType/recordedAt（老前端不坏）。
4. **引用快照**：INSERT/SELECT/mapRow 加 source_type/recorded_at（写入侧）；读取侧和界面归第三批。
5. **统计口径（17.10 第 8/9 行）**：categories 列表 SQL 文档数/完成数排除 MEMO、另加 memo_count；
   CategoryUsage 加 memoCount，删除确认文案“X 个文档、Y 条备忘、Z 个会话”，isNotEmpty 含备忘。
   只加字段不改不删；CategoryResponse 加 memoCount。
6. **测试**：入库管线（READY/切片数/空文字例外/旧任务晚到被拒/网页重处理代号+1）、
   updatedAt 五操作递增（项目经理 2026-12-10 决定）、检索 11 用例（保存可检索、增删改、
   过期/未生效/被取代、下周交接、并列按记录时间、限额三组合、时间解析计数与失败回退、
   时间范围按记录/入库时间、sources+快照新列、60 条无效备忘候选充足性）、
   相似切片 includeInvalid 两种取值、统计口径两用例、时间解析单元 9 用例、限额换算单元断言。
   现有用例结果不变（改 4 个：条件写入测试加代号维度、文档接口备忘全文改断言 200+内容、
   RagProperties/IngestProperties 构造器加参、properties 校验用例加参）。

## 踩过的坑（第二批新踩的）

- **可空 timestamptz 参数必须显式 CAST**：`CAST(:rangeFrom AS timestamptz) IS NULL OR ...`，
  否则 pg 报 could not determine data type；可空 integer（memoMax）同理（CAST AS integer）。
- **pg 驱动不支持 `getObject(col, Instant.class)`**（timestamptz），一律 `getTimestamp().toInstant()`。
- **测试数据必须带夹具关键词**：ChatTestFixtures 受控向量网关对不含关键词的文本返回零向量，
  入库校验把零向量当响应异常 → 备忘直接 FAILED。备忘正文与检索问题都要含 入职/体检/报销/繁星斗数 之一。
- **createMemo 不传 categoryId 进预置库**，检索按会话绑定的库查——集成测试必须显式传 categoryId。
- **生成乱码防护**：小步写、写完读回核对；占位符垃圾（*-placeholder）泄漏进载荷时，文件可能已被污染，改前先读。
- **Jackson 3 NullNode.asString(默认值) 不回退默认值**（返回字符串 "null"）：读可空字段先判 isNull()/isMissingNode()。
- /similar **排除自身切片**：断言“有效备忘带 VALID”要用第三条备忘，不能用检索的源切片。
- 网页重处理、备忘修改都要 ingest_revision+1；巡检/自动重试/手动重试不动代号（17.5.3）。
- 契约测试的迁移清单（McpContractSnapshotTest）已含 V7/V8；检索签名变了但夹具无备忘、快照不变。

## 还剩什么（给第三批）

- **MCP 一侧的检索改动（18 章/D46）**：同一约定表落地到 mcp/ 的 TS 检索（有效性谓词、并列排序、
  备忘阈值、备忘限额）；契约夹具与问题集按 17.6.7 加（第四库、9 条备忘、s7–s15、场景参数），
  Java 侧契约测试传新参数（searchRelevant 已改 RetrievalQuery 形状，照 16.9 传参）。
- **契约测试迁移清单**：V7/V8 已在清单里；新夹具要更新 fixtures JSON 与两测快照。
- **提示词（17.7）**：PromptAssembler 四处改动（来源行带类型与时间、当前时间行、矛盾规则、不可信范围）——
  “现在”用请求级 now（ChatOrchestrationService 已传入 RetrievalResult.now，暂未接线到 PromptAssembler）。
  现有对话用例要全部重跑（17.13.1）。
- **引用读取侧与界面**：ChatCitationResponse 加 sourceType/recordedAt、消息查询服务与引用面板
  （备忘徽标、按时间筛选提示、时间显示）——17.6.6 末尾“让老板看得出按时间筛过”。
- **前端**：备忘页面与统计数显示（memoCount、删除确认文案）、对话页手机适配（FR-N8）、PWA/窄屏外壳。
- **端到端**：17.12.2 第 14/15 条浏览器用例；导航 6 项断言更新（17.13.1 末行）。
- **MCP 部署/授权**：18.7 读授权（kb_memo）、18.6 Hyperdrive（上线搁置项）。
- 遗留的小事：McpContractSnapshotTest 的快照含 6 个原有场景，第三批加场景后要重比；ArchUnit 规则
  尚未把 memo 模块纳入跨模块依赖白名单（现状：规则只覆盖 category/document/webingest/chat）。

## 跑测试的确切命令

```
cd backend && ./mvnw verify        # 全部单元+集成+Checkstyle+ArchUnit+JaCoCo
```

单跑本批用例：
```
./mvnw test -Dtest="Memo*"
./mvnw test -Dtest="MemoRetrievalIntegrationTest"       # 检索 11 用例
./mvnw test -Dtest="TimeParseServiceTest"               # 时间解析单元
./mvnw test -Dtest="MemoSimilarApiIntegrationTest,CategoryMemoStatsIntegrationTest"
```
集成测试用 Testcontainers（需 Docker Desktop 在跑），不依赖 kb-dev-v2，也不连 Neon。
本批交付时门禁全绿（提交号与结果见 outbox 报告）。# 交接（续）：alice-m3-mcp 工作树（MCP 一侧的检索改动与契约夹具，2026-12-10）

分支 voidvvv/alice-m3-mcp（基于 voidvvv/alice-m3-memo tip 59bd38e）。
本树提交：419cbaa（检索 SQL+配置）、30dcad9（夹具+契约测试+快照）、f1533a3（交接）。
门禁：typecheck / eslint / vitest 33 用例全绿（含连 kb-dev-v2 的契约测试）。

## 给 Java 侧比对快照要用的约定

1. 快照文件 `mcp/test/fixtures/contract-snapshot.json`：s1–s6 保持原样未动，s7–s16 为 TS 侧产出，
   格式 {id, categoryIds, chunks}；s7–s16 的切片行多两个字段：
   - sourceType：'UPLOAD' 或 'MEMO'（SQL d.source_type 原值）
   - recordedAt：文档入库时间，TS 侧用 JS Date.toISOString()（恒带毫秒 .000Z）；
     Java 侧请对齐成毫秒三位的世界时 ISO 格式（Instant.toString 会省略整秒的 .000）。
2. 相似度口径不变：四舍五入到 6 位小数。
3. 场景五参数（fixture scenarios 可选字段，两侧同读一份夹具）：
   memoMinSimilarity / memoMaxInContext / asOf / rangeFrom / rangeUntil；
   缺省口径：文档阈值 0.5、备忘阈值 0.5、限额不限、asOf=夹具顶层 defaultAsOf（2026-12-10T00:00:00Z）、
   无时间范围。defaultAsOf 是 17.6.7「不依赖跑测试那天的时钟」的落点，Java 侧须同样实现。

## 夹具向量方向表（合成向量，1024 维稀疏坐标）

| 方向 | 维度 | 用途 |
| --- | --- | --- |
| e0/e1/e2 | 0/1/2 | 原有三库与文档切片 |
| e5（dim5） | 5 | 备忘联系人方向：M1/M2/M3/M4/M7、问题 q7、库4描述向量 |
| e4（dim4） | 4 | 备忘并列对 M5/M6、问题 q8 |
| q9 混合 | 0 与 5 | [0.6, 0, 0, 0, 0, 0.8]：s11/s12/s15/s16 用 |
| q10 | 0 与 1 | 同 q5 方向：s13 用（M8 相似度恰 0.55，场景阈值 0.56 压它一头） |
| M8 | 0,1,2 | 0.55·q5̂ + 0.835·e2，对 q10 恰 0.55（默认 0.5 之上、0.56 之下） |
| M9 | 0,5 | [0.9165, 0, 0, 0, 0, 0.4]，对 q7 只 0.4（不进 s7/s8/s9/s14），对 q9 0.87 |

## 时间线（夹具写死，UTC）

- 文档 6 篇入库时间统一 2026-06-15T00:00:00Z（同事务同值，s1–s6 并列仍按切片 id 升序，快照不变）。
- M9 2026-01-10、M4 2026-02-01、M2 2026-03-01（validUntil 2026-06-01）、
  M5 2026-09-01、M8 2026-09-15、M6 2026-10-01、M1 2026-12-01、M7 2026-11-20、
  M3 2026-11-15（validFrom 2026-12-20）。
- M4 被 M1 取代：supersededAt=2026-12-05T00:00:00Z。
- 时间点 T1=2026-11-01（s8：M4 有效、M1 未记录）、T2=2026-05-01（s9：M2 有效）。

## 各场景实际结果（已在测试断言，快照里有完整行）

s7=[M1]；s8=[M4]；s9=[M2,M4]；s10=[M6,M5]；s11=[M9,1201,1203]；s12=[M9,M1]；
s13=[1201,1203,M9,1202]；s14=[M1]（M7 跨库去重，留记录时间新的 M1）；s15=[M1]；s16=[M9,M1,1201,1203]。

## 剩余项

1. Java 侧产出 16 场景快照与 TS 侧逐条比对（另一同事，里程碑三合入前完成）。
2. 真实密钥的向量冒烟（18.2 末尾）：本批密钥不可用（详见 outbox 报告「没做完」），只做到
   HTTP 链路 list_knowledge_bases 正常、检索工具到向量化一步优雅报错 + 直接 SQL 层冒烟
   （kb-dev-v2 上真实迁移 V1–V8 + MEMO 行 + kb_memo 行 + 范围三查全过）。
3. 里程碑五的工具层改动未动：出参仍原 8 字段（toToolChunks 剥离 sourceType/recordedAt）。
