# PKB-172 隔离验收矩阵

全部初始未测。仅合成数据、独立 Testcontainers 和临时存储、假向量及编译器。禁止共享库、线上对象服务和真实模型。每项新建甲乙库，甲上传 配置.md（A 含 OLD-2048）、B，准备同名 A1 含 NEW-8192，发布引用 A+B 的页并准备保护页和待审稿。记录响应、文档/块/对象/任务计数、实际来源元组、模型调用及审计。每项先重置夹具，双端指桌面和窄屏。无实现的步骤记未测。

|编号与阶段|操作|通过依据|
|---|---|---|
|T01 A|双端重复 A、同时发两次首次上传，再重放|仅一条记录、一次存储及一轮向量化，返回同 ID|
|T02 B|传 A1，先取消，再明确更新，详情改名重传相同字节|取消零写，V2 同 ID，重传不增版|
|T03 A|同名异内容先跳过再独立，重放独立请求并改参复用键|跳过零写，独立双 READY，重放无新增，改参冲突|
|T04 A|甲改名传 A、乙传 A，甲造多匹配，旧客户端重传|甲提示无默认目标，乙直接新建，响应无跨库信息|
|T05 A|批传新件、读失败、同名冲突、重复、非法类型，再重试单项|五项原序，唯一新件仅一次入队|
|T06 B|暂停候选，注入对象缺失、空块、错维、NaN、发布事务异常，再重试|各失败后 V1 可读，重试一次成功|
|T07 B|屏障并发提交相同基线，租约到期重领后让旧任务完成|一次切换，迟到写入影响零行|
|T08 B|保留独立副本，切换后两标记分别查下载、块、双路 Top-1、问答、Wiki、导出、MCP|目标旧元组零命中，新元组可达，独立副本可命中|
|T09 B|同内容重建，核验唯一未变块引句|修订不变，代变，页可读且原证据可查|
|T10 B|分别改上下文、重复整块、移动章节、删引句|不自动重绑，整页退出，逐块可修复|
|T11 B|保护页、混合页失效后发布旧稿，再人工修复|拒旧稿，B 完整，人工新版本才可见|
|T12 B|阻断编译，换版中完成回答并重开历史，另测无版本旧引用|原文仍可读，引用历史或失效，不跳新版|
|T13 A/B|预览后增加引用再删、无确认删库、移库、流中撤权并重开缓存|旧确认和无确认拒绝，失权后无后续正文及引用|
|T14 B/P1|混合状态和非 1 代回填两遍，停写，维护恢复，P1 自助恢复及人工归并|计数一致，单当前，新修订有审计，旧页不复活|
|T15 B|模拟 PUT 后宕机、提交后未派发、删除失败、混合客户端|巡检恢复，历史无误删，旧端不绕行|
|T16 P2|固定查询集冷暖对比，逐个改变模型及预处理参数|参数不符零复用，兼容调用减少，召回不降|

在 backend 执行 mvn test，在 frontend 执行 pnpm test，在 mcp 按 package.json 执行单测和隔离契约测试。先核对测试环境与数据源。逐行保留断言证据，套件通过不替代手工故障验证。A、B 分别为 P0-A、P0-B，阶段适用项全过才放行，越权、误覆盖、失效召回及原件损失必须为零。

## 2026-12-20 首个可验证阶段 · P0-A 上传保护

文档 85d396e 先行，后端 f6074a1，Wiki 测试隔离 75d28c7，共享弹窗 058d46b。当前不放行。合成夹具、mock、Testcontainers pgvector:pg17、工作区 target/test-uploads，未使用业务库。以下命令在对应模块目录运行。迁移测试先确认 8087 无监听，首次执行沿用了仓库随机端口，随后已加入可指定端口并以 8087 复跑。Testcontainers 由框架管理动态映射。

~~~powershell
# backend
$env:APP_STORAGE_TYPE = "local"
mvn.cmd -o "-Dtest.migration.port=8087" "-Dtest=DocumentApiIntegrationTest,FlywayBaselineMigrationTest,IngestionWorkerTest,WikiLifecycleIntegrationTest,RetrievalSnapshotIntegrationTest" test
mvn.cmd -o "-Dtest=ProcessingRaceIntegrationTest,EmbeddingFailureIntegrationTest,WikiLifecycleIntegrationTest" test
# frontend
pnpm.cmd typecheck
pnpm.cmd exec eslint src/features/document/api.ts src/features/document/schemas.ts src/features/document/components/UploadModal.tsx src/features/document/components/UploadModal.test.tsx
pnpm.cmd exec vitest run src/features/document --maxWorkers=2
~~~

- 后端两组分别 27/27 和 6/6，去重 30 项。首次扩大回归 26 项中 WikiLifecycleIntegrationTest:65 手工领取为空，首次调度存在竞争窗口。测试显式延迟首轮自动领取，运行默认仍立即调度，保留真实队列、编译和审核断言，两轮重跑通过。未单独证明首次失败的唯一原因。
- 前端类型检查通过，ESLint 首次发现新增测试非空断言，改为实际控件检查后通过。文档组件与 API 共 19/19。未做浏览器、真机或完整回归。
- T01 部分通过。并发首次同 ID、重复返回 unchanged，通过代码分支排除重入队，未直接计数模型调用。T03 独立同名双 READY、重放、同键改参及过期集合拒绝通过，取消与断网真机未测。T04 同库异名同摘要、多匹配、跨库和同名异内容 API 通过。T05 五项原序和数据库计数通过，前端仅确认单项通过。其他条目均未完整验证，既有检索、Wiki、失败恢复回归不代表新版语义。
- 续作从 P0-A 删除影响预览开始。DocumentLifecycleService.delete、CategoryService.delete(force)、V20 移库触发器仍按旧逻辑运行，禁止拿存量数据试删。补齐库级影响确认、冲突页 Wiki 数、普通上传请求账本及主体范围、真实双端验证。现有独立副本键按库绑定，普通上传按内容判重，上传期间仍持库锁写对象，回滚清理仅尽力执行。然后才进入 P0-B 的修订表与候选、证据和读取屏障，最后推进 P1/P2。尚无版本更新按钮、历史恢复或存量自动处理。
