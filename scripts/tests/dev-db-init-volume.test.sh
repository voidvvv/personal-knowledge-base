#!/bin/sh
# kb-dev-v2 初始化脚本改用 Docker 管理卷（kb-dev-v2-init）的核对测试（不碰 Docker）。
# 运行：sh scripts/tests/dev-db-init-volume.test.sh
# 覆盖：
#   1) compose：初始化目录挂具名卷 kb-dev-v2-init（只读）；顶层声明该卷并写死 name；
#      数据卷 kb-dev-v2-pgdata 声明原样保留；全文件无 ./ 开头的绑定挂载；
#   2) dev-db.sh：先保证初始化卷里有仓库脚本、再 compose up（先建卷、后起容器的顺序）；
#      一次性容器带 --pull never（不许拉新镜像）与 --rm（用完即删）；
#   3) dev-db.sh 语法检查（sh -n）。

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
COMPOSE_FILE="$SCRIPT_DIR/../../deploy/docker-compose.dev-v2.yml"
DEV_DB_SH="$SCRIPT_DIR/../dev-db.sh"

fail() { echo "FAIL: $1" >&2; exit 1; }
ok() { echo "PASS: $1"; }

sh -n "$DEV_DB_SH" || fail "dev-db.sh 语法检查（sh -n）不通过"
ok "dev-db.sh 语法检查（sh -n）通过"

# —— 1) compose：初始化挂具名卷 ——
grep -Fxq '      - kb-dev-v2-init:/docker-entrypoint-initdb.d:ro' "$COMPOSE_FILE" \
  || fail "compose 初始化挂载必须是具名卷 kb-dev-v2-init（只读挂载）"
ok "compose 初始化挂载用具名卷 kb-dev-v2-init（只读）"

grep -Eq '^  kb-dev-v2-init:[[:space:]]*$' "$COMPOSE_FILE" \
  || fail "compose 顶层 volumes 必须声明 kb-dev-v2-init"
grep -Eq '^    name: kb-dev-v2-init[[:space:]]*$' "$COMPOSE_FILE" \
  || fail "compose 卷 kb-dev-v2-init 必须写死 name"
ok "compose 顶层声明卷 kb-dev-v2-init 且写死 name"

grep -Fxq '  kb-dev-v2-pgdata:' "$COMPOSE_FILE" || fail "数据卷 kb-dev-v2-pgdata 声明丢失"
grep -Fxq '    name: kb-dev-v2-pgdata' "$COMPOSE_FILE" || fail "数据卷 name 声明丢失"
ok "数据卷 kb-dev-v2-pgdata 声明原样保留"

if grep -Eq '^[[:space:]]*-[[:space:]]*\.' "$COMPOSE_FILE"; then
  fail "compose 里仍有 ./ 开头的绑定挂载（挂工作树路径的老做法必须绝迹）"
fi
ok "compose 无 ./ 绑定挂载（不再依赖工作树路径）"

# —— 2) dev-db.sh：先建卷、后起容器；一次性容器 --pull never + --rm ——
create_line=$(grep -n 'docker volume create "$INIT_VOLUME"' "$DEV_DB_SH" | cut -d: -f1 | head -1)
up_line=$(grep -n 'docker compose -f "$COMPOSE_FILE" up -d' "$DEV_DB_SH" | cut -d: -f1 | head -1)
[ -n "$create_line" ] || fail "dev-db.sh 里找不到 docker volume create（先建卷的步骤缺失）"
[ -n "$up_line" ] || fail "dev-db.sh 里找不到 docker compose up（起容器的步骤缺失）"
[ "$create_line" -lt "$up_line" ] \
  || fail "顺序不对：建卷（第 $create_line 行）必须先于 compose up（第 $up_line 行）"
ok "dev-db.sh 先建初始化卷（第 $create_line 行）再 compose up（第 $up_line 行）"

grep -Eq -- '--pull never' "$DEV_DB_SH" \
  || fail "dev-db.sh 的一次性容器必须带 --pull never（不许拉新镜像）"
grep -Eq -- '--rm' "$DEV_DB_SH" \
  || fail "dev-db.sh 的一次性容器必须带 --rm（用完即删）"
ok "dev-db.sh 一次性容器带 --pull never（不拉镜像）与 --rm（用完即删）"

# —— 收尾 ——
echo ""
echo "dev-db-init-volume.test.sh 全部通过"