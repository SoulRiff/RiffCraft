#!/bin/bash
# 界面截图冒烟（macOS，Fabric 开发环境）：本机一个专用服务器 + 一个开发客户端，全自动拍录音台、刻录机、设置向导、效果器、音箱、效果器板界面的 60 张截图。
#
#   tools/ui_shots_run.sh <输出目录>
#   例：tools/ui_shots_run.sh /tmp/ui1
#
# 流程（仿照 tools/mp_latency_run.sh）：run-mac.sh 编译并导出运行类路径 → 在 run/ 启动服务器（EULA 已由用户为本地开发服务器同意，
# online-mode=false；世界放在 <输出目录>/universe，不碰 run/world）→ 启动客户端 RcShots（-Driffcraft.test.role=sender
# -Driffcraft.test.shots=true，窗口 1280 × 720（环境变量 SHOT_W、SHOT_H 可改，高分屏上 427 × 240 是最小界面；SHOT_LANG=en_us 拍英文），游戏目录 <输出目录>/client）→ 客户端按 ScreenShots.plan() 拍完自己退出
# → 服务器 stop → 把 ui-*.png 复制到 docs/preview/。期望客户端日志有 "[rc-test] shots ok 62"。
set -u
REPO="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:?usage: ui_shots_run.sh <outdir>}"
PORT=25565
EXPECT=62
JAVA="$HOME/.jdks/jdk-21.0.13.1+2/Contents/Home/bin/java"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
log() { echo "[ui-shots $(date +%H:%M:%S)] $*"; }

if lsof -nP -iTCP:$PORT -sTCP:LISTEN >/dev/null 2>&1; then
    log "port $PORT is busy:"; lsof -nP -iTCP:$PORT -sTCP:LISTEN; exit 1
fi
[ -f "$REPO/run/eula.txt" ] || { log "run/eula.txt missing (not creating one)"; exit 1; }

# 1) 编译 + 导出类路径
log "building + dumping classpath"
(cd "$REPO" && ./run-mac.sh --init-script "$REPO/tools/mp_latency_dump.gradle" -PmpDumpDir="$OUT" \
    :fabric:runClient :fabric:runServer --console=plain -x :neoforge:downloadAssets) > "$OUT/build.log" 2>&1 \
    || { log "build failed, see $OUT/build.log"; tail -20 "$OUT/build.log"; exit 1; }
(cd "$REPO" && ./run-mac.sh --stop) >/dev/null 2>&1   # 释放 Gradle 守护进程的内存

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

# 2) 服务器（cwd = run/：用那里已经同意的 EULA 和 online-mode=false；世界在输出目录里）
rm -f "$OUT/server.in"; mkfifo "$OUT/server.in"
mkdir -p "$OUT/universe"
(cd "$REPO/run" && exec "$JAVA" -Xmx1g "${ARCH[@]}" -Dfabric.dli.env=server \
    -Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotServer \
    -cp "$(cat "$OUT/fabric-runServer.cp")" dev.architectury.transformer.TransformerRuntime --nogui \
    --universe "$OUT/universe" --world shots \
    < "$OUT/server.in" > "$OUT/server.log" 2>&1) &
SERVER=$!; PIDS+=($SERVER)
exec 3> "$OUT/server.in"
say() { log "server> $*"; echo "$*" >&3; }
log "server pid $SERVER, waiting for Done"
wait_for "$OUT/server.log" "Done (" 300 || { log "server did not start"; tail -30 "$OUT/server.log"; exit 1; }
say "difficulty peaceful"; say "gamerule doDaylightCycle false"; say "gamerule doWeatherCycle false"
say "time set noon"; say "weather clear"

# 3) 客户端
DIR="$OUT/client"
mkdir -p "$DIR"
OPTS="$REPO/run-fabric/options.txt"
if [ -f "$OPTS" ]; then
    sed -e 's/^pauseOnLostFocus:.*/pauseOnLostFocus:false/' -e 's/^renderDistance:.*/renderDistance:4/' \
        -e 's/^maxFps:.*/maxFps:60/' -e 's/^soundCategory_master:.*/soundCategory_master:0.0/' \
        -e 's/^tutorialStep:.*/tutorialStep:none/' -e 's/^skipMultiplayerWarning:.*/skipMultiplayerWarning:true/' \
        -e "s/^lang:.*/lang:${SHOT_LANG:-zh_cn}/" -e 's/^hideGui:.*/hideGui:false/' "$OPTS" > "$DIR/options.txt"
else
    printf 'pauseOnLostFocus:false\nrenderDistance:4\nmaxFps:60\nsoundCategory_master:0.0\ntutorialStep:none\nskipMultiplayerWarning:true\nlang:%s\nonboardAccessibility:false\n' "${SHOT_LANG:-zh_cn}" > "$DIR/options.txt"
fi
(cd "$DIR" && exec "$JAVA" -Xmx1200m -XstartOnFirstThread "${ARCH[@]}" -Dfabric.dli.env=client \
    -Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient \
    -Driffcraft.test.role=sender -Driffcraft.test.shots=true \
    -cp "$(cat "$OUT/fabric-runClient.cp")" dev.architectury.transformer.TransformerRuntime \
    --username RcShots --gameDir "$DIR" --width "${SHOT_W:-1280}" --height "${SHOT_H:-720}" \
    --quickPlayMultiplayer "localhost:$PORT" > "$DIR/stdout.log" 2>&1) &
CLIENT=$!; PIDS+=($CLIENT)
log "client pid $CLIENT"
wait_for "$OUT/server.log" "RcShots joined the game" 300 || { log "client did not join"; tail -30 "$DIR/stdout.log"; exit 1; }
for ((i = 0; i < 300; i++)); do kill -0 "$CLIENT" 2>/dev/null || break; sleep 1; done
kill -0 "$CLIENT" 2>/dev/null && { log "client still running, killing"; kill "$CLIENT"; }

say "stop"
exec 3>&-
for ((i = 0; i < 60; i++)); do kill -0 "$SERVER" 2>/dev/null || break; sleep 1; done
kill -0 "$SERVER" 2>/dev/null && log "server still alive 60 s after stop (cleanup will kill it)" || log "server exited"
rm -f "$OUT/server.in"

# 4) 结果
LOGF="$DIR/logs/latest.log"
grep "\[rc-test\] shots" "$LOGF" | tail -3
N=$(ls "$DIR/screenshots"/ui-*.png 2>/dev/null | wc -l | tr -d ' ')
log "$N screenshots in $DIR/screenshots"
if [ "$N" -gt 0 ]; then
    mkdir -p "$REPO/docs/preview"
    cp "$DIR/screenshots"/ui-*.png "$REPO/docs/preview/"
    log "copied to docs/preview/"
fi
grep -q "\[rc-test\] shots ok $EXPECT" "$LOGF" && [ "$N" -eq "$EXPECT" ] && { log "OK"; exit 0; }
log "FAILED (expected $EXPECT shots)"; exit 1
