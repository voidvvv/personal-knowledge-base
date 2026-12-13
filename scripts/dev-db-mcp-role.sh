#!/bin/sh
# kb-dev-v2 上建 MCP 专用最小权限角色（02·16.1/16.6）并授权到目标库。
# 用法（仓库根目录）：
#   sh scripts/dev-db-mcp-role.sh up <库名> [角色密码]     建角色+授权（已存在则跳过创建）
#   sh scripts/dev-db-mcp-role.sh down <库名>              撤销授权并删角色
# 角色名：环境变量 KB_MCP_ROLE_NAME 可覆盖（M6 预备批次，默认 mcp_ro 不变；角色名会拼进 SQL，只允许小写字母/数字/下划线且以字母或下划线开头）。
# 密码：环境变量 KB_MCP_ROLE_PASSWORD 优先，未设时回退第 3 个参数（F5，避免密码进 shell 历史）。
# 角色只授予：kb_category/kb_document/kb_chunk/kb_category_embedding/kb_mcp_token/kb_memo/
# kb_memo_fact/kb_memo_fact_revision/kb_deleted_memo_fact 的 SELECT，
# kb_memo_image 的 document_id 列 SELECT（只数图片张数，不扩大图片数据可见范围），
# kb_mcp_call_log 的 INSERT+SELECT；无任何 UPDATE/DELETE（16.1 权限清单）。
# 备忘检索 JOIN kb_memo、读 kb_memo_fact 与 V15 区间快照；缺授权会 SQL_FAILED。
# 密码不写进任何被跟踪的文件。
# 任何 psql 步骤失败都明确报错并以非零码退出，不打印成功话术（F3，2026-12-07）。
set -u

CONTAINER=kb-dev-v2
# 角色名可用环境变量 KB_MCP_ROLE_NAME 覆盖，默认 mcp_ro（见文件头说明）。
ROLE=${KB_MCP_ROLE_NAME:-mcp_ro}
case "$ROLE" in
  *[!a-z0-9_]*) echo "错误：角色名含非法字符（只允许小写字母/数字/下划线）" >&2; exit 2 ;;
esac
case "$ROLE" in
  [a-z_]*) ;;
  *) echo "错误：角色名必须以小写字母或下划线开头" >&2; exit 2 ;;
esac

if [ "${1:-}" = "down" ]; then
  DB=${2:-}
  if [ -z "$DB" ]; then echo "用法: $0 down <库名>" >&2; exit 2; fi
  # 撤销顺序（F3）：先收回库内授权与库级 CONNECT 授权，再删角色；任何一步失败即中止，不打印成功话术。
  docker exec "$CONTAINER" psql -U kb_dev -d "$DB" -v ON_ERROR_STOP=1 -c \
    "REVOKE ALL ON SCHEMA public FROM $ROLE;
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM $ROLE;
REVOKE SELECT (document_id) ON kb_memo_image FROM $ROLE;
REVOKE CONNECT ON DATABASE $DB FROM $ROLE;" \
    || { echo "错误：撤销 $DB 上的授权失败（角色保留，可重跑 down 重试）。" >&2; exit 1; }
  docker exec "$CONTAINER" psql -U kb_dev -d postgres -v ON_ERROR_STOP=1 -c "DROP ROLE IF EXISTS $ROLE;" \
    || { echo "错误：DROP ROLE 失败（授权已收回、角色保留，可重跑 down 重试）。" >&2; exit 1; }
  echo "角色 $ROLE 已撤销授权并删除。"
  exit 0
fi

if [ "${1:-}" != "up" ]; then
  echo "用法: $0 up <库名> [角色密码] | down <库名>（角色名默认 mcp_ro，可用环境变量 KB_MCP_ROLE_NAME 覆盖）" >&2
  exit 2
fi

DB=${2:-}
PW=${KB_MCP_ROLE_PASSWORD:-${3:-}}
if [ -z "$DB" ]; then echo "用法: $0 up <库名> [角色密码]（密码也可用环境变量 KB_MCP_ROLE_PASSWORD）" >&2; exit 2; fi
if [ -z "$PW" ]; then echo "错误：未提供密码——用环境变量 KB_MCP_ROLE_PASSWORD 或第 3 个参数传入。" >&2; exit 2; fi

EXISTS=$(docker exec "$CONTAINER" psql -U kb_dev -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname='$ROLE'")
if [ "$EXISTS" = "1" ]; then
  echo "角色 $ROLE 已存在，跳过创建（只刷新授权）。"
else
  docker exec "$CONTAINER" psql -U kb_dev -d postgres -v ON_ERROR_STOP=1 -c \
    "CREATE ROLE $ROLE LOGIN PASSWORD '$PW';" \
    || { echo "错误：建角色失败。" >&2; exit 1; }
fi
docker exec -i "$CONTAINER" psql -U kb_dev -d "$DB" -v ON_ERROR_STOP=1 <<SQL || { echo "错误：对 $DB 授权失败——全新空库请先启动一次主应用后端（Flyway 建表）再重跑本脚本；若角色已存在则重跑只会刷新授权。" >&2; exit 1; }
GRANT CONNECT ON DATABASE $DB TO $ROLE;
GRANT USAGE ON SCHEMA public TO $ROLE;
GRANT SELECT ON kb_category, kb_document, kb_chunk, kb_category_embedding, kb_mcp_token, kb_memo, kb_memo_fact, kb_memo_fact_revision, kb_deleted_memo_fact TO $ROLE;
GRANT SELECT (document_id) ON kb_memo_image TO $ROLE;
GRANT SELECT ON wiki_visible_page, wiki_visible_evidence, wiki_visible_link, wiki_visible_change, wiki_visible_issue TO $ROLE;
GRANT INSERT, SELECT ON kb_mcp_call_log TO $ROLE;
SQL
echo "角色 $ROLE 已就绪：CONNECT $DB + public USAGE + 九表 SELECT + kb_memo_image.document_id 列 SELECT + kb_mcp_call_log INSERT/SELECT。"
