# v2 开发/测试专用库 kb-dev-v2（PostgreSQL 17 + pgvector，端口 5433）的启动与卸载。
# 用法（仓库根目录）：
#   powershell -ExecutionPolicy Bypass -File scripts\dev-db.ps1 up     启动并等待健康，确保 vector 扩展
#   powershell -ExecutionPolicy Bypass -File scripts\dev-db.ps1 down   卸载：删容器 + 数据卷 + 网络
# 连接信息：localhost:5433，库 knowledge_base_dev，用户 kb_dev（见 .env.dev.example）。
param([string]$Mode)
$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $repoRoot
$composeFile = 'deploy/docker-compose.dev-v2.yml'
$port = 5433
$container = 'kb-dev-v2'

function Test-PortBusy([int]$p) {
  $conn = Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue
  return $null -ne $conn
}

function Wait-Healthy {
  for ($i = 0; $i -lt 60; $i++) {
    $st = docker inspect -f "{{.State.Health.Status}}" $container 2>$null
    if ("$st" -eq "healthy") { return }
    Start-Sleep -Seconds 2
  }
  throw "容器未在 120 秒内变为 healthy，docker logs $container 查看日志。"
}

if ($Mode -eq 'down') {
  Write-Host "卸载 v2 测试库：删容器 $container + 卷 kb-dev-v2-pgdata + 网络 kb-dev-v2-net…"
  docker compose -f $composeFile down -v
  if ($LASTEXITCODE -ne 0) { Write-Error "卸载失败，请检查 docker 状态。" }
  Write-Host "已卸载：容器、数据卷、网络均已删除。"
  exit 0
}

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Write-Error "缺少 docker（Docker Desktop 未安装或未启动）。" }
if ($Mode -ne 'up') { Write-Error "用法: powershell -File scripts\dev-db.ps1 up | down" }

if (Test-PortBusy $port) {
  $st = docker inspect -f "{{.State.Health.Status}}" $container 2>$null
  if ("$st" -eq "healthy") { Write-Host "$container 已在运行且健康（端口 $port），无需重复启动。"; exit 0 }
  Write-Error "端口 $port 已被其他进程占用。处理：释放端口，或改 compose 端口映射并同步改 .env.dev 的 DB_PORT。"
}

Write-Host "1/3 启动 $container（PostgreSQL 17 + pgvector，端口 $port）…"
docker compose -f $composeFile up -d
if ($LASTEXITCODE -ne 0) { Write-Error "容器启动失败，详见上方 docker 报错。" }
Wait-Healthy
Write-Host "2/3 容器已健康，确保 vector 扩展存在…"
docker exec $container psql -U kb_dev -d knowledge_base_dev -c "CREATE EXTENSION IF NOT EXISTS vector;" | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Error "vector 扩展创建失败。" }
Write-Host "3/3 就绪：localhost:$port / 库 knowledge_base_dev / 用户 kb_dev"
Write-Host "  后端连接用仓库根目录的 .env.dev（复制 .env.dev.example，值一致）。"
