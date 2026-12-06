#!/bin/sh
# kb-dev-v2 上建 MCP 专用最小权限角色 mcp_ro（02·16.1/16.6）并授权到目标库。
# 用法（仓库根目录）：
#   sh scripts/dev-db-mcp-role.sh up <库名> <角色密码>     建角色+授权（已存在则跳过创建）
#   sh scripts/dev-db-mcp-role.sh down <库名>              撤销授权并删角色
# 角色只授予：kb_category/kb_document/kb_chunk/kb_category_embedding/kb_mcp_token 的 SELECT，
# kb_mcp_call_log 的 INSERT+SELECT；无任何 UPDATE/DELETE（16.1 权限清单）。
# 密码经参数传入，不写进任何被跟踪的文件。
set -u

CONTAINER=kb-dev-v2
ROLE=mcp_ro

if [ "${1:-}" = "down" ]; then
  DB=${2:-}
  if [ -z "$DB" ]; then echo "用法: $0 down <库名>" >&2; exit 2; fi
  docker exec "$CONTAINER" psql -U kb_dev -d "$DB" -c "REVOKE ALL ON SCHEMA public FROM $ROLE;" || true
  docker exec "$CONTAINER" psql -U kb_dev -d "$DB" -tAc \
    "SELECT 'REVOKE SELECT ON ' || tablename || ' FROM $ROLE;' FROM pg_tables WHERE schemaname='public'" \
    | docker exec -i "$CONTAINER" psql -U kb_dev -d "$DB" >/dev/null
  docker exec "$CONTAINER" psql -U kb_dev -d postgres -c "DROP ROLE IF EXISTS $ROLE;"
  echo "角色 $ROLE 已撤销授权并删除。"
  exit 0
fi

if [ "${1:-}" != "up" ]; then
  echo "用法: $0 up <库名> <角色密码> | down <库名>" >&2
  exit 2
fi

DB=${2:-}
PW=${3:-}
if [ -z "$DB" ] || [ -z "$PW" ]; then
  echo "用法: $0 up <库名> <角色密码>" >&2
  exit 2
fi

EXISTS=$(docker exec "$CONTAINER" psql -U kb_dev -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname='$ROLE'")
if [ "$EXISTS" = "1" ]; then
  echo "角色 $ROLE 已存在，跳过创建（只刷新授权）。"
else
  docker exec "$CONTAINER" psql -U kb_dev -d postgres -v ON_ERROR_STOP=1 -c \
    "CREATE ROLE $ROLE LOGIN PASSWORD '$PW';"
  if [ $? -ne 0 ]; then
    echo "建角色失败。" >&2
    exit 1
  fi
fi
docker exec -i "$CONTAINER" psql -U kb_dev -d "$DB" -v ON_ERROR_STOP=1 <<SQL
GRANT CONNECT ON DATABASE $DB TO $ROLE;
GRANT USAGE ON SCHEMA public TO $ROLE;
GRANT SELECT ON kb_category, kb_document, kb_chunk, kb_category_embedding, kb_mcp_token TO $ROLE;
GRANT INSERT, SELECT ON kb_mcp_call_log TO $ROLE;
SQL
if [ $? -eq 0 ]; then
  echo "角色 $ROLE 已就绪：CONNECT $DB + public USAGE + 五表 SELECT + kb_mcp_call_log INSERT/SELECT。"
fi
