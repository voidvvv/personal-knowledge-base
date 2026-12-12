# 生产后端回滚到本地存储：停止当前 8080 后端（按 PID），清掉 S3 环境，按原方式启动本地存储后端。
# 不删除 R2 对象、不改数据库；需要回滚 main 合并时另行按 docs/08 的 git 步骤处理。
# 用法：powershell -ExecutionPolicy Bypass -File scripts\rollback-prod-local.ps1
param(
    [string]$BackendDir = 'C:\myFiles\dev\project\ai-knowledge-base\personal-knowledge-base\backend',
    [int]$Port = 8080,
    [switch]$Foreground,
    [int]$HealthTimeoutSeconds = 240
)
$ErrorActionPreference = 'Stop'
if (-not (Test-Path (Join-Path $BackendDir 'mvnw.cmd'))) {
    throw "找不到后端目录或 mvnw.cmd：$BackendDir"
}

$listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($listener) {
    $pids = ($listener | Select-Object -ExpandProperty OwningProcess -Unique)
    foreach ($id in $pids) {
        $process = Get-Process -Id $id -ErrorAction SilentlyContinue
        if (-not $process) { continue }
        if ($process.ProcessName -ne 'java') {
            throw "端口 $Port 的 PID $id 不是 java（$($process.ProcessName)），拒绝停止。"
        }
        Write-Host "停止 8080 后端 PID $id…"
        Stop-Process -Id $id -Force
    }
    Start-Sleep -Seconds 3
}
$still = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($still) { throw "端口 $Port 仍被占用，回滚中止。" }

# 清除 R2/S3 环境，回到本地目录存储（原生产默认 ./data/uploads）。
Remove-Item Env:STORAGE_S3_ENDPOINT, Env:STORAGE_S3_REGION, Env:STORAGE_S3_BUCKET,
    Env:STORAGE_S3_PREFIX, Env:STORAGE_S3_PATH_STYLE, Env:STORAGE_S3_ACCESS_KEY,
    Env:STORAGE_S3_SECRET_KEY, Env:STORAGE_S3_SESSION_TOKEN, Env:STORAGE_S3_VERIFY_ON_STARTUP,
    Env:STORAGE_S3_REQUIRE_PRIVATE -ErrorAction SilentlyContinue
$env:STORAGE_TYPE = 'local'

function Wait-Healthy {
    for ($i = 0; $i -lt $HealthTimeoutSeconds; $i++) {
        $code = & curl.exe -s -o NUL -w "%{http_code}" --max-time 3 "http://127.0.0.1:$Port/actuator/health" 2>$null
        if ("$code" -eq '200') { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}

if ($Foreground) {
    Write-Host '前台启动本地存储后端（Ctrl+C 停止）…'
    & (Join-Path $BackendDir 'mvnw.cmd') spring-boot:run
    exit $LASTEXITCODE
}

$logDir = Join-Path $env:LOCALAPPDATA 'personal-kb-r2'
New-Item -ItemType Directory -Force $logDir | Out-Null
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$stdout = Join-Path $logDir "backend-local-$stamp.out.log"
$stderr = Join-Path $logDir "backend-local-$stamp.err.log"
$mvnw = Join-Path $BackendDir 'mvnw.cmd'
$process = Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', "`"$mvnw`" spring-boot:run" `
    -WorkingDirectory $BackendDir -WindowStyle Hidden `
    -RedirectStandardOutput $stdout -RedirectStandardError $stderr -PassThru
Write-Host "已后台启动本地存储后端：mavenPid=$($process.Id) log=$stdout"
if (-not (Wait-Healthy)) {
    try { & taskkill.exe /PID $process.Id /T /F | Out-Null } catch { }
    throw "回滚后端未在 $HealthTimeoutSeconds 秒内健康，日志：$stdout / $stderr"
}
Write-Host "回滚后端健康：http://127.0.0.1:$Port/actuator/health（STORAGE_TYPE=local）"
