# v2 开发/测试专用库 kb-dev-v2（PostgreSQL 17 + pgvector，端口 5433）的启动与卸载。
# 用法（仓库根目录）：
#   powershell -ExecutionPolicy Bypass -File scripts\dev-db.ps1 up     启动并等待健康，确保初始化卷与仓库脚本一致、vector 扩展
#   powershell -ExecutionPolicy Bypass -File scripts\dev-db.ps1 down   卸载：删容器 + 数据卷 + 初始化卷 + 网络
#
# 给同事的说明（起不来时先看这个）：
#   容器 kb-dev-v2 起不来（比如 Exited 127）时，先看挂载：docker inspect kb-dev-v2 的 Mounts
#   里应该是两个数据卷（kb-dev-v2-pgdata 数据、kb-dev-v2-init 初始化脚本），不应该有指向某个
#   工作树的路径。不要自己删卷：kb-dev-v2-pgdata 里是本地测试库的全部数据。拿不准就停下来问项目经理。
#
# 连接信息：localhost:5433，库 knowledge_base_dev，用户 kb_dev（见 .env.dev.example）。
param([string]$Mode)
$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $repoRoot
$composeFile = 'deploy/docker-compose.dev-v2.yml'
$port = 5433
$container = 'kb-dev-v2'
$image = 'pgvector/pgvector:pg17'
$initVolume = 'kb-dev-v2-init'
$initSql = 'deploy/init/dev-v2-init.sql'

function Test-PortBusy([int]$p) {
  $conn = Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue
  return $null -ne $conn
}

# 探测容器：docker ps -a 在容器不存在时正常返回 0 + 空输出，只有查询失败才非 0。
# 不能对 docker inspect 用 2>$null——Windows PowerShell 在 ErrorActionPreference=Stop
# 下会把原生 stderr 变成 NativeCommandError，预期缺容器路径会提前退出。
function Test-ContainerPresent {
  $names = @(docker ps -a --filter "name=$container" --format "{{.Names}}")
  if ($LASTEXITCODE -ne 0) {
    throw "查询容器 $container 是否存在失败，请检查 docker 状态。"
  }
  return ($names -contains $container)
}

function Wait-Healthy {
  for ($i = 0; $i -lt 60; $i++) {
    if (Test-ContainerPresent) {
      $st = docker inspect -f "{{.State.Health.Status}}" $container
      if ("$st" -eq "healthy") { return }
    }
    Start-Sleep -Seconds 2
  }
  throw "容器未在 120 秒内变为 healthy，docker logs $container 查看日志。"
}

# 确保初始化卷 kb-dev-v2-init 里有当前仓库的初始化脚本：
#   卷不存在则创建（幂等）；当前分支没有脚本文件则直接报错。
#   比对：容器内 sha256sum 对卷内 /vol/01-init.sql，与宿主 Get-FileHash 的 SHA256（小写）比对，
#   一致就不拷；不一样或没有才拷。
#   拷贝：泊位容器（--rm，--pull never，不拉镜像）挂卷于 /vol，docker cp 字节级拷入，用完即删。
function Ensure-InitVolume {
  docker volume create $initVolume | Out-Null
  if ($LASTEXITCODE -ne 0) { Write-Error "创建初始化卷 $initVolume 失败（Docker 没起来？）。" }
  if (-not (Test-Path $initSql)) { Write-Error "当前分支没有 $initSql，无法保证初始化卷内容。" }
  $volLine = docker run --rm --pull never -v "${initVolume}:/vol:ro" --entrypoint sh $image -c 'sha256sum /vol/01-init.sql 2>/dev/null || true'
  if ($LASTEXITCODE -ne 0) { Write-Error "读取初始化卷 $initVolume 内容失败。" }
  $volHash = ''
  if ($volLine) { $volHash = ([string]$volLine).Split(' ')[0] }
  $srcHash = (Get-FileHash -Path $initSql -Algorithm SHA256).Hash.ToLower()
  if ("$volHash" -eq "$srcHash") { Write-Host "  初始化卷已是当前仓库脚本，无需更新。" }
  else {
    $cid = docker run -d --rm --pull never -v "${initVolume}:/vol" --entrypoint sh $image -c 'sleep 60'
    if ($LASTEXITCODE -ne 0) { Write-Error "启动拷贝用泊位容器失败。" }
    docker cp $initSql "${cid}:/vol/01-init.sql"
    if ($LASTEXITCODE -ne 0) { Write-Error "把初始化脚本拷入卷 $initVolume 失败。" }
    docker stop $cid | Out-Null
    if ($LASTEXITCODE -ne 0) { Write-Error "泊位容器收尾失败。" }
    Write-Host "  已把仓库脚本拷入初始化卷。"
  }
}
if ($Mode -eq 'down') {
  Write-Host "卸载 v2 测试库：删容器 $container + 数据卷 kb-dev-v2-pgdata + 初始化卷 $initVolume + 网络 kb-dev-v2-net…"
  docker compose -f $composeFile down -v
  if ($LASTEXITCODE -ne 0) { Write-Error "卸载失败，请检查 docker 状态。" }
  # compose 的 down -v 按「卷是否由 Compose 创建（项目标签）」过滤，而不是按
  # 「是否在 compose 文件里声明」：初始化卷由本脚本 docker volume create 预建、
  # 不带项目标签，down -v 会跳过它，必须在容器删除后显式删（它只是仓库初始化
  # 脚本的副本，随时可由 up 重建，删除无损失）。
  # 探测用 docker volume ls：卷不存在时正常返回 0 + 空输出，只有查询本身失败
  # 才返回非 0。不能用 docker volume inspect 加 2>$null——Windows PowerShell 在
  # ErrorActionPreference=Stop 下会把原生 stderr 变成 NativeCommandError，缺卷时
  # 还没到判断就退出（复验阻断 F1-ps1）。name 过滤可能是部分匹配，下面按全名
  # 精确比对，避免同名后缀的卷被误判为存在。
  $initVolumes = @(docker volume ls -q --filter "name=$initVolume")
  if ($LASTEXITCODE -ne 0) {
    Write-Error "查询初始化卷 $initVolume 是否存在失败，未执行删除；请检查 docker 状态。"
  }
  if ($initVolumes -contains $initVolume) {
    docker volume rm $initVolume | Out-Null
    if ($LASTEXITCODE -ne 0) { Write-Error "初始化卷 $initVolume 删除失败。" }
    Write-Host "初始化卷 $initVolume 已删除。"
  }
  else {
    Write-Host "初始化卷 $initVolume 不存在，跳过删除。"
  }
  Write-Host "已卸载：容器、数据卷、网络均已删除。"
  exit 0
}

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Write-Error "缺少 docker（Docker Desktop 未安装或未启动）。" }
if ($Mode -ne 'up') { Write-Error "用法: powershell -File scripts\dev-db.ps1 up | down" }

if (Test-PortBusy $port) {
  if (Test-ContainerPresent) {
    $st = docker inspect -f "{{.State.Health.Status}}" $container
    if ("$st" -eq "healthy") { Write-Host "$container 已在运行且健康（端口 $port），无需重复启动。"; exit 0 }
  }
  Write-Error "端口 $port 已被其他进程占用（容器未健康或非本容器）。处理：释放端口，或改 compose 端口映射并同步改 .env.dev 的 DB_PORT。"
}

Write-Host "1/4 确保初始化卷 $initVolume 与当前仓库脚本一致…"
Ensure-InitVolume
Write-Host "2/4 启动 $container（PostgreSQL 17 + pgvector，端口 $port）…"
docker compose -f $composeFile up -d
if ($LASTEXITCODE -ne 0) { Write-Error "容器启动失败，详见上方 docker 报错。" }
Wait-Healthy
Write-Host "3/4 容器已健康，确保 vector 扩展存在…"
docker exec $container psql -U kb_dev -d knowledge_base_dev -c "CREATE EXTENSION IF NOT EXISTS vector;" | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Error "vector 扩展创建失败。" }
Write-Host "4/4 就绪：localhost:$port / 库 knowledge_base_dev / 用户 kb_dev"
Write-Host "  后端连接用仓库根目录的 .env.dev（复制 .env.dev.example，值一致）。"
