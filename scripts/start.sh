#!/bin/sh
# 个人知识库 一键启动（数据库 + 后端 + 前端）
# 用法（仓库根目录）：
#   sh scripts/start.sh            # 需要密钥在环境里（DEEPSEEK_API_KEY / ZAI_API_KEY）
#   sh scripts/start.sh --mock     # 无密钥 mock 模式
#   sh scripts/start.sh stop       # 停止后台的后端与前端
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"

if ! command -v docker >/dev/null 2>&1 || ! command -v java >/dev/null 2>&1 || ! command -v node >/dev/null 2>&1; then
  echo "缺少前置依赖：docker / java / node 之一不在 PATH（Node 24.x >= 24.15）。" >&2
  exit 1
fi

MOCK=0
if [ "${1:-}" = "--mock" ]; then
  MOCK=1
elif [ "${1:-}" = "stop" ]; then
  for f in backend/backend.pid frontend/frontend.pid; do
    if [ -f "$f" ]; then
      kill "$(cat "$f")" 2>/dev/null || true
      rm -f "$f"
    fi
  done
  echo "已请求停止后端与前端（数据库仍在：docker compose -f deploy/docker-compose.yml down 可停止）。"
  exit 0
fi

if [ ! -f .env ]; then
  echo "仓库根目录缺 .env（Docker Compose 用）。请先复制 .env.example 为 .env 并填写数据库账号密码。" >&2
  exit 1
fi

echo "1/4 启动数据库…"
docker compose --env-file .env -f deploy/docker-compose.yml up -d || exit 1

echo "2/4 准备环境变量（.env → 进程环境；空值不覆盖已有真实值）…"
while IFS='=' read -r k v; do
  case "$k" in ''|\#*) continue ;; esac
  [ -z "$v" ] && continue
  export "$k=$v"
done < .env
if [ "$MOCK" = "1" ]; then
  export SPRING_PROFILES_ACTIVE=mock
elif [ -z "${DEEPSEEK_API_KEY:-}" ] || [ -z "${ZAI_API_KEY:-}" ]; then
  echo "未找到 DEEPSEEK_API_KEY / ZAI_API_KEY。请在环境里提供，或用 --mock 以无密钥模式启动。" >&2
  exit 1
fi

echo "3/4 启动后端（后台，日志 backend/backend.log）…"
cd backend
if [ "$MOCK" = "1" ]; then
  nohup ./mvnw spring-boot:run -Dspring-boot.run.profiles=mock > backend.log 2>&1 &
else
  nohup ./mvnw spring-boot:run > backend.log 2>&1 &
fi
echo $! > backend.pid
cd ..

echo "4/4 启动前端（后台，日志 frontend/frontend.log）…"
cd frontend
if [ ! -d node_modules ]; then
  corepack pnpm install
fi
nohup corepack pnpm dev > frontend.log 2>&1 &
echo $! > frontend.pid
cd ..

wait_http() {
  url="$1"; what="$2"; timeout="$3"; start=$(date +%s)
  while :; do
    if curl -sf -m 2 -o /dev/null "$url"; then
      echo "  $what 就绪"
      return 0
    fi
    now=$(date +%s)
    if [ $((now - start)) -ge "$timeout" ]; then
      echo "  $what 未就绪（等待 ${timeout}s 超时）：$url；日志见 backend/backend.log 或 frontend/frontend.log" >&2
      return 1
    fi
    sleep 1
  done
}

wait_http "http://localhost:8080/actuator/health" "后端" 300
wait_http "http://localhost:5173" "前端" 120
echo ""
echo "全部就绪："
echo "  前端  http://localhost:5173"
echo "  后端  http://localhost:8080/actuator/health"
echo "停止：sh scripts/start.sh stop；数据库：docker compose -f deploy/docker-compose.yml down"
