# kb-dev-v2 上建 MCP 专用最小权限角色脚本（02·16.1/16.6），照 dev-db.ps1 风格。
# 用法（仓库根目录）：powershell -ExecutionPolicy Bypass -File scripts\dev-db-mcp-role.ps1 -Action up -Db <库名> -Password <角色密码>
#   撤销：-Action down -Db <库名>
# 角色权限照 16.1 清单：五表 SELECT + kb_mcp_call_log 的 INSERT+SELECT，无 UPDATE/DELETE。
param(
  [Parameter(Mandatory=$true)][string]$Action,
  [string]$Db,
  [string]$Password
)
$ErrorActionPreference = "Stop"
$CONTAINER = "kb-dev-v2"
$ROLE = "mcp_ro"

function Invoke-Psql($database, $sql) {
  docker exec $CONTAINER psql -U kb_dev -d $database -v ON_ERROR_STOP=1 -c $sql > $null
  if ($LASTEXITCODE -ne 0) { throw "psql failed" }
}

if ($Action -eq "down") {
  if (-not $Db) { throw "down 需要库名" }
  Invoke-Psql $Db "REVOKE ALL ON SCHEMA public FROM $ROLE;"
  Invoke-Psql $Db "REVOKE SELECT ON kb_category FROM $ROLE;
REVOKE SELECT ON kb_document FROM $ROLE;
REVOKE SELECT ON kb_chunk FROM $ROLE;
REVOKE SELECT ON kb_category_embedding FROM $ROLE;
REVOKE SELECT ON kb_mcp_token FROM $ROLE;
REVOKE INSERT ON kb_mcp_call_log FROM $ROLE;
REVOKE SELECT ON kb_mcp_call_log FROM $ROLE;"
  Invoke-Psql postgres "DROP ROLE IF EXISTS $ROLE;"
  Write-Output "角色 $ROLE 已撤销授权并删除。"
  exit 0
}

if ($Action -ne "up") { throw "用法: -Action up -Db <库名> -Password <角色密码> | -Action down -Db <库名>" }
if (-not $Db -or -not $Password) { throw "up 需要库名与密码" }
$exists = docker exec $CONTAINER psql -U kb_dev -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname='$ROLE'"
if ($exists -eq "1") {
  Write-Output "角色 $ROLE 已存在，跳过创建（只刷新授权）。"
} else {
  Invoke-Psql postgres "CREATE ROLE $ROLE LOGIN PASSWORD '$Password';"
}
Invoke-Psql $Db "GRANT CONNECT ON DATABASE $Db TO $ROLE;
GRANT USAGE ON SCHEMA public TO $ROLE;
GRANT SELECT ON kb_category, kb_document, kb_chunk, kb_category_embedding, kb_mcp_token TO $ROLE;
GRANT INSERT, SELECT ON kb_mcp_call_log TO $ROLE;"
Invoke-Psql $Db "GRANT CONNECT ON DATABASE $Db TO $ROLE;
GRANT USAGE ON SCHEMA public TO $ROLE;
GRANT SELECT ON kb_category, kb_document, kb_chunk, kb_category_embedding, kb_mcp_token TO $ROLE;
GRANT INSERT, SELECT ON kb_mcp_call_log TO $ROLE;"
Write-Output "角色 $ROLE 已就绪（$Db：五表 SELECT + 日志表 INSERT/SELECT）。"
