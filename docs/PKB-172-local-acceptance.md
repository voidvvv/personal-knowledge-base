# PKB-172 本地隔离验收指南

适用 brant 分支，从 9721407 开始的增量。以[方案](PKB-172-v1.1.md)定义目标，以[验收矩阵](PKB-172-acceptance.md)最后一节判定证据。D1–D4 仍是保守假设。此处只验证合成数据，修订写入、前端入口和向量复用默认关闭。

## 一次性环境

在 brant 根目录新开的无凭据 PowerShell 进程中执行。需要 JDK 25、Maven 本地缓存、Node、pnpm、两个 JS 模块已安装的锁定依赖、Playwright Chromium、运行中的本机 Docker 和 pgvector/pgvector:pg17 缓存。不要加载业务环境配置，不要使用共享数据库、云模型、云对象存储、真实文件或日常浏览器配置。先核验 Docker 上下文在本机。应用端口仅使用 8087、5179、18099。Testcontainers 的数据库与资源回收器由框架动态映射。启动前遇到端口占用立即退出，不停止其他进程。

~~~powershell
$ErrorActionPreference = 'Stop'
function Assert-PkbTestPortsFree {
    if (Get-NetTCPConnection -State Listen -LocalPort 8087,5179,18099 -ErrorAction SilentlyContinue) {
        throw '测试端口已占用'
    }
}
function Assert-PkbTestPassed {
    if ($LASTEXITCODE -ne 0) { throw '校验失败，检查模块摘要' }
}
Assert-PkbTestPortsFree
$before = @(docker ps --format '{{.ID}}')
Assert-PkbTestPassed
Get-ChildItem Env:DB_* | ForEach-Object { [Environment]::SetEnvironmentVariable($_.Name,$null,'Process') }
$env:KB_REAL_MODEL_TIMEPARSE = '0'
$env:APP_STORAGE_TYPE = 'local'
$options = @('-o','-Dtest.http.port=18099','-Dtest.probe.port=5179','-Dtest.migration.port=8087',
    '-Dpkb.browser=true','-Dpkb.mcp=true')
Push-Location backend
try {
    mvn.cmd -o checkstyle:check
    Assert-PkbTestPassed
    mvn.cmd @options test | Select-String 'BUILD (SUCCESS|FAILURE)|Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$|Test Files|Tests  |PKB browser passed'
    Assert-PkbTestPassed
} finally { Pop-Location }
Push-Location frontend
try {
    pnpm.cmd typecheck
    Assert-PkbTestPassed
    pnpm.cmd exec eslint .
    Assert-PkbTestPassed
    pnpm.cmd exec vitest run --maxWorkers=2
    Assert-PkbTestPassed
    pnpm.cmd exec vite build --mode isolated --outDir ../backend/target/isolated-ui
    Assert-PkbTestPassed
} finally { Pop-Location }
Push-Location mcp
try {
    pnpm.cmd typecheck
    Assert-PkbTestPassed
    pnpm.cmd exec eslint src test scripts
    Assert-PkbTestPassed
} finally { Pop-Location }
Assert-PkbTestPortsFree
docker ps --format '{{.ID}}' | Where-Object { $_ -notin $before }
~~~

不要直接执行默认 MCP 契约命令。McpContainerTest 为全部 Vitest 测试启动专属 PostgreSQL，验证回环主机，只通过子进程环境传递连接串。每个契约用例创建和销毁独立夹具库。Worker 入口运行在 Node，Cloudflare 适配层由真实 SDK 的无状态 HTTP 传输替代，向量使用固定合成输入。无需在本地监听 Worker 端口。测试生成随机令牌，仅哈希入夹具库。

UploadBrowserIntegrationTest 启动回环应用和子进程内 Vite，使用无头 Chromium。每个视口从新库开始，验证重复、独立副本、单删、移库、队列取消、更新、差异、历史恢复和强制删库。测试把派发间隔拉长以便可重复取消。RevisionRecoveryIntegrationTest 在专属容器中起单独 JVM，确认对象就绪后按进程句柄强制终止并等待退出，再在数据库中推进到租约到期。仅查看 Surefire 摘要和浏览器通过标记，不转发原始环境、连接串、令牌或完整日志。若异常中断，要按本次创建的 PID 核实并清理子进程，再复核端口和容器差集。不能凭名称终止其他环境。

## 定位与复验

在同一全新隔离环境设置好上述 options 后，根目录执行以下命令。若与完整套件并行会争用固定端口，应串行运行。

~~~powershell
Assert-PkbTestPortsFree
Push-Location backend
try {
    mvn.cmd @options '-Dtest=RevisionRecoveryIntegrationTest,DocumentApiIntegrationTest,ChatAbortedIntegrationTest,WikiLifecycleIntegrationTest' test
    Assert-PkbTestPassed
    mvn.cmd @options '-Dtest=FlywayBaselineMigrationTest,McpContractSnapshotTest,McpContainerTest,UploadBrowserIntegrationTest' test
    Assert-PkbTestPassed
} finally { Pop-Location }
Assert-PkbTestPortsFree
~~~

## 预期与故障判定

1. 迁移按 V21 请求回执、V22 修订与证据、V23 别名、V24 向量来源、V25 派发和脱敏顺序执行。升级旧集群前必须停止旧写入与回收任务，升级后再换读端。V24 活动行的 payload_ready 默认为 false，绝不据文件名推断已完成 PUT。不能让旧回收器接管新队列。旧备忘回退用例只允许空修订业务的专用临时容器使用，不能作为降级步骤。
2. 默认同步修订保留原响应。带 deferred=true 时，落盘确认和到期时间同一条更新提交，返回 BUILDING。pending 查询只列当前文档与库的活动操作，按 operation 取消后重放返回 CANCELLED。候选状态采用 BUILDING 加 payload_ready、claims 和 lease，未另建暂存块表。崩溃后从候选原件重算，不能从中间块续算。同步失败保旧，新操作键重试。
3. 每 10 秒检查可接手任务。每次认领随机换令牌，租约 15 分钟，最多认领 3 次。未确认 PUT 到期、重试耗尽等由每分钟巡检处理。对象清理至少等待一小时，排除当前、历史、活动任务及备忘图片，跳过已锁行并提前设置重试时间。服务端配置限库，数据库 kb_revision_control.paused 用于紧急阻止新写、接手、归并及发布，保留读取和清理。它不停止普通首次上传。测试只在临时库内切换此位。
4. 流中重新校验当前会话与知识库绑定。收到 FILE_SOURCE_REVOKED 后停止本地流并清空会话显示。旧引用按块 ID 解析，显式硬删只处理以后发生的 UPLOAD 删除，清除相关助手正文、引文、标题和库名等，不追溯擦除历史备份、用户问题或已经发到第三方的内容。任何同 ID 误切换、旧证据串到新文件、越权或对象丢失都要停写排查。
