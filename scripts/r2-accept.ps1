# 真实 R2 S3 只读验收：从 Windows Credential Manager 取 R2 凭据，仅进程注入，
# 调 StorageMigrationCli 做桶私有性校验和“生产引用 vs R2 对象”的逐项 SHA256 核对。
# 不写 .env、不打印口令、不删除/覆盖对象。
# 前置：credentials target 已存（scripts\r2-credential-store.ps1）；引用明细由
#       export-references --integrity 生成（含 key/kind/size/sha256）。
# 用法：
#   powershell -File scripts\r2-accept.ps1 -ReferenceDetails <references.details.tsv> [-Action both]
param(
    [string]$BackendDir = 'C:\myFiles\dev\project\ai-knowledge-base\personal-knowledge-base\backend',
    [string]$CredentialTarget = 'personal-kb-r2-prod',
    [string]$AccountId = 'e263e2d53a54b2a892a58b3765bcb657',
    [string]$Bucket = 'personal-knowledge-base-prod',
    [string]$Prefix = '',
    [string]$ReferenceDetails,
    [ValidateSet('verify-bucket', 'reconcile', 'both')][string]$Action = 'both',
    [string]$OutDir = ''
)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'R2Credential.psm1') -Force

$credential = Get-R2Credential -Target $CredentialTarget
$env:MIGRATION_SOURCE_S3_ACCESS_KEY = $credential.AccessKey
$env:MIGRATION_SOURCE_S3_SECRET_KEY = $credential.Secret
$env:STORAGE_S3_ENDPOINT = "https://$AccountId.r2.cloudflarestorage.com"
$env:STORAGE_S3_REGION = 'auto'
$env:STORAGE_S3_BUCKET = $Bucket
$env:STORAGE_S3_PREFIX = $Prefix
$env:STORAGE_S3_PATH_STYLE = 'true'
$env:STORAGE_S3_ACCESS_KEY = $credential.AccessKey
$env:STORAGE_S3_SECRET_KEY = $credential.Secret
$env:STORAGE_S3_REQUIRE_PRIVATE = 'true'

if ([string]::IsNullOrWhiteSpace($OutDir)) {
    $OutDir = Join-Path (Split-Path -Parent $PSScriptRoot) 'artifacts\r2-acceptance'
}
New-Item -ItemType Directory -Force $OutDir | Out-Null
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'

$classes = Join-Path $BackendDir 'target\classes'
$cpFile = Join-Path $BackendDir 'target\runtime-cp.txt'
if (-not (Test-Path $cpFile)) {
    throw "缺少 $cpFile；请先在 backend 生成运行时 classpath（mvnw dependency:build-classpath -Dmdep.outputFile=target/runtime-cp.txt）并编译。"
}
$classpath = "$classes;" + (Get-Content $cpFile -Raw)
$main = 'com.zhaokx.personalkb.storage.migration.StorageMigrationCli'

function Invoke-Cli([string[]]$arguments) {
    & java -cp $classpath $main @arguments
    if ($LASTEXITCODE -ne 0) { throw "StorageMigrationCli 退出码 $LASTEXITCODE" }
}

if ($Action -in @('verify-bucket', 'both')) {
    Write-Host '=== 桶连通性/私有性校验 ==='
    Invoke-Cli @('--mode', 'verify-bucket', '--target-type', 's3',
        '--target-endpoint', "https://$AccountId.r2.cloudflarestorage.com",
        '--target-region', 'auto', '--target-bucket', $Bucket,
        '--target-prefix', $Prefix, '--target-path-style', 'true', '--require-private', 'true')
}

if ($Action -in @('reconcile', 'both')) {
    if ([string]::IsNullOrWhiteSpace($ReferenceDetails)) {
        throw 'reconcile 需要 -ReferenceDetails <references.details.tsv>'
    }
    if (-not (Test-Path $ReferenceDetails)) { throw "引用明细不存在：$ReferenceDetails" }
    $report = Join-Path $OutDir "r2-reconcile-$stamp.tsv"
    Write-Host "=== 生产引用 vs R2 逐项核对（输出 $report）==="
    Invoke-Cli @('--mode', 'reconcile-references', '--reference-details', $ReferenceDetails,
        '--source-type', 's3', '--source-endpoint', "https://$AccountId.r2.cloudflarestorage.com",
        '--source-region', 'auto', '--source-bucket', $Bucket, '--source-prefix', $Prefix,
        '--source-path-style', 'true', '--out', $report)
    Write-Host "核对报告：$report"
}
