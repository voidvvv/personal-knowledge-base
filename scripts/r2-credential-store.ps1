# 把 R2 S3 凭据安全存入 Windows Credential Manager（不落明文、不打印口令）。
# 用法（交互）：
#   powershell -ExecutionPolicy Bypass -File scripts\r2-credential-store.ps1
# 用法（从当前进程环境读取，适合自动化；环境变量用完请自行清除）：
#   $env:R2_ACCESS_KEY_ID='...'; $env:R2_SECRET_ACCESS_KEY='...'
#   powershell -ExecutionPolicy Bypass -File scripts\r2-credential-store.ps1 -FromEnvironment
# 目标名默认 personal-kb-r2-prod；user=Access Key ID，password=Secret Access Key。
param(
    [string]$Target = 'personal-kb-r2-prod',
    [string]$AccessKey,
    [switch]$FromEnvironment
)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'R2Credential.psm1') -Force

if ($FromEnvironment) {
    $AccessKey = [Environment]::GetEnvironmentVariable('R2_ACCESS_KEY_ID', 'Process')
    $secretPlain = [Environment]::GetEnvironmentVariable('R2_SECRET_ACCESS_KEY', 'Process')
    if ([string]::IsNullOrWhiteSpace($AccessKey) -or [string]::IsNullOrWhiteSpace($secretPlain)) {
        throw 'R2_ACCESS_KEY_ID / R2_SECRET_ACCESS_KEY 未在进程环境中设置'
    }
    $secure = ConvertTo-SecureString $secretPlain -AsPlainText -Force
    $secretPlain = $null
} else {
    if ([string]::IsNullOrWhiteSpace($AccessKey)) {
        $AccessKey = Read-Host 'R2 Access Key ID'
    }
    $secure = Read-Host 'R2 Secret Access Key（输入不回显）' -AsSecureString
}

if ([string]::IsNullOrWhiteSpace($AccessKey)) { throw 'Access Key ID 不能为空' }
if ($secure.Length -lt 8) { throw 'Secret Access Key 过短，疑似输入错误' }

Set-R2Credential -Target $Target -AccessKey $AccessKey -Secret $secure
$masked = if ($AccessKey.Length -ge 8) {
    $AccessKey.Substring(0, 4) + '...' + $AccessKey.Substring($AccessKey.Length - 4)
} else {
    '****'
}
Write-Host "已存入 Windows Credential Manager：target=$Target accessKey=$masked（secret 不回显、不落盘）"
