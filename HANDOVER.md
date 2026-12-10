# 交接：手机备忘 · 里程碑三 · 第一批（数据表与接口）

分支 `voidvvv/alice-m3-memo`（基于 v3-dev @ 9d36550）。第一批交付后从最后一个提交 7404d7d 接着做。

## 已做完（第一批范围）

1. **迁移**：`V7__kb_memo.sql`（kb_memo 表+三约束+两索引、kb_document.ingest_revision、
   来源类型约束加 MEMO、预置"备忘"知识库固定编号 `9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e`）、
   `V8__chat_citation_source.sql`（chat_citation 加 source_type/recorded_at 两可空列）。
   V9（备忘图片表）没建，归后面批次。
2. **预置库启动巡检**：`memo/application/MemoPresetCategoryTask`（照 16.10 写法，
   ApplicationReady 后延迟单线程一次；`app.memo.preset-category-initial-delay-ms` 可配，
   集成测试调大到 1h）。行不在就按固定编号重建；名称被占用记 warning、应用照常启动。
3. **memo 模块**（20.2 的包结构）：domain（Memo/MemoView/MemoValidity/MemoKind/
   MemoOrganizeStatus/MemoTimeParser/MemoQuery/MemoSort/MemoRepository）、
   application（MemoService/MemoQueryService/MemoContentValidator/MemoTitle/
   MemoPresetCategoryTask）、api（MemoController + 4 个请求 DTO + MemoResponse）、
   infrastructure/persistence（JdbcClientMemoRepository + 两个 RowMapper）。
4. **九个接口**：POST/GET 列表/GET 详情/PUT/DELETE `/api/v1/memos`，
   PUT `/{id}/validity`、POST `/{id}/invalidate`、PUT/DELETE `/{id}/supersede`。
   整理建议两个接口、图片接口没做（归后面里程碑）。列表参数 `pendingSuggestion`
   已做：谓词查 organize_suggestions 里 state='PENDING' 的项，本批恒为空结果。
5. **时间模型（17.3）**：MemoTimeParser——带时区原样入库；只给日期按北京时间
   （生效 00:00 / 失效 23:59:59）；带时刻无时区 400。validity 不存库，
   MemoValidity.compute 按 SUPERSEDED→EXPIRED→NOT_STARTED→VALID 现算；
   列表筛选的 SQL 谓词与 Java 判定同一边界（valid_until<=now 过期、valid_from>now 未生效）。
6. **配置**：MEMO_MAX_CONTENT_CHARS（默认 4000，正整数校验在 MemoProperties 紧凑构造器，
   10.4 的做法）；yml 加 `app.memo.max-content-chars` 与
   `app.memo.preset-category-initial-delay-ms:60000`。
7. **修改事务（17.5.2 前三件事）**：条件更新文档行（置回待处理、清错误、重算标题、
   attempts 清零、ingest_revision+1、version+1）→ 删旧切片 → 写新正文；
   0 行命中 → 409 MEMO_VERSION_CONFLICT。17.5.3 的认领/写前核对归第二批。
8. **现有代码**：SourceType 加 MEMO；文档列表不带 sourceType 时排除 MEMO
   （JdbcDocumentRepository.FilterSql）；文档详情/全文/原始文件对备忘的行为已在测试锁定
   （详情 200、全文 404（未入库中间态）、原始文件 404）。契约测试迁移清单已加 V7、V8
   （McpContractSnapshotTest.applyMigrations）。

## 系统的中间状态（不要当缺陷绕）

保存/修改后备忘会走一次入库并被置为 FAILED（入库管线还不会从备忘表读正文，
第二批接 `MemoContentReader` SPI + IngestionWorker 三处改动，见 20.2）。
测试断言只看备忘对象字段，没有绕这个失败。

## 还剩什么（给第二批）

- 17.5.1 步骤 3 的正文读取分支 + 17.5.3 处理权核对（写切片前三项核对：状态、
  attempts、ingest_revision）；网页重新处理也加入库代号+1（17.13.1）。
- ChatRetrievalService/16.9 的检索改造（有效性谓词、备忘门槛/限额、时间解析）——归后面批次。
- 统计口径（17.10 第 8 行：文档数不含备忘、另加备忘数）——本批没动 categories 接口，
  归后面批次（17.4/17.10 是检索批次或验收批次的事，第二批同事和项目经理对一下归属）。
- 整理建议（17.8）、图片（17.9/V9/20.5 multipart）、MCP（第 18 章）、契约夹具（17.6.7）。

## 踩过的坑

- 测试对 kb_chunk 直插参数必须 `CAST(:embedding AS vector)`，否则驱动报类型错。
- chat_session 在 V5 后没有 category_id 列，绑定走 chat_session_category。
- 护栏块抛错后，autocommit 连接上的 aborted 事务要用 `st.execute("ROLLBACK")` 清理，
  `conn.rollback()` 在 autocommit 下是 no-op，脏连接会污染连接池。
- 大段中文文件生成易乱码：小步写、写完读回核对。

## 跑测试的确切命令

```
cd backend && ./mvnw verify        # 全部单元+集成+Checkstyle+ArchUnit+JaCoCo
```

单跑本批用例：`./mvnw test -Dtest="Memo*"`（MemoApiIntegrationTest /
MemoPersistenceIntegrationTest / MemoRollbackDrillIntegrationTest / 三个单元测试）。
集成测试用 Testcontainers（需 Docker 在跑），不依赖 kb-dev-v2，也不连 Neon。
回退演练在独立容器里做（MemoRollbackDrillIntegrationTest，按序两个用例），
不碰共享测试库。

---

# 交接（续）：alice-m3-mcp 工作树（MCP 一侧的检索改动与契约夹具，2026-12-10）

分支 voidvvv/alice-m3-mcp（基于 voidvvv/alice-m3-memo tip 59bd38e）。
本树提交：419cbaa（检索 SQL+配置）、30dcad9（夹具+契约测试+快照）、3605fb9（本节交接）。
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
  M5 2026-09-01、M8 2026-09-15、M6 2026-10-01、M1 2026-12-01、M7 2026-2026-11-20、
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
