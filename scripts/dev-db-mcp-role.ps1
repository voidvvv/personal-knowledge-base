# kb-dev-v2 上建 MCP 专用最小权限角色脚本（02·16.1/16.6），照 dev-db.ps1 风格。
# 用法（仓库根目录）：powershell -ExecutionPolicy Bypass -File scripts\dev-db-mcp-role.ps1 -Action up -Db <库名>
#   撤销：-Action down -Db <库名>
# 角色名：环境变量 KB_MCP_ROLE_NAME 可覆盖（M6 预备批次，默认 mcp_ro 不变；角色名会拼进 SQL，只允许小写字母/数字/下划线且以字母或下划线开头）。
# 密码：环境变量 KB_MCP_ROLE_PASSWORD 优先，未设时回退 -Password 参数（F5，避免密码进命令行/历史）。
# 角色权限照 16.1 清单：九表 SELECT（含 kb_memo、kb_memo_fact、kb_memo_fact_revision、kb_deleted_memo_fact）
# + kb_memo_image 的 document_id 列 SELECT（只数图片张数，不扩大图片数据可见范围）
# + kb_mcp_call_log 的 INSERT+SELECT，无 UPDATE/DELETE。MCP 检索要 JOIN kb_memo、读事实与
# V15 区间快照；缺任何一张表的 SELECT 都会 SQL_FAILED。
# 任何 psql 步骤失败都明确报错并以非零码退出，不打印成功话术（F3，2026-12-07）。
param(
  [string]$Action,
  [string]$Db,
  [string]$Password
)
$ErrorActionPreference = "Stop"
$CONTAINER = "kb-dev-v2"
# 角色名可用环境变量 KB_MCP_ROLE_NAME 覆盖，默认 mcp_ro（见文件头说明）。
$ROLE = if ([string]::IsNullOrEmpty($env:KB_MCP_ROLE_NAME)) { "mcp_ro" } else { $env:KB_MCP_ROLE_NAME }
if ($ROLE -notmatch '^[a-z_][a-z0-9_]*$') { throw "角色名含非法字符：只允许小写字母/数字/下划线且以字母或下划线开头" }

function Invoke-Psql($database, $sql) {
  docker exec $CONTAINER psql -U kb_dev -d $database -v ON_ERROR_STOP=1 -c $sql > $null
  if ($LASTEXITCODE -ne 0) { throw "psql failed" }
}

if ($Action -eq "down") {
  if (-not $Db) { throw "down 需要库名" }
  # 撤销顺序（F3）：先收回库内授权与库级 CONNECT 授权，再删角色；Invoke-Psql 失败即抛出中止，不打印成功话术。
  Invoke-Psql $Db "REVOKE ALL ON SCHEMA public FROM $ROLE;
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM $ROLE;
REVOKE SELECT (document_id) ON kb_memo_image FROM $ROLE;
REVOKE CONNECT ON DATABASE $Db FROM $ROLE;"
  Invoke-Psql postgres "DROP ROLE IF EXISTS $ROLE;"
  Write-Output "角色 $ROLE 已撤销授权并删除。"
  exit 0
}

if ($Action -ne "up") { throw "用法: -Action up -Db <库名> [-Password <角色密码>] | -Action down -Db <库名>（角色名默认 mcp_ro，可用环境变量 KB_MCP_ROLE_NAME 覆盖）" }
if (-not $Db) { throw "up 需要库名" }
$PW = if ($Password) { $Password } else { $env:KB_MCP_ROLE_PASSWORD }
if (-not $PW) { throw "up 需要密码——用环境变量 KB_MCP_ROLE_PASSWORD 或 -Password 参数传入" }

$exists = docker exec $CONTAINER psql -U kb_dev -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname='$ROLE'"
if ($exists -eq "1") {
  Write-Output "角色 $ROLE 已存在，跳过创建（只刷新授权）。"
} else {
  Invoke-Psql postgres "CREATE ROLE $ROLE LOGIN PASSWORD '$PW';"
}
Invoke-Psql $Db "GRANT CONNECT ON DATABASE $Db TO $ROLE;
GRANT USAGE ON SCHEMA public TO $ROLE;
GRANT SELECT ON kb_category, kb_document, kb_chunk, kb_category_embedding, kb_mcp_token, kb_memo, kb_memo_fact, kb_memo_fact_revision, kb_deleted_memo_fact TO $ROLE;
GRANT SELECT (document_id) ON kb_memo_image TO $ROLE;
GRANT SELECT ON wiki_visible_page, wiki_visible_evidence, wiki_visible_link, wiki_visible_change, wiki_visible_issue TO $ROLE;
GRANT INSERT, SELECT ON kb_mcp_call_log TO $ROLE;"
Write-Output "角色 $ROLE 已就绪（$Db：九表 SELECT + kb_memo_image.document_id 列 SELECT + 日志表 INSERT/SELECT）。"
