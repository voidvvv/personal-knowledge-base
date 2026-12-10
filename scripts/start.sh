#!/bin/sh
# 个人知识库 一键启动（数据库 + 后端 + 前端）
# 用法（仓库根目录）：
#   sh scripts/start.sh            # 需要密钥在环境里（DEEPSEEK_API_KEY / ZAI_API_KEY）
#   sh scripts/start.sh --mock     # 无密钥 mock 模式
#   sh scripts/start.sh --lan      # 局域网验收模式：库用本地测试库 kb-dev-v2（5433），
#                                  # 前端监听局域网（vite --host），打印手机访问地址
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"

BACKEND_PORT=8080
FRONTEND_PORT=5173

# 端口占用探测：curl 连 127.0.0.1:port，连接被拒（退出码 7）= 空闲；其余一律视为占用
port_busy() {
  if command -v netstat >/dev/null 2>&1; then
    netstat -an | grep -E "[:.]$1[[:space:]]" | grep -qi "listen"
  elif command -v lsof >/dev/null 2>&1; then
    lsof -nP -iTCP:"$1" -sTCP:LISTEN >/dev/null 2>&1
  else
    return 1
  fi
}

# 从 .env 读单个变量的值（找不到或为空输出空串）
dotenv_value() {
  while IFS='=' read -r k v; do
    case "$k" in ''|\#*) continue ;; esac
    if [ "$k" = "$1" ]; then
      printf '%s' "$v"
      return 0
    fi
  done < .env
}

# DB_HOST 是否本机地址：空值按本机算；只有 localhost / 127.0.0.1 / ::1 算本机
is_local_db_host() {
  case "$1" in
    ''|localhost|127.0.0.1|::1) return 0 ;;
    *) return 1 ;;
  esac
}

# DB_HOST 取值顺序与 docker compose 一致：先进程环境变量（有值就用它），没有再读 .env；两边都没有返回空串
resolve_db_host() {
  if [ -n "${DB_HOST:-}" ]; then
    printf '%s' "$DB_HOST"
  else
    dotenv_value DB_HOST
  fi
}

# 按进程树终止：先递归终止子进程，再终止自身；每一步失败都不报错
kill_tree() {
  target=$1
  [ -n "${target:-}" ] || return 0
  children=$(ps -eo pid=,ppid= 2>/dev/null | awk -v t="$target" '$2==t {print $1}')
  for c in $children; do
    kill_tree "$c"
  done
  kill "$target" 2>/dev/null || true
}

# 停止单个服务：pid 文件（进程树）→ 端口探测兜底（Windows 用 netstat+taskkill，Unix 用 lsof）
stop_one() {
  name=$1; pidfile=$2; port=$3
  pid=""
  if [ -f "$pidfile" ]; then
    pid=$(cat "$pidfile" 2>/dev/null || true)
  fi
  if [ -n "$pid" ]; then
    echo "  停止 $name（pid $pid，含子进程）…"
    kill_tree "$pid"
  fi
  rm -f "$pidfile"
  if port_busy "$port"; then
    case "$(uname -s)" in
      MINGW*|MSYS*|CYGWIN*)
        for orphan in $(netstat -ano | grep -E "[:.]$port[[:space:]]" | grep -i "LISTENING" | awk '{print $NF}' | sort -u); do
          echo "  $name 端口 $port 仍有进程监听（pid $orphan），强制结束"
          taskkill //F //T //PID "$orphan" >/dev/null 2>&1 || true
        done
        ;;
      *)
        for orphan in $(lsof -ti "tcp:$port" 2>/dev/null); do
          echo "  $name 端口 $port 仍有进程监听（pid $orphan），终止"
          kill "$orphan" 2>/dev/null || true
        done
        ;;
    esac
  fi
}

if [ "${1:-}" = "stop" ]; then
  echo "停止后端与前端…"
  stop_one "后端" "backend/backend.pid" "$BACKEND_PORT"
  stop_one "前端" "backend/frontend.pid" "$FRONTEND_PORT"
  if port_busy "$BACKEND_PORT" || port_busy "$FRONTEND_PORT"; then
    echo "  注意：仍有端口未释放，可能有第三方进程占用，请人工确认。" >&2
  fi
  echo "已停止后端与前端（数据库容器本脚本未动；要停哪个库，见当初启动模式末行的停止提示）。"
  exit 0
fi

# 取电脑当前的局域网 IPv4（--lan 模式打印手机访问地址用）。
# 主路：PowerShell 建 UDP socket“连接”外部地址（不实际发包），系统按路由表选出
# 将用于外发的网卡，读其本地端点地址——不依赖 ipconfig 的本地化输出；
# 备路：ipconfig 输出里挑私有网段的 IPv4（排除环回、APIPA、掩码）。
detect_lan_ipv4() {
  lan_ip=$(powershell.exe -NoProfile -Command \
    "(New-Object Net.Sockets.UdpClient('8.8.8.8',53)).Client.LocalEndPoint.Address.ToString()" 2>/dev/null | tr -d '\r')
  case "$lan_ip" in
    192.168.*|10.*|172.1[6-9].*|172.2[0-9].*|172.3[01].*) printf '%s' "$lan_ip"; return 0 ;;
  esac
  lan_ip=$(ipconfig 2>/dev/null | grep -Eo '([0-9]{1,3}\.){3}[0-9]{1,3}' | \
    grep -Ev '^(127\.|169\.254\.|0\.|255\.)' | grep -E '^(192\.168\.|10\.|172\.(1[6-9]|2[0-9]|3[01])\.)' | head -n 1)
  case "$lan_ip" in
    192.168.*|10.*|172.1[6-9].*|172.2[0-9].*|172.3[01].*) printf '%s' "$lan_ip"; return 0 ;;
  esac
  return 1
}
MOCK=0
LAN_MODE=0
case "${1:-}" in
  --mock) MOCK=1 ;;
  --lan) LAN_MODE=1 ;;
esac

if ! command -v docker >/dev/null 2>&1 || ! command -v java >/dev/null 2>&1 \
   || ! command -v node >/dev/null 2>&1 || ! command -v corepack >/dev/null 2>&1 \
   || ! command -v curl >/dev/null 2>&1; then
  echo "缺少前置依赖：docker / java / node / corepack / curl 之一不在 PATH（Node 24.x >= 24.15，pnpm 用 corepack 启用）。" >&2
  exit 1
fi

# 启动前探测端口：被占用就明确报错并给出处理办法，绝不带病启动（避免探到旧实例误报就绪）
if port_busy "$BACKEND_PORT"; then
  echo "端口 $BACKEND_PORT 已被占用（很可能是旧的后端实例）。" >&2
  echo "  处理：Windows 在 Git Bash 里执行 sh scripts/start.sh stop，或 netstat -ano | findstr :$BACKEND_PORT 找到 PID 后 taskkill /F /PID <pid>；" >&2
  echo "        也可改 SERVER_PORT 并同步改 frontend/vite.config.ts 的代理目标。" >&2
  exit 1
fi
if port_busy "$FRONTEND_PORT"; then
  echo "端口 $FRONTEND_PORT 已被占用（很可能是旧的前端实例）。" >&2
  echo "  处理：sh scripts/start.sh stop；或 netstat -ano | findstr :$FRONTEND_PORT 找到 PID 后 taskkill /F /PID <pid>。" >&2
  exit 1
fi

if [ ! -f .env ] ; then
  echo "仓库根目录缺 .env（Docker Compose 用）。请先复制 .env.example 为 .env 并填写数据库账号密码。" >&2
  exit 1
fi

db_host=$(resolve_db_host)
DB_STARTED=0
if [ "$LAN_MODE" = "1" ]; then
  echo "1/4 启动本地测试库 kb-dev-v2（5433）…"
  sh scripts/dev-db.sh up || exit 1
  DB_STARTED=1
elif is_local_db_host "$db_host"; then
  echo "1/4 启动数据库…"
  docker compose --env-file .env -f deploy/docker-compose.yml up -d || exit 1
  DB_STARTED=1
else
  echo "1/4 使用外部数据库，跳过本地数据库容器（主机：$db_host）"
fi

echo "2/4 准备环境变量（.env → 进程环境；空值不覆盖已有真实值）…"
while IFS='=' read -r k v; do
  case "$k" in ''|\#*) continue ;; esac
  [ -z "$v" ] && continue
  export "$k=$v"
done < .env

if [ "$LAN_MODE" = "1" ]; then
  db_src=.env.dev
  [ -f "$db_src" ] || db_src=.env.dev.example
  echo "2/4 局域网验收模式：数据库改连 kb-dev-v2（连接参数取自 $db_src）"
  while IFS='=' read -r k v; do
    v=${v%$'\r'}
    case "$k" in DB_HOST|DB_PORT|DB_NAME|DB_USER|DB_PASSWORD) export "$k=$v" ;; esac
  done < "$db_src"
  # F1 评审修改批（2026-12-10）：跨站写校验拒绝局域网来源的写请求（手机保存备忘的 POST 会 403）。
  # 局域网模式按后端既有的 CORS_ALLOWED_ORIGINS 配置放行：本机来源 + 当时的局域网地址。
  lan_ip_pre=$(detect_lan_ipv4) || lan_ip_pre=
  if [ -n "$lan_ip_pre" ]; then
    export CORS_ALLOWED_ORIGINS="http://localhost:5173,http://127.0.0.1:5173,http://${lan_ip_pre}:5173"
    echo "  跨站写放行来源：CORS_ALLOWED_ORIGINS 含 http://${lan_ip_pre}:5173"
  else
    echo "  注意：取局域网地址失败，手机来源的写请求（保存备忘）会被拒绝；重跑脚本或手工设 CORS_ALLOWED_ORIGINS。" >&2
  fi
fi

if [ "$MOCK" = "1" ]; then
  export SPRING_PROFILES_ACTIVE=mock
elif [ -z "${DEEPSEEK_API_KEY:-}" ] || [ -z "${ZAI_API_KEY:-}" ]; then
  echo "未找到 DEEPSEEK_API_KEY / ZAI_API_KEY。请在环境里提供，或用 --mock 以无密钥 mock 模式启动。" >&2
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
if [ "$LAN_MODE" = "1" ]; then
  nohup corepack pnpm dev --host > frontend.log 2>&1 &
else
  nohup corepack pnpm dev > frontend.log 2>&1 &
fi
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
echo "停止：sh scripts/start.sh stop。"
if [ "$LAN_MODE" = "1" ]; then
  echo "数据库：局域网模式连的是本地测试库 kb-dev-v2（5433），按约定保留运行（不停止）；要卸载：sh scripts/dev-db.sh down（PowerShell：dev-db.ps1 -Mode down）。"
elif [ "$DB_STARTED" = "1" ]; then
  echo "数据库：docker compose -f deploy/docker-compose.yml down 可停止。"
else
  echo "数据库：本模式未起数据库容器（连接的是外部数据库），无需停库。"
fi
if [ "$LAN_MODE" = "1" ]; then
  if lan_ip=$(detect_lan_ipv4); then
    echo "  手机请访问：http://$lan_ip:5173"
  else
    echo "  手机请访问：http://<电脑的局域网 IPv4>:5173（自动取址失败，用 ipconfig 查）"
  fi
fi
