#!/bin/bash
# 多人实时音频端到端延迟测试（macOS，Fabric 开发环境）：本机一个专用服务器 + 两个开发客户端，全自动。
#
#   tools/mp_latency_run.sh <输出目录> [发送端秒数=80] [给接收端的额外 -D 参数 ...]
#   例：tools/mp_latency_run.sh /tmp/mp1 80
#       tools/mp_latency_run.sh /tmp/mp2 80 -Driffcraft.test.netJitterMs=40
#       MODE=loopback tools/mp_latency_run.sh /tmp/mp3 80     # 单客户端回环（服务器 -Driffcraft.test.loopback=true）
#       MASTER=0 MODE=loopback tools/mp_latency_run.sh /tmp/mp4 80   # 客户端主音量 0（检测仍然有效）
#
# 流程：run-mac.sh 编译并导出运行类路径 → 在 run-fabric/ 启动服务器（stdin 走 FIFO）→ 启动接收端 RcReceiver
# → 启动发送端 RcSender（都用 --quickPlayMultiplayer localhost:25565）→ 服务器控制台给发送端拨片 + 木吉他、
# 把接收端传送到发送端旁边 → 发送端到时间自己退出，接收端没再收到咔哒 6 秒后自己退出 → 服务器 stop → 分析。
# 客户端的游戏目录在 <输出目录>/sender、<输出目录>/receiver（不碰 run-fabric 的客户端配置）。
set -u
REPO="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:?usage: mp_latency_run.sh <outdir> [senderSec] [receiver -D...]}"
DUR="${2:-80}"
shift; [ $# -gt 0 ] && shift
RX_EXTRA=("$@")
PORT=25565
MODE="${MODE:-two}"   # two | loopback
SERVER_EXTRA=()
[ "$MODE" = loopback ] && SERVER_EXTRA=(-Driffcraft.test.loopback=true)
JAVA="$HOME/.jdks/jdk-21.0.13.1+2/Contents/Home/bin/java"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
log() { echo "[mp-run $(date +%H:%M:%S)] $*"; }

if lsof -nP -iTCP:$PORT -sTCP:LISTEN >/dev/null 2>&1; then
    log "port $PORT is busy:"; lsof -nP -iTCP:$PORT -sTCP:LISTEN; exit 1
fi

# 1) 编译 + 导出类路径
log "building + dumping classpath"
(cd "$REPO" && ./run-mac.sh --init-script "$REPO/tools/mp_latency_dump.gradle" -PmpDumpDir="$OUT" \
    :fabric:runClient :fabric:runServer --console=plain -x :neoforge:downloadAssets) > "$OUT/build.log" 2>&1 \
    || { log "build failed, see $OUT/build.log"; tail -20 "$OUT/build.log"; exit 1; }
(cd "$REPO" && ./run-mac.sh --stop) >/dev/null 2>&1   # 释放 Gradle 守护进程的内存（这台机器 8 GB）

ARCH=(-Darchitectury.main.class="$REPO/fabric/.gradle/architectury/.main_class"
      -Darchitectury.properties="$REPO/fabric/.gradle/architectury/.properties"
      -Darchitectury.runtime.transformer="$REPO/fabric/.gradle/architectury/.transforms"
      -Dfabric.dli.config="$REPO/fabric/.gradle/loom-cache/launch.cfg"
      -Djdk.attach.allowAttachSelf=true
      -javaagent:"$REPO/.gradle/architectury/architectury-transformer-agent.jar"
      -Dfile.encoding=UTF-8)

PIDS=()
cleanup() {
    [ ${#PIDS[@]} -eq 0 ] && return
    for p in "${PIDS[@]}"; do kill "$p" 2>/dev/null; done
    sleep 2
    for p in "${PIDS[@]}"; do kill -9 "$p" 2>/dev/null; done
}
trap cleanup EXIT

wait_for() {   # wait_for <file> <pattern> <seconds>
    local i
    for ((i = 0; i < $3; i++)); do
        grep -q "$2" "$1" 2>/dev/null && return 0
        sleep 1
    done
    return 1
}

# 2) 服务器（run-fabric：EULA 已由用户为本地开发服务器同意，online-mode=false）
rm -f "$OUT/server.in"; mkfifo "$OUT/server.in"
(cd "$REPO/run-fabric" && exec "$JAVA" -Xmx1g "${ARCH[@]}" ${SERVER_EXTRA[@]+"${SERVER_EXTRA[@]}"} -Dfabric.dli.env=server \
    -Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotServer \
    -cp "$(cat "$OUT/fabric-runServer.cp")" dev.architectury.transformer.TransformerRuntime --nogui \
    < "$OUT/server.in" > "$OUT/server.log" 2>&1) &
SERVER=$!; PIDS+=($SERVER)
exec 3> "$OUT/server.in"
say() { log "server> $*"; echo "$*" >&3; }
log "server pid $SERVER, waiting for Done"
wait_for "$OUT/server.log" "Done (" 300 || { log "server did not start"; tail -30 "$OUT/server.log"; exit 1; }
say "difficulty peaceful"; say "gamerule doDaylightCycle false"; say "gamerule doWeatherCycle false"
say "time set noon"; say "weather clear"

client() {   # client <name> <role> <extra -D...>
    local name=$1 role=$2; shift 2
    local dir="$OUT/$role"
    mkdir -p "$dir"
    sed -e 's/^pauseOnLostFocus:.*/pauseOnLostFocus:false/' -e 's/^renderDistance:.*/renderDistance:4/' \
        -e 's/^maxFps:.*/maxFps:60/' -e 's/^soundCategory_music:.*/soundCategory_music:0.0/' \
        -e "s/^soundCategory_master:.*/soundCategory_master:${MASTER:-1.0}/" \
        -e 's/^tutorialStep:.*/tutorialStep:none/' -e 's/^skipMultiplayerWarning:.*/skipMultiplayerWarning:true/' \
        "$REPO/run-fabric/options.txt" > "$dir/options.txt"
    (cd "$dir" && exec "$JAVA" -Xmx1200m -XstartOnFirstThread "${ARCH[@]}" -Dfabric.dli.env=client \
        -Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient \
        -Driffcraft.test.role="$role" "$@" \
        -cp "$(cat "$OUT/fabric-runClient.cp")" dev.architectury.transformer.TransformerRuntime \
        --username "$name" --gameDir "$dir" --quickPlayMultiplayer "localhost:$PORT" > "$dir/stdout.log" 2>&1) &
    echo $!
}

if [ "$MODE" = loopback ]; then
    TX_PID=$(client RcSender loopback -Driffcraft.test.durationSec="$DUR" ${RX_EXTRA[@]+"${RX_EXTRA[@]}"})
    PIDS+=($TX_PID); log "loopback client pid $TX_PID"
    wait_for "$OUT/server.log" "RcSender joined the game" 300 || { log "client did not join"; exit 1; }
    sleep 3
    say "item replace entity RcSender weapon.mainhand with riffcraft:pick"
    say "item replace entity RcSender weapon.offhand with riffcraft:guitar_md28"
    log "running ~${DUR}s"
    for ((i = 0; i < DUR + 180; i++)); do kill -0 "$TX_PID" 2>/dev/null || break; sleep 1; done
    kill -0 "$TX_PID" 2>/dev/null && { log "client still running, killing"; kill "$TX_PID"; }
    RX_PID=""
else
# 3) 接收端先进
RX_PID=$(client RcReceiver receiver -Driffcraft.test.idleQuitSec=6 -Driffcraft.test.durationSec=$((DUR + 300)) ${RX_EXTRA[@]+"${RX_EXTRA[@]}"})
PIDS+=($RX_PID); log "receiver pid $RX_PID"
wait_for "$OUT/server.log" "RcReceiver joined the game" 300 || { log "receiver did not join"; exit 1; }

# 4) 发送端
TX_PID=$(client RcSender sender -Driffcraft.test.durationSec="$DUR")
PIDS+=($TX_PID); log "sender pid $TX_PID"
wait_for "$OUT/server.log" "RcSender joined the game" 300 || { log "sender did not join"; exit 1; }
sleep 3
say "item replace entity RcSender weapon.mainhand with riffcraft:pick"
say "item replace entity RcSender weapon.offhand with riffcraft:guitar_md28"
say "execute at RcSender run tp RcReceiver ~1 ~ ~"

# 5) 等两个客户端自己退出
log "running ~${DUR}s"
for ((i = 0; i < DUR + 180; i++)); do kill -0 "$TX_PID" 2>/dev/null || break; sleep 1; done
kill -0 "$TX_PID" 2>/dev/null && { log "sender still running, killing"; kill "$TX_PID"; }
for ((i = 0; i < 90; i++)); do kill -0 "$RX_PID" 2>/dev/null || break; sleep 1; done
kill -0 "$RX_PID" 2>/dev/null && { log "receiver still running, killing"; kill "$RX_PID"; }
fi
say "stop"
exec 3>&-   # 关掉控制台输入（EOF），服务器存完档就退出
for ((i = 0; i < 60; i++)); do kill -0 "$SERVER" 2>/dev/null || break; sleep 1; done
if kill -0 "$SERVER" 2>/dev/null; then
    log "server still alive 60 s after stop (thread dump -> server-jstack.txt; cleanup will kill it)"
    "$(dirname "$JAVA")/jstack" "$SERVER" > "$OUT/server-jstack.txt" 2>&1
else
    log "server exited"
fi
rm -f "$OUT/server.in"

# 6) 分析
log "analysis:"
if [ "$MODE" = loopback ]; then
    python3 "$REPO/tools/mp_latency.py" "$OUT/loopback/logs/latest.log" | tee "$OUT/result.txt"
else
    python3 "$REPO/tools/mp_latency.py" "$OUT/sender/logs/latest.log" "$OUT/receiver/logs/latest.log" | tee "$OUT/result.txt"
fi
