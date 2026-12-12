<#
.SYNOPSIS
  Start dev:remote: read the personal-kb-nginx credential from Windows Credential
  Manager, inject it only into the Vite server process, then start Vite bound to
  127.0.0.1:5179.

.DESCRIPTION
  - Credential target defaults to personal-kb-nginx (user kb).
  - The password is written only to this process environment (KB_REMOTE_PASSWORD)
    and inherited by the Vite child process. It is never logged, written to disk,
    placed on a command line, exposed through VITE_* variables, or sent to the browser.
  - The server-side proxy is fixed to https://zhaoruixi.com/personal-kb; the browser
    only calls same-origin /personal-kb.
  - Vite host/allowedHosts are loopback-only, which blocks DNS rebinding.

.EXAMPLE
  pnpm dev:remote
#>
[CmdletBinding()]
param(
    [string]$Target = 'personal-kb-nginx',
    [string]$DefaultUser = 'kb'
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$frontend = Join-Path $repoRoot 'frontend'

Import-Module (Join-Path $PSScriptRoot 'R2Credential.psm1') -Force
$credential = Get-R2Credential -Target $Target
$userName = if (-not [string]::IsNullOrWhiteSpace($credential.AccessKey)) {
    $credential.AccessKey.Trim()
} else {
    $DefaultUser
}
if ([string]::IsNullOrWhiteSpace($credential.Secret)) {
    throw "Credential target '$Target' has an empty password; cannot start dev:remote."
}

Write-Host "[dev:remote] credential loaded from Windows Credential Manager (user $userName); injecting into the Vite server process only; listening on http://127.0.0.1:5179" -ForegroundColor Cyan
$env:KB_REMOTE_USER = $userName
$env:KB_REMOTE_PASSWORD = $credential.Secret

try {
    Push-Location $frontend
    & pnpm exec vite --mode remote
    $exitCode = $LASTEXITCODE
} finally {
    Pop-Location
    Remove-Item Env:KB_REMOTE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:KB_REMOTE_USER -ErrorAction SilentlyContinue
    $credential = $null
}

exit $exitCode
