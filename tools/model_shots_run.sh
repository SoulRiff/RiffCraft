#!/bin/bash
# 模型在游戏里的截图（macOS，Fabric 开发环境，见 ModelShots.java）：
#   tools/model_shots_run.sh <输出目录> <场景脚本> [资源目录]
# 场景脚本每行：普通文字 = 服务器命令；"shot 名字 视角 秒数" = 截一张图；"wait 秒数" = 等（例如刚传送、区块还没加载）。
# 环境变量 ROLE=sender：主手拨片 + 副手上了弦的吉他时自动开始弹（合成信号，不用声卡输入）。
# 资源目录（里面有 assets/）给了就打成资源包加载，用来看还没合并的模型。
set -u
REPO="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:?outdir}"; SCENE="${2:?scene file}"; RES="${3:-}"
JAVA="$HOME/.jdks/jdk-21.0.13.1+2/Contents/Home/bin/java"
PORT=25565
mkdir -p "$OUT"; OUT="$(cd "$OUT" && pwd)"; DIR="$OUT/client"
log() { echo "[model-shots $(date +%H:%M:%S)] $*"; }
lsof -nP -iTCP:$PORT -sTCP:LISTEN >/dev/null 2>&1 && { log "port $PORT busy"; exit 1; }
[ -f "$REPO/run/eula.txt" ] || { log "run/eula.txt missing (not creating one)"; exit 1; }
if [ ! -f "$OUT/fabric-runClient.cp" ]; then
    (cd "$REPO" && ./run-mac.sh --init-script "$REPO/tools/mp_latency_dump.gradle" -PmpDumpDir="$OUT" \
        :fabric:runClient :fabric:runServer --console=plain -x :neoforge:downloadAssets) > "$OUT/build.log" 2>&1 \
        || { log "build failed"; tail -20 "$OUT/build.log"; exit 1; }
    (cd "$REPO" && ./run-mac.sh --stop) >/dev/null 2>&1
fi
ARCH=(-Darchitectury.main.class="$REPO/fabric/.gradle/architectury/.main_class"
      -Darchitectury.properties="$REPO/fabric/.gradle/architectury/.properties"
      -Darchitectury.runtime.transformer="$REPO/fabric/.gradle/architectury/.transforms"
      -Dfabric.dli.config="$REPO/fabric/.gradle/loom-cache/launch.cfg"
      -Djdk.attach.allowAttachSelf=true
      -javaagent:"$REPO/.gradle/architectury/architectury-transformer-agent.jar" -Dfile.encoding=UTF-8)
PIDS=()
cleanup() { for p in "${PIDS[@]:-}"; do [ -n "$p" ] && kill "$p" 2>/dev/null; done; sleep 1
            for p in "${PIDS[@]:-}"; do [ -n "$p" ] && kill -9 "$p" 2>/dev/null; done; }
trap cleanup EXIT
wait_for() { local i; for ((i = 0; i < $3; i++)); do grep -q "$2" "$1" 2>/dev/null && return 0; sleep 1; done; return 1; }

rm -rf "$OUT/universe"; mkdir -p "$OUT/universe"
rm -f "$OUT/server.in"; mkfifo "$OUT/server.in"
(cd "$REPO/run" && exec "$JAVA" -Xmx1g "${ARCH[@]}" -Dfabric.dli.env=server \
    -Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotServer -cp "$(cat "$OUT/fabric-runServer.cp")" \
    dev.architectury.transformer.TransformerRuntime --nogui --universe "$OUT/universe" --world shots \
    < "$OUT/server.in" > "$OUT/server.log" 2>&1) & PIDS+=($!)
exec 3> "$OUT/server.in"
wait_for "$OUT/server.log" "Done (" 200 || { log "server did not start"; tail -20 "$OUT/server.log"; exit 1; }

mkdir -p "$DIR/resourcepacks"; rm -rf "$DIR/resourcepacks/pilot" "$DIR/logs" "$DIR/shot.txt"
PACKS='["vanilla","fabric"]'
if [ -n "$RES" ]; then
    mkdir -p "$DIR/resourcepacks/pilot"
    cp -R "$RES/assets" "$DIR/resourcepacks/pilot/"
    echo '{"pack":{"pack_format":34,"description":"pilot"}}' > "$DIR/resourcepacks/pilot/pack.mcmeta"
    PACKS='["vanilla","fabric","file/pilot"]'
fi
printf 'version:3955\npauseOnLostFocus:false\nrenderDistance:4\nsimulationDistance:5\nmaxFps:260\nenableVsync:false\nguiScale:2\nsoundCategory_master:0.0\ntutorialStep:none\nskipMultiplayerWarning:true\nlang:zh_cn\nonboardAccessibility:false\nfov:-0.5\ngamma:0.5\nbobView:false\nresourcePacks:%s\n' "$PACKS" > "$DIR/options.txt"
(cd "$DIR" && exec "$JAVA" -Xmx1500m -XstartOnFirstThread "${ARCH[@]}" -Dfabric.dli.env=client \
    -Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient \
    -Driffcraft.test.role="${ROLE:-receiver}" -Driffcraft.test.models=true -cp "$(cat "$OUT/fabric-runClient.cp")" \
    dev.architectury.transformer.TransformerRuntime --username RcShots --gameDir "$DIR" --width 1600 --height 900 \
    --quickPlayMultiplayer "localhost:$PORT" > "$OUT/client.log" 2>&1) & PIDS+=($!); CLIENT=$!
wait_for "$OUT/server.log" "RcShots joined the game" 200 || { log "client did not join"; tail -20 "$OUT/client.log"; exit 1; }
sleep 5
while IFS= read -r line || [ -n "$line" ]; do
    [ -z "$line" ] || [ "${line:0:1}" = "#" ] && continue
    if [ "${line%% *}" = shot ]; then
        read -r _ n cam sec <<< "$line"
        sleep 1; echo "$n ${cam:-first} ${sec:-0}" > "$DIR/shot.tmp"; mv "$DIR/shot.tmp" "$DIR/shot.txt"
        wait_for "$OUT/client.log" "model shot saved $n\$" $((20 + ${sec:-0})) || log "shot $n missing"
    elif [ "${line%% *}" = wait ]; then
        sleep "${line#* }"
    else
        echo "$line" >&3
    fi
done < "$SCENE"
echo quit > "$DIR/shot.txt"; for ((i = 0; i < 20; i++)); do kill -0 $CLIENT 2>/dev/null || break; sleep 1; done
echo stop >&3; sleep 4; exec 3>&-
grep -h '\[rc-test\] model shot [^s]' "$OUT/client.log"
grep -hE 'Missing (sprite|texture)|Unable to (load|bake|resolve)|FileNotFound|Exception' "$OUT/client.log" | sort | uniq -c | head -20
grep -hE 'Unknown|Incorrect|Expected|Invalid|error' "$OUT/server.log" | head
log "done: $DIR/screenshots"
