# PKB-172 隔离验收矩阵

最新结论见文末第三阶段记录。前两阶段的命令与缺口保留作历史记录，复跑请使用[本地隔离验收指南](PKB-172-local-acceptance.md)。仅合成数据、独立 Testcontainers 和临时存储、假向量及编译器。禁止共享库、线上对象服务和真实模型。每项新建甲乙库，甲上传 配置.md（A 含 OLD-2048）、B，准备同名 A1 含 NEW-8192，发布引用 A+B 的页并准备保护页和待审稿。记录响应、文档/块/对象/任务计数、实际来源元组、模型调用及审计。每项先重置夹具，双端指桌面和窄屏。无实现的步骤记未测。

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

## 2026-12-20 第二阶段 · 从 5808d42 续作

**当前结论为定向回归通过，尚未达到全量放行条件。** 本节取代上一阶段的续作点。D1–D4 仍是保守假设。main 复核为 77efc17，所有提交只在 brant 分支。

|提交|实现边界|
|---|---|
|dbb4b33、401ea45|普通上传逐文件请求键、同库 Wiki 页数、单删及强删库预览、目标库绑定的移库确认。预览后依赖变化拒绝。移库限 READY 且无修订操作、任务、关联或目标冲突的初版，重建块 ID，保留原向量。|
|3699d4b|V22 回填、原件和旧块归档、候选租约、同步处理、原子发布、历史恢复、Wiki 唯一证据映射、RAG 和 MCP 当前库与代过滤、历史聊天引用状态。|
|dce8c42|V23 按块比较、人工选择主件、服务端重读双侧原件逐字节校验、可逆归并及事件记录。拒绝归并有引用或任务的从件，不执行异内容归并。|
|d9fc7ab|V24 模型与处理配置签名、复用块计数。仅同文档当前代、同库、同扩展名、相同章节和正文、签名匹配时复用。|
|b49576f|按库停写保留历史读取，浏览器对比与回收。|

### 复现命令

仓库根目录 PowerShell，需本地 Docker、已安装依赖及 Playwright Chromium。浏览器测试由 JUnit 创建独立 pgvector Testcontainer、mock 后端与 Vite，结束后关停。未使用业务数据库、真实模型或远程存储。

~~~powershell
if (Get-NetTCPConnection -State Listen -LocalPort 8087,5179 -ErrorAction SilentlyContinue) { throw '测试端口占用' }
Push-Location backend
mvn.cmd -o checkstyle:check
mvn.cmd -o "-Dtest.migration.port=8087" "-Dpkb.browser=true" "-Dtest=DocumentApiIntegrationTest,CategoryApiIntegrationTest,ChatMultiCategoryIntegrationTest,MemoImageApiIntegrationTest,MemoLifecycleRetrievalIntegrationTest,MemoFactCrossDocumentBoundaryIntegrationTest,WikiLifecycleIntegrationTest,ChatCitationResponseTest,ChatApiIntegrationTest,RetrievalSnapshotIntegrationTest,ProcessingRaceIntegrationTest,EmbeddingFailureIntegrationTest,IngestionWorkerTest,FlywayBaselineMigrationTest,UploadBrowserIntegrationTest" test
Pop-Location
Push-Location frontend
pnpm.cmd typecheck
$files = git diff --name-only 5808d42 --relative -- src e2e
pnpm.cmd exec eslint @files
pnpm.cmd exec vitest run src/features/chat/components/CitationPanel.test.tsx src/features/document src/features/category src/pages/KbPage.test.tsx src/pages/DocumentsPage.test.tsx --maxWorkers=2
Pop-Location
Push-Location mcp
pnpm.cmd typecheck
pnpm.cmd exec vitest run test/unit --maxWorkers=2
Pop-Location
~~~

后端 122/122，含 Chromium 桌面 1440×844 与触控模拟 390×844。两种视口均完成重复上传、冲突独立保留、单删、移库、详情换版、对比、恢复及强删库。前端 89/89，MCP 单元 81/81，Checkstyle、前端改动文件 ESLint、两端类型检查通过。早期组合运行 121 项有两项因浏览器上下文持有 8087 失败，改为测试结束即关闭后复跑通过。前端旧删除 mock、Wiki 合成夹具约束、静态检查问题均已修复。MCP 离线安装曾因未批准依赖构建脚本返回失败，现有离线包可运行类型检查及单测，未启用构建脚本。未执行默认连接共享库的 MCP 契约套件。

### 对应矩阵的实际证据

|编号|结论及限制|
|---|---|
|T01–05|并发同 ID、普通和独立键重放、改参拒绝、跨库、同摘要改名、五项混合原序及逐项确认通过。未直接计数首次模型调用。详情可显式更新，冲突列表通过原件链接进入详情。|
|T06–07|加密 PDF 失败保旧，双基线竞争一成功一冲突，过期任务转 FAILED 通过。候选向量错误、数据库提交异常及对象故障尚未逐个注入。|
|T08|workerSqlAndBackendTopOneAgreeAfterSwitch 在同一容器执行仓库 MCP 原 SQL 和 Java 检索，Top-1 指向同一新块，旧块与向量直读为空。未测完整 Worker、真实模型端到端或所有导出组合。|
|T09–11|旧引句映射留痕、重复块隔离、旧审稿拒绝、回滚不复活、保护页与 Wiki 计数通过。混合来源整套人工修复流程未测。|
|T12–13|当前、历史、解绑后引用与回答隐藏、陈旧确认拒绝、移库后旧块不可复用已覆盖。未实测流中撤权、缓存竞态和异步编译故障。|
|T14|非空 V21 数据含 7 代及 FAILED、PROCESSING，迁移两次计数保持。V1→V2→恢复 V3、灰度写入拒绝且可读、显式相同副本归并与解除通过。|
|T15|模拟超时认领与延迟清理，孤儿被删、在用文件保留。未测真实断电、远程 PUT、对象删失败及多实例混部。|
|T16|模拟模型三次更新验证兼容块复用、签名不符零复用、首块向量及 Top-1 正文一致。未测大样本召回、生产成本和延迟。|

### 开关与续作

修订写入默认关闭。隔离测试显式启用 app.revisions.enabled，app.revisions.categories 可限制允许写入的库 UUID 列表，空列表在启用时表示所有库。界面由 VITE_FILE_REVISIONS 控制。停写仍可按文档和库读取历史。app.revisions.vector-version 默认空，保持复用关闭，测试使用 mock-v1。对外开放前必须先保证所有消费者支持 V24，包括 MCP 查询的 alias_of。

仍需按库访问主体与可信身份接入复核。现系统没有独立用户 ACL，普通幂等记录按库和请求键，聊天再按会话绑定复核，不能作为多租户权限证明。候选在请求中同步解析，暂存块在内存，超时后标失败并以新操作重试，未实现持久派发及主动放弃。硬删除撤销读路径，历史对象按队列延迟清理，聊天原始行保留，未完成物理脱敏审计。下一步优先补多实例故障注入、流中撤权和旧客户端混部隔离，再开展全量回归、真机、容量与成本演练。禁止在业务数据上试删或自动归并。

## 2026-12-20 第三阶段 · V25 持久派发与故障演练

**结论为本地验证，保持默认关，未放行。** 起点 9721407。13dfe8f 增加派发、取消、租约隔离、软停写、硬删脱敏、跨模块集成和测试容器入口。771ab93 增加流中撤权信号、前端缓存清理、清理任务抢占、重试上限、浏览器取消、向量对照及 Worker 协议。9396f9e 增加并发首次上传副作用计数和空白候选断言。复跑命令和存储边界见[本地隔离验收指南](PKB-172-local-acceptance.md)。

|编号|结论与证据|未覆盖或限制|
|---|---|---|
|T01|通过。RevisionRecoveryIntegrationTest 的两个并发无键请求加一次重放返回同 ID，单块夹具只调用一次 store 和一次 embed。双视口重复均返回原件。|没有测大型多批次模型费用。|
|T02|通过。显式更新与同内容改名检查通过，双端提交已落盘的延期候选后取消，仍为 V1，再更新 V2、对比并恢复到 V3。|提交后取消会保留操作和清理记录，取消确认框前不提交。|
|T03|通过。普通与独立请求重放、改参拒绝、保留两份资料及显式归并再解除。|限同库且从件无受保护依赖。|
|T04|部分。改名同内容、跨库和不带新参数的首次重传均通过。|未启动旧客户端二进制和旧服务集群混跑。|
|T05|通过。DocumentApiIntegrationTest.mixedBatchPreservesOrderAndDoesNotDuplicateWork 校验逐项结果、次序和文档总数。|未对每个批次模拟网络中断。|
|T06|通过所列本地注入。空白、加密 PDF、候选对象丢失、向量错维与 NaN、写入历史表触发约束异常均保旧，随后可换键重试。|未模拟数据库主机崩溃或远端提交确认丢失。|
|T07|通过。双基线竞争、租约到期后两个服务实例抢占、旧写者迟到、取消后迟到。发布一次，旧令牌既不能发布也不能把成功改为失败。|抢占者是同 JVM 两个 Spring 实例，另有独立 JVM 被终止。|
|T08|部分。两侧真实 SQL 的 Top-1 及 Worker 的 initialize、initialized、tools/list、tools/call、更新前后、别名过滤、Wiki 索引及撤销令牌 401 通过。|Worker 在 Node 运行，替代 Cloudflare 适配层和远程嵌入。未实测线上 Hyperdrive、真实生成与所有导出路径。|
|T09|通过现有夹具。唯一完整块迁移、旧块留痕和旧审核失效。|未穷举格式转换和 Unicode 位置边界。|
|T10|部分。上下文改变、重复和旧证据拒绝通过。|章节移动和删句未逐项跑浏览器。|
|T11|通过后端混合页。mixedPageRequiresFreshEvidenceAndManualApproval 用文件和网页双来源，旧页下线，旧证据拒绝，保留网页证据，人工换证审批后才重现，旧版仍 STALE。|未完成保护页和混合修复组合的浏览器录制。|
|T12|部分。历史回答按块定位旧版，解绑后隐藏，硬删后直接查询助手和引文正文为空。|异步编译故障同会话跨更新的完整交错未测。|
|T13|部分。首片后解绑，第二片被拦，数据库无部分正文，SSE 返回 FILE_SOURCE_REVOKED，前端清理回答并丢弃迟到片段。删除时清理缓存并拦截迟到块。旧确认、无确认及移库保护通过。|单用户会话绑定范围。不能撤回已送达内容，未实测跨设备缓存及反向代理注销。|
|T14|通过本地升级与暂停。Java 迁移按连续版本加载，V21 含非首代和失败行，MCP 从非空 V21 到 V24 插入旧活动任务后到 V25，升级保留且不伪造对象就绪。停写时不认领，读历史不受影响，恢复后重放同键不多发。|旧回退演练只适用于无修订业务的专用夹具。未做真实备份还原。|
|T15|部分。子 JVM 在候选 PUT 确认后强制终止，推进租约并抢占恢复。存储接口模拟写成后超时、首次删失败后再成功，缺件三次认领后失败，原件不误删。|没有真实断电、远程 S3/R2 故障或旧服务混部。队列持久化原件与租约，中间块在内存中重算。|
|T16|部分。同一目标字节冷暖两次，逐块比较序号、标题路径、正文、模型及全量向量，冷算输入数等于块数且高于复用。管线标识不符零复用，合成查询 Top-1 一致。|未逐项扰动所有切块设置，未测线上成本、吞吐、延迟或大样本召回。|

### 回归与处置

首轮后端 677 项有 2 个断言失败和 2 个错误。按模块依赖方向拆分确认与删库，在同一事务内执行。跨模块测试移到 system。Java MCP 夹具从硬编码到 V17 改为按数字连续应用全部脚本。备忘回退测试显式处理新增依赖并执行延迟约束检查。备忘发布和删库预览统一先取库级锁，复测未再出现死锁。后续新增撤权事件时，错误码表全量核验指出漏列，补上 403 映射并保留原有穷举断言。启动配置两项受 DB 环境变量影响，在全新子进程移除干扰后 8 项全部执行。

前端 Vitest 79 文件 629 项全过，TypeScript、ESLint 和 Vite isolated 构建通过。MCP Vitest 16 文件 98 项全过，TypeScript、ESLint 通过。Maven Checkstyle 通过。Playwright Chromium 无头桌面 1440×844 与触屏仿真 390×844 通过，分别有浏览器完成标记。真机未测。MCP 与浏览器分别通过一个 JUnit 包装入口运行，统计不能与后端直接相加。

最终 9396f9e 后端全量 689 项，688 通过、0 失败、0 错误、1 跳过。唯一跳过为 TimeParseRealModelTest，按隔离要求未启用外部服务。RevisionRecoveryIntegrationTest 12 项全部执行。结束时 8087、5179、18099 无监听，Docker 仅余原有 kb-dev-v2 和 kb-postgres。未连接业务库，未推送、合并或部署。
