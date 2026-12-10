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
