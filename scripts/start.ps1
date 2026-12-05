# 个人知识库 一键启动（数据库 + 后端 + 前端）
# 用法（仓库根目录）：
#   powershell -ExecutionPolicy Bypass -File scripts\start.ps1
#   powershell -ExecutionPolicy Bypass -File scripts\start.ps1 -MockProfile   # 无密钥 mock 模式
param(
  [switch]$MockProfile
)
$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $repoRoot

function Wait-HttpOk([string]$url, [int]$timeoutSeconds, [string]$what) {
  $deadline = (Get-Date).AddSeconds($timeoutSeconds)
  while ((Get-Date) -lt $deadline) {
    try {
      $response = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 2
      if ($response.StatusCode -eq 200) { return }
    } catch { Start-Sleep -Milliseconds 500 }
  }
  Write-Error "$what 未就绪（等待 ${timeoutSeconds}s 超时）：$url"
}

function Require-Tool {
  param([string]$Name, [string]$Hint)
  if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) {
    Write-Error "缺少前置依赖 $Name。$Hint"
  }
}

# 1) 前置检查
Require-Tool docker "请先安装 Docker Desktop 并启动。"
Require-Tool java "请安装 JDK 25。"
Require-Tool node "Node 24.x（不低于 24.15）需在 PATH 最前；pnpm 用 corepack 启用（corepack enable）。"

# 2) 数据库（compose 用 .env 里的 DB_* 变量）
if (-not (Test-Path .env)) {
  Write-Error "仓库根目录缺 .env（Docker Compose 用）。请先复制 .env.example 为 .env 并填写数据库账号密码。"
}
docker compose --env-file .env -f deploy/docker-compose.yml up -d
if ($LASTEXITCODE -ne 0) { Write-Error "Docker 数据库启动失败。" }

# 3) 环境变量：数据库账号取自 .env；密钥取当前进程环境，没有再从系统级补读（Windows）
Get-Content .env | ForEach-Object {
  if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
    [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2].Trim(), 'Process')
  }
}
foreach ($name in @('DEEPSEEK_API_KEY', 'ZAI_API_KEY')) {
  $current = [Environment]::GetEnvironmentVariable($name, 'Process')
  if ([string]::IsNullOrWhiteSpace($current)) {
    $fromMachine = [Environment]::GetEnvironmentVariable($name, 'Machine')
    if (-not [string]::IsNullOrWhiteSpace($fromMachine)) {
      [Environment]::SetEnvironmentVariable($name, $fromMachine, 'Process')
    }
  }
}
if (-not $MockProfile) {
  $hasDeepseek = -not [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable('DEEPSEEK_API_KEY', 'Process'))
  $hasZai = -not [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable('ZAI_API_KEY', 'Process'))
  if (-not ($hasDeepseek -and $hasZai)) {
    Write-Error "未找到 DEEPSEEK_API_KEY / ZAI_API_KEY。请在环境里提供，或加 -MockProfile 以无密钥 mock 模式启动。"
  }
}

# 4) 后端：新窗口运行，等待健康检查
$backendArgs = @('-NoExit', '-Command',
  "Set-Location '$repoRoot\backend';" +
  " `$env:DEEPSEEK_API_KEY=[Environment]::GetEnvironmentVariable('DEEPSEEK_API_KEY','Process');" +
  " `$env:ZAI_API_KEY=[Environment]::GetEnvironmentVariable('ZAI_API_KEY','Process');" +
  " `$env:DB_NAME=[Environment]::GetEnvironmentVariable('DB_NAME','Process');" +
  " `$env:DB_USER=[Environment]::GetEnvironmentVariable('DB_USER','Process');" +
  " `$env:DB_PASSWORD=[Environment]::GetEnvironmentVariable('DB_PASSWORD','Process');" +
  " `$env:DB_HOST=[Environment]::GetEnvironmentVariable('DB_HOST','Process');" +
  " `$env:DB_PORT=[Environment]::GetEnvironmentVariable('DB_PORT','Process');")
if ($MockProfile) {
  $backendArgs[2] += " mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=mock"
} else {
  $backendArgs[2] += " mvnw.cmd spring-boot:run"
}
Start-Process powershell -ArgumentList $backendArgs
Write-Host "后端窗口已打开，等待健康检查…"
Wait-HttpOk 'http://localhost:8080/actuator/health' 300 '后端'

# 5) 前端：新窗口运行 vite dev
$frontendArgs = @('-NoExit', '-Command',
  "Set-Location '$repoRoot\frontend';" +
  " if (-not (Test-Path node_modules)) { corepack pnpm install };" +
  " corepack pnpm dev")
Start-Process powershell -ArgumentList $frontendArgs
Write-Host "前端窗口已打开，等待 dev server…"
Wait-HttpOk 'http://localhost:5173' 120 '前端'

Write-Host ''
Write-Host '全部就绪：'
Write-Host '  前端  http://localhost:5173'
Write-Host '  后端  http://localhost:8080/actuator/health'
Write-Host '  接口文档  http://localhost:8080/swagger-ui.html'
Write-Host '停止方式：关闭对应 PowerShell 窗口（或在窗口里 Ctrl+C）。数据库用 docker compose -f deploy/docker-compose.yml down 停止。'
