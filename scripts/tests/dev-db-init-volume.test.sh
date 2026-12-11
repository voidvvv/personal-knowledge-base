#!/bin/sh
# kb-dev-v2 初始化脚本改用 Docker 管理卷（kb-dev-v2-init）的核对测试（不碰 Docker）。
# 运行：sh scripts/tests/dev-db-init-volume.test.sh
# 覆盖：
#   1) compose：初始化目录挂具名卷 kb-dev-v2-init（只读）；顶层声明该卷并写死 name；
#      数据卷 kb-dev-v2-pgdata 声明原样保留；全文件无 ./ 开头的绑定挂载；
#   2) dev-db.sh：先保证初始化卷里有仓库脚本、再 compose up（先建卷、后起容器的顺序）；
#      一次性容器带 --pull never（不许拉新镜像）与 --rm（用完即删）；
#   3) down：compose down -v 之后用 docker volume ls 按全名探测初始化卷（缺卷正常
#      返回空、查询失败非 0 且不打印成功），再显式删；不残留、不误报；
#   4) dev-db.sh 语法检查（sh -n）。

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

# 比对用 sha256（与 PowerShell 版统一），卷挂只读（只有拷贝容器才可写）
grep -q 'sha256sum' "$DEV_DB_SH" || fail "dev-db.sh 比对必须用 sha256sum（与 PowerShell 版统一）"
if grep -q 'md5sum' "$DEV_DB_SH"; then
  fail "dev-db.sh 里仍有 md5sum（应已统一为 sha256）"
fi
grep -q ':/vol:ro' "$DEV_DB_SH" \
  || fail "比对容器必须把卷挂成只读（/vol:ro），可写挂载只属于拷贝容器"
ok "dev-db.sh 比对用 sha256sum（与 ps1 统一），比对容器挂只读卷（:ro）"

# —— 3) down：compose down -v 之后必须显式删初始化卷 ——
# compose v5 的 down -v 按「卷是否由 Compose 创建（项目标签）」过滤卷：kb-dev-v2-init
# 由脚本 docker volume create 预建、不带项目标签，down -v 会跳过它；不显式删，
# 「均已删除」的提示就是假话（评审 F1，r-review.md）。探测改用 docker volume ls
# 按全名比对：缺卷返回 0 空输出，查询失败非 0，不能再用 inspect 把失败当缺卷。
compose_down_line=$(grep -nF 'docker compose -f "$COMPOSE_FILE" down -v' "$DEV_DB_SH" | cut -d: -f1 | head -1)
ls_line=$(grep -nF 'docker volume ls -q --filter "name=$INIT_VOLUME"' "$DEV_DB_SH" | cut -d: -f1 | head -1)
exact_line=$(grep -nF 'grep -Fxq "$INIT_VOLUME"' "$DEV_DB_SH" | cut -d: -f1 | head -1)
probe_fail_line=$(grep -nF '查询初始化卷 $INIT_VOLUME 是否存在失败' "$DEV_DB_SH" | cut -d: -f1 | head -1)
rm_line=$(grep -nF 'docker volume rm "$INIT_VOLUME"' "$DEV_DB_SH" | cut -d: -f1 | head -1)
down_start=$(grep -nF 'if [ "${1:-}" = "down" ]; then' "$DEV_DB_SH" | cut -d: -f1 | head -1)
after_down=$(grep -nF 'if ! command -v docker' "$DEV_DB_SH" | cut -d: -f1 | head -1)
[ -n "$compose_down_line" ] || fail "dev-db.sh 里找不到 compose down -v"
[ -n "$ls_line" ] || fail "down 探测必须用 docker volume ls（缺卷返回 0 空输出，查询失败非 0）"
[ -n "$exact_line" ] || fail "down 探测必须按全名精确比对（不能把部分同名卷当存在）"
[ -n "$probe_fail_line" ] || fail "探测失败必须明确报错（不能当缺卷并打印成功）"
[ -n "$rm_line" ] || fail "dev-db.sh 里没有显式删初始化卷的命令（docker volume rm）"
[ -n "$down_start" ] && [ -n "$after_down" ] \
  || fail "定位 down 分支失败（起始行或其后第一个块）"
if grep -qF 'docker volume inspect "$INIT_VOLUME"' "$DEV_DB_SH"; then
  fail "dev-db.sh 不能再用 docker volume inspect 探测（查询失败会被当缺卷）"
fi
[ "$compose_down_line" -lt "$ls_line" ] \
  || fail "docker volume ls 探测必须在 compose down -v 之后"
[ "$ls_line" -lt "$rm_line" ] \
  || fail "探测初始化卷必须在删卷之前"
[ "$rm_line" -gt "$compose_down_line" ] \
  || fail "删初始化卷必须在 compose down -v 之后（此时容器已删、卷无使用者）"
[ "$rm_line" -lt "$after_down" ] \
  || fail "删初始化卷的命令必须位于 down 分支内（分支结束的 fi 之前）"
[ "$down_start" -lt "$compose_down_line" ] \
  || fail "compose down -v 必须在 down 分支内"
ok "dev-db.sh down 分支（第 $down_start 行起）在 compose down -v（第 $compose_down_line 行）后先用 docker volume ls 全名探测（第 $ls_line 行），再显式删初始化卷（第 $rm_line 行，查询失败非 0）"

# —— 收尾 ——
echo ""
echo "dev-db-init-volume.test.sh 全部通过"
