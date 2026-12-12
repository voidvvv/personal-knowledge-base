# 存储迁移/校验/回滚/反向同步 一键入口（不启动 Spring，不碰 boss 运行实例）。
# 用法（仓库根目录，示例）：
#   powershell -ExecutionPolicy Bypass -File scripts\storage-migrate.ps1 dry-run `
#     --source-type local --source-local-dir C:\path\uploads `
#     --target-type s3 --target-endpoint https://<account>.r2.cloudflarestorage.com `
#     --target-bucket <bucket> --target-prefix kb --reference-file refs.txt
#
# 凭据只从环境变量注入（不要写在命令行）：
#   $env:MIGRATION_TARGET_S3_ACCESS_KEY = '...'; $env:MIGRATION_TARGET_S3_SECRET_KEY = '...'
#   源/目标可分别用 MIGRATION_SOURCE_S3_* / MIGRATION_TARGET_S3_*，回退 STORAGE_S3_*。
#
# 模式：dry-run | copy | verify | rollback | reverse-sync | export-references |
#       reconcile-references | verify-bucket
# 其它参数原样传给 Java CLI（--manifest/--out/--details/--integrity/--reference-details/
# --include-unreferenced/--db-references 等）。
param(
  [Parameter(Mandatory = $true, Position = 0)][string]$Mode,
  [switch]$Offline,
  [Parameter(ValueFromRemainingArguments = $true)][string[]]$CliArgs
)
$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $repoRoot 'backend'
Set-Location $repoRoot

if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
  Write-Error '未找到 java（需要 JDK 25）。'
}
$mvn = 'mvn'
if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) {
  $mvn = Join-Path $backend 'mvnw.cmd'
}
$mvnPrefix = @()
if ($Offline) { $mvnPrefix += '-o' }

$classes = Join-Path $backend 'target\classes'
$cpFile = Join-Path $backend 'target\runtime-cp.txt'
if (-not (Test-Path (Join-Path $classes 'com\zhaokx\personalkb\storage\migration\StorageMigrationCli.class'))) {
  Write-Host '编译后端主代码…'
  & $mvn @mvnPrefix -q -f (Join-Path $backend 'pom.xml') '-DskipTests' compile
  if ($LASTEXITCODE -ne 0) { Write-Error '后端编译失败。' }
}
Write-Host '准备运行时 classpath…'
& $mvn @mvnPrefix -q -f (Join-Path $backend 'pom.xml') dependency:build-classpath "-Dmdep.outputFile=$cpFile"
if ($LASTEXITCODE -ne 0) { Write-Error '依赖 classpath 生成失败。' }

$classpath = "$classes;" + (Get-Content $cpFile -Raw)
$main = 'com.zhaokx.personalkb.storage.migration.StorageMigrationCli'
& java -cp $classpath $main --mode $Mode @CliArgs
exit $LASTEXITCODE
