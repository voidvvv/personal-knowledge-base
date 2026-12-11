#!/bin/sh
# v2 开发/测试专用库 kb-dev-v2（PostgreSQL 17 + pgvector，端口 5433）的启动与卸载。
# 用法（仓库根目录）：
#   sh scripts/dev-db.sh up     启动容器并等待健康，确保初始化卷与仓库脚本一致、vector 扩展存在
#   sh scripts/dev-db.sh down   卸载：删容器 + 数据卷 + 初始化卷 + 网络，不留别的
#
# 给同事的说明（起不来时先看这个）：
#   容器 kb-dev-v2 起不来（比如 Exited 127）时，先看挂载：docker inspect kb-dev-v2 的 Mounts
#   里应该是两个数据卷（kb-dev-v2-pgdata 数据、kb-dev-v2-init 初始化脚本），不应该有指向某个
#   工作树的路径。不要自己删卷：kb-dev-v2-pgdata 里是本地测试库的全部数据。拿不准就停下来问项目经理。
#
# 连接信息：localhost:5433，库 knowledge_base_dev，用户 kb_dev（见 .env.dev.example）。
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"

COMPOSE_FILE=deploy/docker-compose.dev-v2.yml
PORT=5433
CONTAINER=kb-dev-v2
IMAGE=pgvector/pgvector:pg17
INIT_VOLUME=kb-dev-v2-init
INIT_SQL=deploy/init/dev-v2-init.sql

# 端口占用探测：连接被拒=空闲；其余视为占用（同 start.sh）
port_busy() {
  netstat -an | grep -E "[:.]$PORT[[:space:]]" | grep -qi "listen"
}

# 容器健康等待：docker inspect 的健康状态轮询
wait_healthy() {
  i=0
  while [ "$i" -lt 60 ]; do
    st=$(docker inspect -f "{{.State.Health.Status}}" "$CONTAINER" 2>/dev/null || echo starting)
    if [ "$st" = "healthy" ]; then return 0; fi
    sleep 2; i=$((i+1))
  done
  return 1
}

# 确保初始化卷 kb-dev-v2-init 里有当前仓库的初始化脚本：
#   卷不存在则创建（已存在时是幂等 no-op）；先用一次性容器比对（卷挂只读 :ro，
#   sha256 与 PowerShell 版统一），一致就到此为止；不一致或缺失才用第二个一次性
#   容器（可写挂载）把工作树的 INIT_SQL 经 stdin 写进卷。
ensure_init_volume() {
  docker volume create "$INIT_VOLUME" >/dev/null
  if [ $? -ne 0 ]; then
    echo "创建初始化卷 $INIT_VOLUME 失败（Docker 没起来？）。" >&2
    exit 1
  fi
  if [ ! -f "$INIT_SQL" ]; then
    echo "当前分支没有 $INIT_SQL，无法保证初始化卷内容。" >&2
    exit 1
  fi
  # 容器侧命令写成单行：本仓库没有 .gitattributes，工作树被 CRLF 化后，
  # 多行字符串里的 \r 会让容器内的 dash 解析失败；单行字符串不受影响。
  # entrypoint 写裸名 sh（不带前导 /）：Git Bash 的 MSYS 路径转换会把 "/bin/sh"
  # 当成宿主机路径改写成 Git 安装目录，导致一次性容器起不来；裸名不受转换影响。
  cmp_out=$(docker run --rm -i --pull never \
    -v "$INIT_VOLUME:/vol:ro" \
    --entrypoint sh "$IMAGE" -c 'cat > /tmp/incoming.sql; a=$(sha256sum < /tmp/incoming.sql | cut -d" " -f1); if [ -f /vol/01-init.sql ]; then b=$(sha256sum < /vol/01-init.sql | cut -d" " -f1); else b=""; fi; if [ "$a" = "$b" ] && [ -n "$b" ]; then echo same; else echo diff; fi' < "$INIT_SQL")
  if [ $? -ne 0 ]; then
    echo "比对初始化卷内容失败，docker 报错见上。" >&2
    exit 1
  fi
  if [ "$cmp_out" = "same" ]; then
    echo "same"
    return 0
  fi
  # 拷贝容器：只有比对不一致或卷内没有脚本时才走到这里；可写挂载，字节级写入。
  docker run --rm -i --pull never \
    -v "$INIT_VOLUME:/vol" \
    --entrypoint sh "$IMAGE" -c 'cat > /vol/01-init.sql' < "$INIT_SQL"
  if [ $? -ne 0 ]; then
    echo "把初始化脚本写进卷 $INIT_VOLUME 失败，docker 报错见上。" >&2
    exit 1
  fi
  echo "copied"
}

if [ "${1:-}" = "down" ]; then
  echo "卸载 v2 测试库：删容器 $CONTAINER + 数据卷 kb-dev-v2-pgdata + 初始化卷 $INIT_VOLUME + 网络 kb-dev-v2-net…"
  docker compose -f "$COMPOSE_FILE" down -v
  if [ $? -eq 0 ]; then
    # compose 的 down -v 按「卷是否由 Compose 创建（项目标签）」过滤，而不是按
    # 「是否在 compose 文件里声明」：初始化卷由本脚本 docker volume create 预建、
    # 不带项目标签，down -v 会跳过它，必须在容器删除后显式删（它只是仓库初始化
    # 脚本的副本，随时可由 up 重建，删除无损失）。
    # 探测用 docker volume ls：卷不存在时正常返回 0 + 空输出，只有查询本身失败
    # 才返回非 0；不能用 docker volume inspect 加 2>/dev/null——查询失败会被当成
    # 缺卷，脚本会打印卸载成功（复验阻断 F1-sh）。name 过滤可能是部分匹配，下面
    # 按全名精确比对，避免同名后缀的卷被误判为存在。
    volumes=$(docker volume ls -q --filter "name=$INIT_VOLUME")
    if [ $? -ne 0 ]; then
      echo "查询初始化卷 $INIT_VOLUME 是否存在失败，未执行删除；请检查 docker 状态。" >&2
      exit 1
    fi
    if printf '%s\n' "$volumes" | tr -d '\r' | grep -Fxq "$INIT_VOLUME"; then
      docker volume rm "$INIT_VOLUME" >/dev/null
      if [ $? -ne 0 ]; then
        echo "初始化卷 $INIT_VOLUME 删除失败。" >&2
        exit 1
      fi
      echo "初始化卷 $INIT_VOLUME 已删除。"
    else
      echo "初始化卷 $INIT_VOLUME 不存在，跳过删除。"
    fi
    echo "已卸载：容器、数据卷、网络均已删除。"
  else
    echo "卸载失败，请检查 docker 状态。" >&2
    exit 1
  fi
  exit 0
fi

if ! command -v docker >/dev/null 2>&1; then
  echo "缺少 docker（Docker Desktop 未安装或未启动）。" >&2
  exit 1
fi

if [ "${1:-}" != "up" ]; then
  echo "用法: sh scripts/dev-db.sh up | down" >&2
  exit 2
fi

if port_busy; then
  st=$(docker inspect -f "{{.State.Health.Status}}" "$CONTAINER" 2>/dev/null || echo missing)
  if [ "$st" = "healthy" ]; then
    echo "$CONTAINER 已在运行且健康（端口 $PORT），无需重复启动。"
    exit 0
  fi
  echo "端口 $PORT 已被其他进程占用（容器未健康或非本容器）。"
  echo "处理：释放端口，或改 deploy/docker-compose.dev-v2.yml 端口映射并同步改 .env.dev 的 DB_PORT。" >&2
  exit 1
fi

echo "1/4 确保初始化卷 $INIT_VOLUME 与当前仓库脚本一致…"
ensure_init_volume
echo "  （same=卷内已是当前脚本，无需更新；copied=已把仓库脚本拷入卷）"
echo "2/4 启动 $CONTAINER（PostgreSQL 17 + pgvector，端口 $PORT）…"
docker compose -f "$COMPOSE_FILE" up -d
if [ $? -ne 0 ]; then echo "容器启动失败，详见上方 docker 报错。" >&2; exit 1; fi
if ! wait_healthy; then
  echo "容器未在 120 秒内变为 healthy，docker logs $CONTAINER 查看日志。" >&2
  exit 1
fi
echo "3/4 容器已健康，确保 vector 扩展存在…"
docker exec "$CONTAINER" psql -U kb_dev -d knowledge_base_dev -c "CREATE EXTENSION IF NOT EXISTS vector;" >/dev/null
echo "4/4 就绪：localhost:$PORT / 库 knowledge_base_dev / 用户 kb_dev"
echo "  后端连接用仓库根目录的 .env.dev（复制 .env.dev.example，值一致）。"
