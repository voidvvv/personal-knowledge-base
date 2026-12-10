# 交接：alice-m3-mcp（MCP 一侧的检索改动与契约夹具）

分支 voidvvv/alice-m3-mcp（基于 voidvvv/alice-m3-memo tip 59bd38e）。
提交：419cbaa（检索 SQL+配置）、30dcad9（夹具+契约测试+快照）。
门禁：typecheck / eslint / vitest 33 用例全绿（含连 kb-dev-v2 的契约测试）。

## 给第二批（Java 侧）比对快照要用的约定

1. 快照文件 `mcp/test/fixtures/contract-snapshot.json`：s1–s6 保持原样未动，s7–s16 为 TS 侧产出，
   格式 {id, categoryIds, chunks}；s7–s16 的切片行多两个字段：
   - sourceType：'UPLOAD' 或 'MEMO'（SQL d.source_type 原值）
   - recordedAt：文档入库时间，TS 侧用 JS Date.toISOString() 序列化（恒带毫秒 .000Z）。
     Java 侧请用等价的世界时 ISO 格式（如 DateTimeFormatter.ISO_INSTANT，
     注意 Instant.toString 会省略整秒的 .000，需对齐成毫秒三位）。
2. 相似度口径不变：四舍五入到 6 位小数。
3. 场景五参数（fixture scenarios 的可选字段，两侧同读一份夹具）：
   memoMinSimilarity / memoMaxInContext / asOf / rangeFrom / rangeUntil；
   都不传时的口径：文档阈值 0.5、备忘阈值 0.5、限额不限、asOf=夹具顶层 defaultAsOf（2026-12-10T00:00:00Z）、
   无时间范围。defaultAsOf 是 17.6.7「不依赖跑测试那天的时钟」的落点，Java 侧须同样实现。

## 夹具向量方向表（合成向量，1024 维稀疏坐标）

| 方向 | 维度 | 用途 |
| --- | --- | --- |
| e0/e1/e2 | 0/1/2 | 原有三库与文档切片 |
| e5（dim5） | 5 | 备忘联系人方向：M1/M2/M3/M4/M7、问题 q7、库4描述向量 |
| e4（dim4） | 4 | 备忘并列对 M5/M6、问题 q8 |
| q9 混合 | 0 与 5 | [0.6, 0, 0, 0, 0, 0.8]：s11/s12/s15/s16 用 |
| q10 | 0 与 1 | 同 q5 方向：s13 用（M8 相似度恰 0.55，场景阈值 0.56 压它一头） |
| M8 | 0,1,2 | 0.55·q5̂ + 0.835·e2，相似度对 q10 恰为 0.55（默认阈值 0.5 之上、0.56 之下） |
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

1. Java 侧产出自己的 16 场景快照与 TS 侧逐条比对（另一同事，随里程碑三合入前完成）。
2. 真实密钥的向量冒烟（18.2 末尾）：本批密钥不可用（见报告「没做完」），只做到 HTTP 链路
   list_knowledge_bases 正常、检索工具到向量化一步优雅报错 + 直接 SQL 层冒烟
   （kb-dev-v2 上真实迁移 V1–V8 + MEMO 文档行 + kb_memo 行 + 范围三查，全部通过）。
   有真密钥后照 13.7 起服务重跑两条检索即可。
3. 里程碑五的工具层改动（新工具/出参字段/includeMemos）未动，出参仍为原 8 字段
   （mcp-server.ts 的 toToolChunks 明确剥离 sourceType/recordedAt）。
