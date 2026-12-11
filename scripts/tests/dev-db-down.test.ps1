# 聚焦回归：dev-db.ps1 down 的初始化卷探测/删除分支（工作区内假 docker，不碰真 Docker）。
# 覆盖：初始化卷不存在、存在且删除成功、查询失败、删除失败。
# 运行：powershell -NoProfile -ExecutionPolicy Bypass -File scripts\tests\dev-db-down.test.ps1

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$devDb = Join-Path $repoRoot 'scripts\dev-db.ps1'
$psExe = (Get-Command powershell.exe -ErrorAction Stop).Source
$tmp = Join-Path $repoRoot ('.tmp-dev-db-down-' + [guid]::NewGuid().ToString('N'))
$oldPath = $env:PATH
$failures = 0

function Assert-Case([bool]$ok, [string]$message) {
  if ($ok) { Write-Host ("PASS: " + $message) }
  else { Write-Host ("FAIL: " + $message); $script:failures++ }
}

function Read-Text([string]$path) {
  if (Test-Path -LiteralPath $path) {
    return [string](Get-Content -LiteralPath $path -Raw)
  }
  return ''
}

function Invoke-DevDbDown([string]$script, [string]$psExePath) {
  $psi = New-Object System.Diagnostics.ProcessStartInfo
  $psi.FileName = $psExePath
  $psi.Arguments = '-NoProfile -ExecutionPolicy Bypass -File "' + $script + '" down'
  $psi.UseShellExecute = $false
  $psi.CreateNoWindow = $true
  $psi.RedirectStandardOutput = $true
  $psi.RedirectStandardError = $true
  $proc = New-Object System.Diagnostics.Process
  try {
    $proc.StartInfo = $psi
    [void]$proc.Start()
    $errTask = $proc.StandardError.ReadToEndAsync()
    $stdout = $proc.StandardOutput.ReadToEnd()
    $stderr = $errTask.Result
    $proc.WaitForExit()
    return @{ ExitCode = $proc.ExitCode; StdOut = $stdout; StdErr = $stderr }
  }
  finally {
    $proc.Dispose()
  }
}

try {
  New-Item -ItemType Directory -Path $tmp -Force | Out-Null
  $fakeDocker = @'
@echo off
setlocal
set "MODE="
set /p MODE=<"%~dp0state.txt"
>>"%~dp0calls.log" echo %*
if "%~1"=="compose" exit /b 0
if not "%~1"=="volume" goto unexpected
if /I "%~2"=="ls" goto ls
if /I "%~2"=="rm" goto rm
goto unexpected
:ls
if /I "%MODE%"=="missing" exit /b 0
if /I "%MODE%"=="ok" (
  echo kb-dev-v2-init
  exit /b 0
)
if /I "%MODE%"=="rm-fail" (
  echo kb-dev-v2-init
  exit /b 0
)
echo fake docker: cannot query volumes 1>&2
exit /b 1
:rm
if /I "%MODE%"=="ok" exit /b 0
if /I "%MODE%"=="rm-fail" (
  echo fake docker: volume is in use 1>&2
  exit /b 1
)
echo fake docker: unexpected rm 1>&2
exit /b 1
:unexpected
echo fake docker: unexpected args %* 1>&2
exit /b 1
'@
  $fakeDocker = $fakeDocker -replace "`r?`n", "`r`n"
  Set-Content -LiteralPath (Join-Path $tmp 'docker.cmd') -Value $fakeDocker -Encoding ASCII
  $env:PATH = $tmp + ';' + $oldPath

  $cases = @(
    @{ Name = 'missing';    Mode = 'missing';    ExpectExit = 0; ExpectRm = $false },
    @{ Name = 'ok';         Mode = 'ok';         ExpectExit = 0; ExpectRm = $true },
    @{ Name = 'probe-fail'; Mode = 'probe-fail'; ExpectExit = 1; ExpectRm = $false },
    @{ Name = 'rm-fail';    Mode = 'rm-fail';    ExpectExit = 1; ExpectRm = $true }
  )

  foreach ($case in $cases) {
    $state = Join-Path $tmp 'state.txt'
    $calls = Join-Path $tmp 'calls.log'
    Set-Content -LiteralPath $state -Value $case.Mode -Encoding ASCII
    Set-Content -LiteralPath $calls -Value '' -Encoding ASCII

    $result = Invoke-DevDbDown $devDb $psExe
    $combined = $result.StdOut + "`n" + $result.StdErr
    $callsText = Read-Text $calls
    $rmCalled = [bool]($callsText -match '(?m)^volume rm\b')

    Assert-Case ($result.ExitCode -eq $case.ExpectExit) ("$($case.Name): exit=$($result.ExitCode) (want $($case.ExpectExit))")
    Assert-Case ($combined -notmatch 'NativeCommandError') ("$($case.Name): no NativeCommandError in output")
    Assert-Case ($combined -match [regex]::Escape('kb-dev-v2-init')) ("$($case.Name): output mentions kb-dev-v2-init")
    Assert-Case ($callsText -match '(?m)^compose\b') ("$($case.Name): called fake docker compose")
    Assert-Case ($callsText -match '(?m)^volume ls\b') ("$($case.Name): called fake docker volume ls")
    Assert-Case ($callsText -notmatch '(?m)^volume inspect\b') ("$($case.Name): never uses docker volume inspect")
    Assert-Case ($rmCalled -eq $case.ExpectRm) ("$($case.Name): volume rm called=$rmCalled (want $($case.ExpectRm))")
  }
}
finally {
  $env:PATH = $oldPath
  if (Test-Path -LiteralPath $tmp) {
    Remove-Item -LiteralPath $tmp -Recurse -Force
  }
}

if ($failures -gt 0) {
  Write-Host ("FAIL: " + $failures + " assertion(s) failed")
  exit 1
}
Write-Host "PASS: dev-db.ps1 down init-volume regression (4 cases)"
exit 0
