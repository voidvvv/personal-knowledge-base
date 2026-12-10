# 局域网验收模式放行手机来源写请求（CORS_ALLOWED_ORIGINS）的核对测试（PowerShell 路径）。
# 背景：《02》21.2 的 v3.2 注记（2026-12-10）；提交 2182066 在 start.ps1 的局域网模式放行。
# 覆盖：
#   0) start.ps1 语法检查（官方解析器全文解析，0 错误）；
#   1) 默认模式不设置该变量——结构性检查：SetEnvironmentVariable('CORS_ALLOWED_ORIGINS',...)
#      只出现在 if ($LanProfile) { } 块内部；块外唯一的出现是 backendCmd 里的透传行，
#      它在默认模式的行为单独实测（赋 $null 即删除变量，等于没设）；
#   2) 放行值正确——Set 行的值与预期逐字一致（默认两来源原样保留 + 唯一局域网来源）；
#   3) 取不到局域网地址是安全的——Get-LanIPv4 桩件行为测试（非私有地址不返回），且取不到
#      地址时按脚本同样的分支不会设置该变量。
# 运行：powershell -NoProfile -ExecutionPolicy Bypass -File scripts\tests\start-lan-cors.test.ps1

$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }
$testsRoot = $PSScriptRoot
$scriptsRoot = Split-Path -Parent $testsRoot
$startPs1 = Join-Path $scriptsRoot 'start.ps1'
$script:Failures = 0

function Ok([string]$msg) { Write-Output "PASS: $msg" }
function Bad([string]$msg) {
  Write-Output "FAIL: $msg"
  $script:Failures = $script:Failures + 1
}

# —— 0) 语法检查：官方解析器全文解析 start.ps1，必须 0 错误 ——
$tokens = $null; $parseErrors = $null
$null = [System.Management.Automation.Language.Parser]::ParseFile($startPs1, [ref]$tokens, [ref]$parseErrors)
if ($parseErrors.Count -eq 0) { Ok 'start.ps1 语法检查（Parser::ParseFile）通过' } else { Bad ("start.ps1 解析错误 " + $parseErrors.Count + " 处") }

# —— 1) 结构性检查 ——
$lines = Get-Content $startPs1
# 1a) 找出所有顶层 if ($LanProfile) { ... } 块的行范围（花括号逐行配对，注释先去掉）
$lanBlocks = @()
for ($i = 0; $i -lt $lines.Count; $i++) {
  if ($lines[$i] -match '^if \(\$LanProfile\) \{\s*$') {
    $depth = 1; $j = $i + 1
    while ($j -lt $lines.Count -and $depth -gt 0) {
      $s = ($lines[$j] -replace '#.*$', '')
      $depth += ([regex]::Matches($s, '\{')).Count
      $depth -= ([regex]::Matches($s, '\}')).Count
      if ($depth -eq 0) { break }
      $j++
    }
    if ($depth -eq 0) { $lanBlocks += , @(($i + 1), ($j + 1)) }
  }
}
if ($lanBlocks.Count -ge 2) { Ok ("结构性检查：找到 LanProfile 块 " + $lanBlocks.Count + " 个") } else { Bad 'LanProfile 块数量不足 2 个（结构性检查失灵）' }

function Test-InsideBlock([int]$lineNo) {
  foreach ($b in $lanBlocks) { if ($lineNo -ge $b[0] -and $lineNo -le $b[1]) { return $true } }
  return $false
}

# 1b) 含 CORS_ALLOWED_ORIGINS 的行：块内的只允许是 Set 行 / 注释 / 警告行；
#     块外的只允许是 backendCmd 透传行，且该行逐字核对。
$setLineSeen = $false
foreach ($l in ($lines | Select-String -Pattern 'CORS_ALLOWED_ORIGINS')) {
  $no = $l.LineNumber; $text = $l.Line
  if (Test-InsideBlock $no) {
    if ($text -match "SetEnvironmentVariable\('CORS_ALLOWED_ORIGINS'") { $setLineSeen = $true }
  } else {
    $expectedPassthrough = '  " `$env:CORS_ALLOWED_ORIGINS=[Environment]::GetEnvironmentVariable(''CORS_ALLOWED_ORIGINS'',''Process'');"'
    if ($text -cne $expectedPassthrough) {
      Bad ("块外出现无法识别的 CORS_ALLOWED_ORIGINS 行（默认模式可能受影响）第 " + $no + " 行: " + $text)
    }
  }
}
if ($setLineSeen) { Ok "SetEnvironmentVariable('CORS_ALLOWED_ORIGINS',...) 只出现在 LanProfile 块内" } else { Bad "未找到块内的 SetEnvironmentVariable('CORS_ALLOWED_ORIGINS',...) 行" }

# 1c) 默认模式下透传行的行为实测：给已设置的变量赋 $null = 删除变量（等于没设）
[Environment]::SetEnvironmentVariable('KB_CORS_TEST_PROBE', '1', 'Process')
$env:KB_CORS_TEST_PROBE = [Environment]::GetEnvironmentVariable('KB_CORS_TEST_NOPE', 'Process')
if ($null -eq [Environment]::GetEnvironmentVariable('KB_CORS_TEST_PROBE', 'Process')) {
  Ok '透传行在默认模式是无害的：源变量未设置时赋 $null，变量仍不存在（行为与改动前一致）'
} else {
  Bad '透传行探测失败：赋 $null 没有删除变量'
}

# —— 2) 放行值正确：Set 行的值与预期逐字一致 ——
# 后端 CrossSiteWriteFilter.DEFAULT_DEV_ORIGINS 是 http://localhost:5173 与 http://127.0.0.1:5173，
# 且配置非空时覆盖默认来源（不再合并），所以这两个本机来源必须原样保留在值里，再加上唯一一个
# 局域网来源；没有通配、没有别的端口与主机。局域网地址取自 Get-LanIPv4 的结果。
$expectedSet = '    [Environment]::SetEnvironmentVariable(''CORS_ALLOWED_ORIGINS'', "http://localhost:5173,http://127.0.0.1:5173,http://${lanIpPre}:5173", ''Process'')'
$setLine = $lines | Where-Object { $_ -like '*SetEnvironmentVariable*''CORS_ALLOWED_ORIGINS''*' } | Select-Object -First 1
if ($setLine -ceq $expectedSet) {
  Ok '放行值逐字一致：默认两来源原样保留 + 唯一局域网来源（${lanIpPre}）'
} else {
  Bad ("Set 行与预期不一致，实际为: " + $setLine)
}

# —— 3) 取不到局域网地址是安全的（桩件行为测试）——
# 提取 start.ps1 里 Test-PrivateIPv4 与 Get-LanIPv4 函数原文，点源进本会话再测。
$p1Start = ($lines | Select-String -Pattern '^function Test-PrivateIPv4').LineNumber
$p1End = ($lines | Select-String -Pattern '^function Get-LanIPv4').LineNumber
if (-not $p1Start -or -not $p1End -or ($p1End -lt $p1Start)) { Bad '未能定位 Test-PrivateIPv4 / Get-LanIPv4 函数' }
else {
  $closeIdx = $null
  for ($k = ($p1End - 1); $k -lt $lines.Count; $k++) { if ($lines[$k] -match '^\}$') { $closeIdx = $k; break } }
  if ($null -eq $closeIdx) { Bad '未能定位 Get-LanIPv4 的结束 }' }
  $fnText = ($lines[($p1Start - 1)..$closeIdx] -join "`n")
  $tmpFn = Join-Path ([System.IO.Path]::GetTempPath()) ("kb-lan-cors-fn-" + [Guid]::NewGuid().ToString('N') + ".ps1")
  Set-Content -Path $tmpFn -Value $fnText -Encoding UTF8
  . $tmpFn
  Remove-Item $tmpFn -Force

  # 桩件：StubUdp=true 时 New-Object 抛错（主路不可用）；FakeAddresses 控制 Get-NetIPAddress 备路
  $script:StubUdp = $false
  $script:FakeAddresses = @()
  function New-Object {
    if ($script:StubUdp) { throw 'stubbed' }
    Microsoft.PowerShell.Utility\New-Object @args
  }
  function Get-NetIPAddress { $script:FakeAddresses }

  # a) 真实主路：真实 UDP socket「连接」外部地址（不实际发包），应返回本机私有网段地址
  $realIp = Get-LanIPv4
  if ($realIp -and (Test-PrivateIPv4 $realIp)) { Ok ("真实主路返回私有网段地址：" + $realIp) } else { Bad ("真实主路未返回私有网段地址，实际为 [" + $realIp + "]") }

  # b) 桩件备路：主路不可用，Get-NetIPAddress 返回受控的私有地址 → 原样返回
  $script:StubUdp = $true
  $script:FakeAddresses = @([PSCustomObject]@{ IPAddress = '10.0.0.5' })
  $stubIp = Get-LanIPv4
  if ($stubIp -ceq '10.0.0.5') { Ok '主路失败走备路 → 原样返回受控私有地址（10.0.0.5）' } else { Bad ("备路私有地址用例失败，实际为 [" + $stubIp + "]") }

  # c) 桩件备路只有非私有地址 → 返回 $null；按脚本同样的分支不会设置该变量
  $script:FakeAddresses = @([PSCustomObject]@{ IPAddress = '8.8.8.8' }, [PSCustomObject]@{ IPAddress = '169.254.3.4' })
  $nullIp = Get-LanIPv4
  Remove-Item env:CORS_ALLOWED_ORIGINS -ErrorAction SilentlyContinue
  if ($null -eq $nullIp) {
    if ($lanIpPre) { [Environment]::SetEnvironmentVariable('CORS_ALLOWED_ORIGINS', "http://localhost:5173,http://127.0.0.1:5173,http://${lanIpPre}:5173", 'Process') }
    if ($null -eq [Environment]::GetEnvironmentVariable('CORS_ALLOWED_ORIGINS', 'Process')) {
      Ok '只有非私有地址 → Get-LanIPv4 返回 $null，分支不设置变量（取不到地址时安全）'
    } else {
      Bad '取不到地址时变量却被设置了（不安全）'
    }
  } else {
    Bad ("只有非私有地址时仍返回了 [" + $nullIp + "]（应返回 $null）")
  }

  # d) Test-PrivateIPv4 边界：私有网段照常识别，公网/环回/链路本地/空值一律不认
  foreach ($case in @(
    @('192.168.1.5', $true), @('10.240.1.2', $true), @('172.16.0.1', $true), @('172.20.9.9', $true), @('172.31.255.254', $true),
    @('172.15.0.1', $false), @('172.32.0.1', $false), @('8.8.8.8', $false), @('127.0.0.1', $false), @('169.254.1.2', $false), @('', $false)
  )) {
    $got = Test-PrivateIPv4 $case[0]
    if ($got -ne $case[1]) { Bad ("Test-PrivateIPv4(" + $case[0] + ") 应为 " + $case[1] + "，实际 " + $got) }
  }
  Ok 'Test-PrivateIPv4 边界：私有网段（192.168/10/172.16-31）全认，公网/环回/链路本地/空值一律不认'
}

# —— 收尾 ——
if ($script:Failures -eq 0) {
  Write-Output ''
  Write-Output 'start-lan-cors.test.ps1 全部通过'
  exit 0
} else {
  Write-Output ''
  Write-Output ("start-lan-cors.test.ps1 有 " + $script:Failures + " 项失败")
  exit 1
}
