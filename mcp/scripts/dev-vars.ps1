# Generate mcp/.dev.vars from Machine-scope env vars (rule: secrets never land in tracked files).
# Prints masked status only, never values. Contains no secrets itself.
# Allowed origins parameterizable (M6 prep): param -AllowedOrigins, default unchanged.
param(
  [string]$AllowedOrigins = "http://localhost:5173,http://127.0.0.1:5173"
)
$ErrorActionPreference = "Stop"

$z = [Environment]::GetEnvironmentVariable("ZAI_API_KEY", "Machine")
if (-not $z) { throw "ZAI_API_KEY not found in Machine environment" }

$origins = $AllowedOrigins
$lines = @(
  "ZAI_API_KEY=`"$z`"",
  "MCP_ALLOWED_ORIGINS=`"$origins`""
)
$path = Join-Path $PSScriptRoot "..\.dev.vars"
[IO.File]::WriteAllLines($path, $lines, (New-Object System.Text.UTF8Encoding($false)))
Write-Output ("WROTE=" + (Test-Path $path))
Write-Output ("KEY_PRESENT=" + (-not [string]::IsNullOrEmpty($z)))
