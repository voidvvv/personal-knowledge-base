# 个人知识库 一键启动（数据库 + 后端 + 前端）
# 用法（仓库根目录）：
#   powershell -ExecutionPolicy Bypass -File scripts\start.ps1
#   powershell -ExecutionPolicy Bypass -File scripts\start.ps1 -MockProfile   # 无密钥 mock 模式
#   powershell -ExecutionPolicy Bypass -File scripts\start.ps1 -LanProfile    # 局域网验收模式：库用本地测试库 kb-dev-v2（5433），
#                                                                            # 前端监听局域网（vite --host），启动完打印手机访问地址
# PowerShell 5.1 注意：调用脚本传参时，带值的参数（如 dev-db.ps1 的 up）要加引号（本项目踩过的坑）；-MockProfile / -LanProfile 这类开关参数照写即可。
param(
  [switch]$MockProfile,
  [switch]$LanProfile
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

# 从 .env 读单个变量的值（找不到或为空都返回空串）
function Get-DotEnvValue([string]$Name) {
  foreach ($line in Get-Content .env) {
    if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$' -and $Matches[1] -eq $Name) {
      return $Matches[2].Trim()
    }
  }
  return ''
}

# DB_HOST 是否本机地址：空值按本机算；只有 localhost / 127.0.0.1 / ::1 算本机
function Test-LocalDbHost([string]$DbHost) {
  if ([string]::IsNullOrWhiteSpace($DbHost)) { return $true }
  return @('localhost', '127.0.0.1', '::1') -contains $DbHost.Trim()
}

# DB_HOST 取值顺序与 docker compose 一致：先进程环境变量（有值就用它），没有再读 .env；两边都没有返回空串
function Resolve-DbHost {
  $fromEnv = [Environment]::GetEnvironmentVariable('DB_HOST', 'Process')
  if (-not [string]::IsNullOrWhiteSpace($fromEnv)) { return $fromEnv.Trim() }
  return (Get-DotEnvValue 'DB_HOST')
}

# 取电脑当前的局域网 IPv4（-LanProfile 模式打印手机访问地址用）。
# 主路：建 UDP socket“连接”外部地址（不实际发包），系统按路由表选出将用于外发的网卡，读其本地端点地址——不依赖 ipconfig 的本地化输出；
# 备路：Get-NetIPAddress 里挑私有网段的 IPv4（排除环回、APIPA）。
function Test-PrivateIPv4([string]$ip) {
  if ([string]::IsNullOrWhiteSpace($ip)) { return $false }
  return ($ip -match '^(192\.168\.|10\.|172\.(1[6-9]|2[0-9]|3[01])\.)')
}
function Get-LanIPv4 {
  try {
    $udp = New-Object Net.Sockets.UdpClient -ArgumentList '8.8.8.8', 53
    try { $ip = $udp.Client.LocalEndPoint.Address.ToString() } finally { $udp.Close() }
    if (Test-PrivateIPv4 $ip) { return $ip }
  } catch { }
  $cand = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object { Test-PrivateIPv4 $_.IPAddress } |
    Select-Object -ExpandProperty IPAddress -First 1
  if ($cand) { return [string]$cand }
  return $null
}

# 1) 前置检查
Require-Tool docker "请先安装 Docker Desktop 并启动。"
Require-Tool java "请安装 JDK 25。"
Require-Tool node "Node 24.x（不低于 24.15）需在 PATH 最前；pnpm 用 corepack 启用（corepack enable）。"

# 1.5) 端口探测（8080/5173）：被旧实例占用就明确报错并给出处理办法，绝不带病启动、误报就绪
function Test-PortBusy([int]$Port) {
  $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
  return $null -ne $conn
}
foreach ($entry in @(@{ Port = 8080; What = '后端' }, @{ Port = 5173; What = '前端' })) {
  if (Test-PortBusy $entry.Port) {
    $owners = (Get-NetTCPConnection -LocalPort $entry.Port -State Listen -ErrorAction SilentlyContinue |
      Select-Object -ExpandProperty OwningProcess -Unique | ForEach-Object { try { (Get-Process -Id $_).ProcessName + '(' + $_ + ')' } catch { '' + $_ } }) -join ', '
    $msg = ("端口 {0} 已被占用（很可能是旧的{1}实例，占用进程：{2}）。处理：关闭旧的后端/前端 PowerShell 窗口或 Ctrl+C，" -f $entry.Port, $entry.What, $owners) +
      "或用 Get-NetTCPConnection -LocalPort {0} 找到 OwningProcess 后 Stop-Process -Id <pid> -Force；也可改 SERVER_PORT 并同步改 frontend/vite.config.ts 的代理目标。" -f $entry.Port
    Write-Error $msg
  }
}

# 2) 数据库（compose 的 DB_* 变量按 进程环境变量 → .env 的顺序取值）
if (-not (Test-Path .env)) {
  Write-Error "仓库根目录缺 .env（Docker Compose 用）。请先复制 .env.example 为 .env 并填写数据库账号密码。"
}
$dbHost = Resolve-DbHost
$dbStartedByScript = $false
if ($LanProfile) {
  Write-Host "数据库（局域网验收模式）：启动本地测试库 kb-dev-v2（5433）…"
  & powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$repoRoot\scripts\dev-db.ps1" -Mode up
  if ($LASTEXITCODE -ne 0) { Write-Error "kb-dev-v2 启动失败。" }
  $dbStartedByScript = $true
} elseif (Test-LocalDbHost $dbHost) {
  docker compose --env-file .env -f deploy/docker-compose.yml up -d
  if ($LASTEXITCODE -ne 0) { Write-Error "Docker 数据库启动失败。" }
  $dbStartedByScript = $true
} else {
  Write-Host "使用外部数据库，跳过本地数据库容器（主机：$dbHost）"
}

# 3) 环境变量：数据库账号取自 .env；密钥取当前进程环境，没有再从系统级补读（Windows）
Get-Content .env | ForEach-Object {
  if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
    [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2].Trim(), 'Process')
  }
}
if ($LanProfile) {
  $dbSrc = '.env.dev'
  if (-not (Test-Path $dbSrc)) { $dbSrc = '.env.dev.example' }
  Write-Host "局域网验收模式：数据库改连 kb-dev-v2（连接参数取自 $dbSrc）"
  Get-Content $dbSrc | ForEach-Object {
    if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
      $k = $Matches[1]
      $v = $Matches[2].Trim()
      if (@('DB_HOST', 'DB_PORT', 'DB_NAME', 'DB_USER', 'DB_PASSWORD') -contains $k) {
        [Environment]::SetEnvironmentVariable($k, $v, 'Process')
      }
    }
  }
  # F1 评审修改批（2026-12-10）：跨站写校验拒绝局域网来源的写请求（手机保存备忘的 POST 会 403）。
  # 局域网模式按后端既有 CORS_ALLOWED_ORIGINS 配置放行：本机来源 + 当时的局域网地址。
  $lanIpPre = Get-LanIPv4
  if ($lanIpPre) {
    [Environment]::SetEnvironmentVariable('CORS_ALLOWED_ORIGINS', "http://localhost:5173,http://127.0.0.1:5173,http://${lanIpPre}:5173", 'Process')
    Write-Host "  跨站写放行来源：CORS_ALLOWED_ORIGINS 含 http://${lanIpPre}:5173"
  } else {
    Write-Warning '取局域网地址失败，手机来源的写请求（保存备忘）会被拒绝；重跑脚本或手工设 CORS_ALLOWED_ORIGINS。'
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
# 注意：数组字面量里跨行的字符串拼接会被拆成多个独立元素（行尾的 + 不延续拼接），
# 必须先把整条启动命令拼成一个完整字符串（加括号，不依赖运算符优先级），再放进数组；
# 顺序必须是先赋环境变量、最后启动后端。
$backendCmd = (
  "Set-Location '$repoRoot\backend';" +
  " `$env:DEEPSEEK_API_KEY=[Environment]::GetEnvironmentVariable('DEEPSEEK_API_KEY','Process');" +
  " `$env:ZAI_API_KEY=[Environment]::GetEnvironmentVariable('ZAI_API_KEY','Process');" +
  " `$env:DB_NAME=[Environment]::GetEnvironmentVariable('DB_NAME','Process');" +
  " `$env:DB_USER=[Environment]::GetEnvironmentVariable('DB_USER','Process');" +
  " `$env:DB_PASSWORD=[Environment]::GetEnvironmentVariable('DB_PASSWORD','Process');" +
  " `$env:DB_HOST=[Environment]::GetEnvironmentVariable('DB_HOST','Process');" +
  " `$env:DB_PORT=[Environment]::GetEnvironmentVariable('DB_PORT','Process');" +
  " `$env:CORS_ALLOWED_ORIGINS=[Environment]::GetEnvironmentVariable('CORS_ALLOWED_ORIGINS','Process');"
)
if ($MockProfile) {
  # PS 5.1 调 batch（mvnw.cmd）时会把 -Dspring-boot.run.profiles=mock 拆成两半，
  # 必须给 -D 参数加单引号（单引号可完整穿过外层 powershell -Command 的命令行解析）。
  $backendCmd += " .\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=mock'"
} else {
  $backendCmd += " .\mvnw.cmd spring-boot:run"
}
$backendArgs = @('-NoExit', '-Command', $backendCmd)
Start-Process powershell -ArgumentList $backendArgs
Write-Host "后端窗口已打开，等待健康检查…"
Wait-HttpOk 'http://localhost:8080/actuator/health' 300 '后端'

# 5) 前端：新窗口运行 vite dev（同后端：先拼成完整字符串再放进数组，不依赖运算符优先级）
$frontendCmd = (
  "Set-Location '$repoRoot\frontend';" +
  " if (-not (Test-Path node_modules)) { corepack pnpm install };" +
  " corepack pnpm dev"
)
if ($LanProfile) { $frontendCmd += " --host" }
$frontendArgs = @('-NoExit', '-Command', $frontendCmd)
Start-Process powershell -ArgumentList $frontendArgs
Write-Host "前端窗口已打开，等待 dev server…"
Wait-HttpOk 'http://localhost:5173' 120 '前端'

Write-Host ''
Write-Host '全部就绪：'
Write-Host '  前端  http://localhost:5173'
Write-Host '  后端  http://localhost:8080/actuator/health'
Write-Host '  接口文档  http://localhost:8080/swagger-ui.html'
if ($LanProfile) {
  $lanIp = Get-LanIPv4
  if ($lanIp) {
    Write-Host "  手机请访问：http://${lanIp}:5173"
  } else {
    Write-Host '  手机请访问：http://<电脑的局域网 IPv4>:5173（自动取址失败，用 ipconfig 查）'
  }
}
if ($LanProfile) {
  Write-Host '停止方式：关闭对应 PowerShell 窗口（或在窗口里 Ctrl+C）。数据库：局域网模式连的是本地测试库 kb-dev-v2（5433），按约定保留运行（不停止）；要卸载：powershell -ExecutionPolicy Bypass -File scripts\dev-db.ps1 -Mode down。'
} elseif ($dbStartedByScript) {
  Write-Host '停止方式：关闭对应 PowerShell 窗口（或在窗口里 Ctrl+C）。数据库：docker compose -f deploy/docker-compose.yml down 可停止。'
} else {
  Write-Host '停止方式：关闭对应 PowerShell 窗口（或在窗口里 Ctrl+C）。数据库：本模式未起数据库容器（连接的是外部数据库），无需停库。'
}
