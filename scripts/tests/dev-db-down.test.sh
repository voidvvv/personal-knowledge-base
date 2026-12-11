#!/bin/sh
# 聚焦回归：dev-db.sh down 的初始化卷探测/删除分支（工作区内假 docker，不碰真 Docker）。
# 覆盖：缺卷、存在且删除成功、查询失败、删除失败、部分同名卷。
# 运行：sh scripts/tests/dev-db-down.test.sh

set -u

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
REPO_ROOT=$(CDPATH= cd -- "$SCRIPT_DIR/../.." && pwd)
DEV_DB_SH="$REPO_ROOT/scripts/dev-db.sh"
TMP="$REPO_ROOT/.tmp-dev-db-down-sh-$$"
failures=0

fail() { echo "FAIL: $1" >&2; failures=$((failures + 1)); }
ok() { echo "PASS: $1"; }

cleanup() { rm -rf "$TMP"; }
trap cleanup EXIT HUP INT TERM

mkdir -p "$TMP" || { echo "FAIL: 无法创建测试临时目录" >&2; exit 1; }

cat > "$TMP/docker" <<'FAKE'
#!/bin/sh
mode=$(cat "$(dirname "$0")/mode.txt" 2>/dev/null)
printf '%s\n' "$*" >> "$(dirname "$0")/calls.log"
if [ "$1" = "compose" ]; then exit 0; fi
if [ "$1" = "volume" ]; then
  if [ "$2" = "ls" ]; then
    case "$mode" in
      missing) exit 0 ;;
      partial) printf 'kb-dev-v2-init-old\n'; exit 0 ;;
      ok|rm-fail) printf 'kb-dev-v2-init\n'; exit 0 ;;
      *) echo "fake docker: cannot query volumes" >&2; exit 1 ;;
    esac
  fi
  if [ "$2" = "rm" ]; then
    case "$mode" in
      ok) exit 0 ;;
      rm-fail) echo "fake docker: volume is in use" >&2; exit 1 ;;
      *) echo "fake docker: unexpected rm" >&2; exit 1 ;;
    esac
  fi
fi
echo "fake docker: unexpected args $*" >&2
exit 1
FAKE
chmod +x "$TMP/docker"

run_case() {
  name=$1
  mode=$2
  want_exit=$3
  want_rm=$4
  want_success=$5

  printf '%s\n' "$mode" > "$TMP/mode.txt"
  : > "$TMP/calls.log"
  out=$(PATH="$TMP:$PATH" sh "$DEV_DB_SH" down 2>&1)
  rc=$?

  rm_called=0
  grep -q '^volume rm' "$TMP/calls.log" && rm_called=1

  if [ "$rc" -eq "$want_exit" ]; then
    ok "$name: exit=$rc"
  else
    fail "$name: exit=$rc (want $want_exit)"
  fi

  if grep -q '^compose' "$TMP/calls.log"; then
    ok "$name: called fake docker compose"
  else
    fail "$name: 未调用假 docker compose"
  fi
  if grep -q '^volume ls' "$TMP/calls.log"; then
    ok "$name: called fake docker volume ls"
  else
    fail "$name: 未调用假 docker volume ls"
  fi

  if grep -q '^volume inspect' "$TMP/calls.log"; then
    fail "$name: 不应再调用 docker volume inspect"
  else
    ok "$name: never uses docker volume inspect"
  fi

  if [ "$rm_called" -eq "$want_rm" ]; then
    ok "$name: volume rm called=$rm_called"
  else
    fail "$name: volume rm called=$rm_called (want $want_rm)"
  fi

  got_success=0
  printf '%s' "$out" | grep -q '已卸载' && got_success=1
  if [ "$got_success" -eq "$want_success" ]; then
    ok "$name: success message present=$got_success"
  else
    fail "$name: success message present=$got_success (want $want_success)"
  fi

  if [ "$name" = "missing" ] || [ "$name" = "partial" ]; then
    if printf '%s' "$out" | grep -q '不存在'; then
      ok "$name: reports init volume absent"
    else
      fail "$name: 缺卷/部分同名应报不存在"
    fi
    if printf '%s' "$out" | grep -q '初始化卷 kb-dev-v2-init 已删除'; then
      fail "$name: 不应报初始化卷已删除"
    else
      ok "$name: does not report init volume deleted"
    fi
  fi

  if [ "$name" = "ok" ]; then
    if printf '%s' "$out" | grep -q '初始化卷 kb-dev-v2-init 已删除'; then
      ok "$name: reports init volume deleted"
    else
      fail "$name: 存在且删除成功应报已删除"
    fi
  fi

  if [ "$want_success" -eq 0 ]; then
    if printf '%s' "$out" | grep -q '失败'; then
      ok "$name: reports failure"
    else
      fail "$name: 失败场景应报失败"
    fi
    if printf '%s' "$out" | grep -q '初始化卷 kb-dev-v2-init 已删除'; then
      fail "$name: 失败场景不应报初始化卷已删除"
    else
      ok "$name: does not report init volume deleted on failure"
    fi
  fi
}

run_case missing missing 0 0 1
run_case ok ok 0 1 1
run_case partial partial 0 0 1
run_case probe-fail probe-fail 1 0 0
run_case rm-fail rm-fail 1 1 0

if [ "$failures" -ne 0 ]; then
  echo "FAIL: $failures 项断言失败" >&2
  exit 1
fi
echo "dev-db-down.test.sh 全部通过"
exit 0
