#!/bin/bash
# mini-writer 一键编译并启动（单进程：REST + SSE 写作 Agent，端口 8081）。
# 由 ops-pro 运维控制台纳管（bash run.sh 启动 / 端口探测判活）。
# DeepSeek Key 从仓库外或本目录 .apikey 读取，不落命令行明文。
set -e
cd "$(dirname "$0")"

export JAVA_HOME="$(/usr/libexec/java_home 2>/dev/null || echo "$JAVA_HOME")"
echo "JAVA_HOME=$JAVA_HOME"

mkdir -p run logs workspace

PORT="${MINI_PORT:-8081}"
PIDF="run/mini-writer-$PORT.pid"
LOGF="logs/mini-writer-$PORT.log"

# 注入 API Key：优先环境变量，其次 .apikey 文件（chmod 600，已 gitignore）
if [ -z "$DEEPSEEK_API_KEY" ] && [ -f .apikey ]; then
  DEEPSEEK_API_KEY="$(tr -d '[:space:]' < .apikey)"
fi
export DEEPSEEK_API_KEY
if [ -z "$DEEPSEEK_API_KEY" ]; then
  echo "!! 未配置 DEEPSEEK_API_KEY（环境变量或 .apikey 文件），写作功能将不可用"
fi

if [ -f "$PIDF" ] && kill -0 "$(cat "$PIDF")" 2>/dev/null; then
  echo "==> mini-writer:$PORT 已在运行 (pid $(cat "$PIDF"))，如需重启请先 ./stop.sh"
  exit 0
fi

if [ "$1" != "--no-build" ]; then
  echo "==> 编译打包（Maven Wrapper）..."
  ./mvnw package -DskipTests -q
fi

JAR="$(ls target/mini-writer-*.jar 2>/dev/null | grep -v '\.original$' | head -1)"
if [ -z "$JAR" ]; then
  echo "!! 未找到可执行 jar，请先 ./mvnw package -DskipTests"
  exit 1
fi

nohup "$JAVA_HOME/bin/java" -jar "$JAR" --server.port="$PORT" > "$LOGF" 2>&1 &
pid=$!
echo "$pid" > "$PIDF"
echo "==> 启动 mini-writer:$PORT (pid $pid)"

for ((i=0; i<90; i++)); do
  if curl -sf -o /dev/null --max-time 2 "http://127.0.0.1:$PORT/api/state"; then
    echo "==> mini-writer 就绪"
    echo "==> 首页: http://127.0.0.1:$PORT/"
    exit 0
  fi
  sleep 1
done
echo "!! mini-writer 在 90s 内未就绪，查看 $LOGF"
exit 1