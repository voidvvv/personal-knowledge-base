# 生产后端持久启动（R2 对象存储）：从 Windows Credential Manager 读取 R2 S3 凭据，
# 仅注入当前进程环境后启动生产 backend；不写 .env、不落明文、不打印口令。
#
# 前置：
#   1) scripts\r2-credential-store.ps1 已把 Access Key ID/Secret 存入目标 personal-kb-r2-prod；
#   2) 生产 DB/模型密钥/CORS 等原环境变量仍由系统环境提供（脚本只在缺失时从 Machine/User 补读）。
#
# 用法（在 8080 空闲时）：
#   powershell -ExecutionPolicy Bypass -File scripts\start-prod-r2.ps1
#   后台隐藏启动（默认），日志在 %LOCALAPPDATA%\personal-kb-r2\
#   前台运行（便于看日志）：加 -Foreground
param(
    [string]$BackendDir = 'C:\myFiles\dev\project\ai-knowledge-base\personal-knowledge-base\backend',
    [int]$Port = 8080,
    [string]$CredentialTarget = 'personal-kb-r2-prod',
    [string]$AccountId = 'e263e2d53a54b2a892a58b3765bcb657',
    [string]$Bucket = 'personal-knowledge-base-prod',
    [string]$Prefix = '',
    [switch]$Foreground,
    [int]$HealthTimeoutSeconds = 240
)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'R2Credential.psm1') -Force

if (-not (Test-Path (Join-Path $BackendDir 'mvnw.cmd'))) {
    throw "找不到后端目录或 mvnw.cmd：$BackendDir"
}
$listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($listener) {
    $pids = ($listener | Select-Object -ExpandProperty OwningProcess -Unique) -join ','
    throw "端口 $Port 已被占用（PID $pids）。请先停止旧后端，再运行本脚本。"
}

# 只在进程环境缺失时，从 Machine/User 补读原生产环境变量（不打印值）。
foreach ($name in @('DEEPSEEK_API_KEY', 'ZAI_API_KEY', 'DB_HOST', 'DB_PORT', 'DB_NAME',
        'DB_USER', 'DB_PASSWORD', 'CORS_ALLOWED_ORIGINS')) {
    $current = [Environment]::GetEnvironmentVariable($name, 'Process')
    if ([string]::IsNullOrWhiteSpace($current)) {
        $value = [Environment]::GetEnvironmentVariable($name, 'Machine')
        if ([string]::IsNullOrWhiteSpace($value)) {
            $value = [Environment]::GetEnvironmentVariable($name, 'User')
        }
        if (-not [string]::IsNullOrWhiteSpace($value)) {
            [Environment]::SetEnvironmentVariable($name, $value, 'Process')
        }
    }
}

$credential = Get-R2Credential -Target $CredentialTarget
if ([string]::IsNullOrWhiteSpace($credential.AccessKey) -or [string]::IsNullOrWhiteSpace($credential.Secret)) {
    throw "凭据目标 '$CredentialTarget' 内容不完整"
}

$env:STORAGE_TYPE = 's3'
$env:STORAGE_S3_ENDPOINT = "https://$AccountId.r2.cloudflarestorage.com"
$env:STORAGE_S3_REGION = 'auto'
$env:STORAGE_S3_BUCKET = $Bucket
$env:STORAGE_S3_PREFIX = $Prefix
$env:STORAGE_S3_PATH_STYLE = 'true'
$env:STORAGE_S3_ACCESS_KEY = $credential.AccessKey
$env:STORAGE_S3_SECRET_KEY = $credential.Secret
$env:STORAGE_S3_VERIFY_ON_STARTUP = 'false'
$env:STORAGE_S3_REQUIRE_PRIVATE = 'true'

$masked = if ($credential.AccessKey.Length -ge 8) {
    $credential.AccessKey.Substring(0, 4) + '...' + $credential.AccessKey.Substring($credential.AccessKey.Length - 4)
} else { '****' }
Write-Host "R2 配置：endpoint=https://$AccountId.r2.cloudflarestorage.com bucket=$Bucket prefix='$Prefix' path-style=true accessKey=$masked"

function Wait-Healthy {
    for ($i = 0; $i -lt $HealthTimeoutSeconds; $i++) {
        $code = & curl.exe -s -o NUL -w "%{http_code}" --max-time 3 "http://127.0.0.1:$Port/actuator/health" 2>$null
        if ("$code" -eq '200') { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}

if ($Foreground) {
    Write-Host '前台启动生产后端（Ctrl+C 停止）…'
    & (Join-Path $BackendDir 'mvnw.cmd') spring-boot:run
    exit $LASTEXITCODE
}

$logDir = Join-Path $env:LOCALAPPDATA 'personal-kb-r2'
New-Item -ItemType Directory -Force $logDir | Out-Null
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$stdout = Join-Path $logDir "backend-$stamp.out.log"
$stderr = Join-Path $logDir "backend-$stamp.err.log"
$mvnw = Join-Path $BackendDir 'mvnw.cmd'
$process = Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', "`"$mvnw`" spring-boot:run" `
    -WorkingDirectory $BackendDir -WindowStyle Hidden `
    -RedirectStandardOutput $stdout -RedirectStandardError $stderr -PassThru
Write-Host "已后台启动生产后端：mavenPid=$($process.Id) log=$stdout"

if (-not (Wait-Healthy)) {
    Write-Host '健康检查未通过，停止刚启动的进程并保留日志。'
    try { & taskkill.exe /PID $process.Id /T /F | Out-Null } catch { }
    throw "后端未在 $HealthTimeoutSeconds 秒内健康，日志：$stdout / $stderr"
}
Write-Host "生产后端健康：http://127.0.0.1:$Port/actuator/health"
