#!/bin/sh
# v2 开发/测试专用库 kb-dev-v2（PostgreSQL 17 + pgvector，端口 5433）的启动与卸载。
# 用法（仓库根目录）：
#   sh scripts/dev-db.sh up     启动容器并等待健康，确保 vector 扩展存在
#   sh scripts/dev-db.sh down   卸载：删容器 + 数据卷 + 网络，不留别的
# 连接信息：localhost:5433，库 knowledge_base_dev，用户 kb_dev（见 .env.dev.example）。
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"

COMPOSE_FILE=deploy/docker-compose.dev-v2.yml
PORT=5433
CONTAINER=kb-dev-v2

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

if [ "${1:-}" = "down" ]; then
  echo "卸载 v2 测试库：删容器 $CONTAINER + 卷 kb-dev-v2-pgdata + 网络 kb-dev-v2-net…"
  docker compose -f "$COMPOSE_FILE" down -v
  if [ $? -eq 0 ]; then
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

echo "1/3 启动 $CONTAINER（PostgreSQL 17 + pgvector，端口 $PORT）…"
docker compose -f "$COMPOSE_FILE" up -d
if [ $? -ne 0 ]; then echo "容器启动失败，详见上方 docker 报错。" >&2; exit 1; fi
if ! wait_healthy; then
  echo "容器未在 120 秒内变为 healthy，docker logs $CONTAINER 查看日志。" >&2
  exit 1
fi
echo "2/3 容器已健康，确保 vector 扩展存在…"
docker exec "$CONTAINER" psql -U kb_dev -d knowledge_base_dev -c "CREATE EXTENSION IF NOT EXISTS vector;" >/dev/null
echo "3/3 就绪：localhost:$PORT / 库 knowledge_base_dev / 用户 kb_dev"
echo "  后端连接用仓库根目录的 .env.dev（复制 .env.dev.example，值一致）。"
