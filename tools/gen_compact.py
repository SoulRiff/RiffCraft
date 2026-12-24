#!/usr/bin/env python3
"""
设备改版（去家具）：唱机、刻录机、录音台只留设备本身，全部坐在方块底面上，可以放在任何方块上；另有监听音箱。
本文件管尺寸、平移量、格数和预览场景；样子由精修生成器画（gen_studio_turntable / gen_studio_lathe / gen_studio_desk）；
贴图照样走 Gr.write_texture（内容哈希 + LabPBR _n/_s）。三个设备用真实的方块 id（record_player / disc_burner / recording_desk），
由 gen_gear.main() 调用，老的整套摆设（柜子、桌子）的模型、部件和贴图不再生成，也会被清掉（_remove_obsolete）。

- record_player（1 格）：SPINWELL 唱机本体（底座 + 唱盘 + 唱臂 + 按键），整体下移 16，减震脚落在 y 0。
- disc_burner（2 宽 × 1 高）：左格 GROOVEWELL 电子机架（电平表、旋钮、进度灯、刻录灯），右格刻纹车床；
  不要机柜，只留 1 单位厚的台面板（带镀铬饰边）垫在两格底下，整体下移 15：机架顶 14、刻录灯顶正好 16。
- recording_desk（1 格主机）：TAPEWELL 4 轨机原样（格内坐标本来就是 0–16）坐在底面；REC / PLAY 灯箱原尺寸
  （15 × 4 单位，正好放得下 1 格宽）立在 4 轨机后面一根短杆上，灯箱 y 8–12，整台最高 12。
- monitor_speaker（1 格）：录音台的监听音箱（6.5 × 10 × 8 单位），落地、居中；单独一个方块不知道自己在左还是右，
  所以不做原来的"向内转"台阶，箱体是直的。正面电源灯：配对了亮蓝，没配对暗。

方块状态的 cell 取值范围保持改版前的大小（老存档里的老格子仍是合法状态）：超出新形状的格号指向空模型 empty_cell。
BER 用的部件坐标（riffcraft_parts/*.json）按这里的平移写出，Java 只读。

用法：python3 tools/gen_compact.py [输出目录]   # 写模型 / 贴图，再出预览图（默认 docs/preview）
整套坐标系同 tools/models/gear.py：朝北、+x 是观众左手边，第 1 格在观众右手边 x −16…0。
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import gear as Gr  # noqa: E402
import gen_desk as D  # noqa: E402
import gen_lathe as L  # noqa: E402
import gen_turntable as T  # noqa: E402

PLAYER_ID = "record_player"
BURNER_ID = "disc_burner"
HOST_ID = "recording_desk"
SPEAKER_ID = "monitor_speaker"

ONE = [(0, 0, 0)]
TWO_WIDE = [(0, 0, 0), (1, 0, 0)]          # 主格 + 观众右手边一格

ALL6 = Gr.ALL6

# 方块状态 cell 属性的取值个数（与 Java 各方块的 CELL 一致：改版前的格数）
PLAYER_STATES, BURNER_STATES, HOST_STATES = 2, 4, 4

ITEM_DISPLAY_WIDE = {     # 物品显示 2 宽 × 1 高的刻录机（模型往 +x 挪了 8，居中）
    "gui": {"rotation": [30, 225, 0], "translation": [0, 0, 0], "scale": [0.45, 0.45, 0.45]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.2, 0.2, 0.2]},
    "fixed": {"rotation": [0, 180, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
    "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.28, 0.28, 0.28]},
    **Gr.held(0.32)["display"],
}


def _item(block_id, els, tex, display=None, shift=0):
    """物品模型：整套几何放进 item/<id>（textures 已写盘的引用或图片都行）。display 省略时只抬高第一人称，其余继承原版 block/block。"""
    refs = {k: v if isinstance(v, str) else Gr.write_texture(v) for k, v in tex.items()}
    extra = {**Gr.held(), "render_type": "minecraft:cutout"}
    if display:
        extra["display"] = display
    Gr.write_model(f"item/{block_id}", [Gr._translate(e, (shift, 0, 0)) for e in els] if shift else els, refs, extra)


def _parts_json(name, data):
    """BER 用的部件坐标（Java 读这个文件，不手抄数字）。"""
    path = os.path.join(Gr.ASSETS, "riffcraft_parts", name + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(data, fh, indent=1)


# ------------------------------------------------------------------ 1. 唱机（1 格）
TT_DY = -T.CAB_TOP                          # 唱机原来坐在 1 格高的 Hi-Fi 柜上
TT_PLATTER = (T.PLATTER_CENTER[0], T.PLATTER_CENTER[1] + TT_DY, T.PLATTER_CENTER[2])
TT_ARM = (T.ARM_PIVOT[0], T.ARM_PIVOT[1] + TT_DY, T.ARM_PIVOT[2])


# ------------------------------------------------------------------ 2. 刻录机（2 宽 × 1 高）
BURNER_DY = 1 - L.DECK_Y                    # 台面板顶面从 16 降到 1（台面板 y 0–1 直接落地）


def _shift(p, d=BURNER_DY):
    return (p[0], p[1] + d, p[2])


# ------------------------------------------------------------------ 3. 录音台主机（1 格）
HOST_D = (-D.FOUR_TRACK_OFFSET[0], -D.FOUR_TRACK_OFFSET[1], -D.FOUR_TRACK_OFFSET[2])   # 整套坐标 → 4 轨机格内坐标
SIGN_Y0 = 8.0                               # 灯箱底边（原来 21：桌面 12 + 9）
SIGN_D = (8, SIGN_Y0 - D.SIGN_BOX[1], 0)    # 灯箱从整套正中挪到格子正中、降下来
HOST_REELS = [tuple(a + b for a, b in zip(p, HOST_D)) for p in D.REEL_PIVOTS]


# ------------------------------------------------------------------ 4. 监听音箱（1 格）
SPK_X = (5.0, 5.0 + D.SPEAKER_W)            # 宽 6.5：x 5–11.5（0.5 格上最接近居中）
SPK_Z = (4.0, 4.0 + D.SPEAKER_D)            # 深 8：z 4–12，前后居中
SPK_LED_COLOR = D.SPK_LED                   # 配对：亮蓝（和录音台空闲时的音箱灯同色）


# 改版前整套摆设（柜子、桌子、老灯、老格子）才用的模型；每次生成都清掉，已有的老文件也一并删
OBSOLETE_MODELS = [f"block/recording_desk_cell{i}" for i in (1, 2, 3)] + ["block/record_player_cell1"] \
    + [f"block/disc_burner_cell{i}" for i in (2, 3)] \
    + ["block/record_player_deck_cell0", "block/disc_burner_compact_cell0", "block/disc_burner_compact_cell1",
       "block/recording_desk_host_cell0", "block/monitor_speaker_cell0"]                  # 预览阶段用过的 id
OBSOLETE_BLOCKSTATES = ["record_player_deck", "disc_burner_compact", "recording_desk_host"]
OBSOLETE_PART_PREFIXES = ("desk_lamp_", "desk_sign_", "desk_spk_led_", "lathe_active_", "lathe_progress_", "turntable_power_")


def _remove_obsolete():
    models = os.path.join(Gr.ASSETS, "models")
    for rel in OBSOLETE_MODELS:
        path = os.path.join(models, rel + ".json")
        if os.path.exists(path):
            os.remove(path)
    parts = os.path.join(models, "part")
    for f in sorted(os.listdir(parts)) if os.path.isdir(parts) else []:
        if f.endswith(".json") and f.startswith(OBSOLETE_PART_PREFIXES):
            os.remove(os.path.join(parts, f))
    for b in OBSOLETE_BLOCKSTATES:
        path = os.path.join(Gr.ASSETS, "blockstates", b + ".json")
        if os.path.exists(path):
            os.remove(path)


CUTOUT = (PLAYER_ID + "_cell", BURNER_ID + "_cell")


def _cutout():
    """唱机、刻录机的圆盘四角和台面光斑有透明像素：NeoForge 按模型里的 render_type 画（Fabric 在 RiffCraftFabricClient 里按方块登记）。"""
    root = os.path.join(Gr.ASSETS, "models")
    names = [f"block/{f}" for f in sorted(os.listdir(os.path.join(root, "block"))) if f.startswith(CUTOUT)] + ["part/deck_power_on.json"]
    for rel in names:
        with open(os.path.join(root, rel), encoding="utf-8") as fh:
            m = json.load(fh)
        m["render_type"] = "minecraft:cutout"
        with open(os.path.join(root, rel), "w", encoding="utf-8") as fh:
            json.dump(m, fh, separators=(",", ":"))


def compact():
    _remove_obsolete()
    import gen_studio_desk                  # 四台设备的精修模型；它们反过来借用本文件的尺寸常量，所以在函数里 import
    import gen_studio_lathe
    import gen_studio_turntable
    gen_studio_turntable.record_player()
    gen_studio_lathe.disc_burner()
    gen_studio_desk.recording_desk()
    gen_studio_desk.monitor_speaker()
    _cutout()


# ------------------------------------------------------------------ 预览
def _register_preview():
    import gen_studio_desk as DESK
    import preview_sets as PS
    rest, play = T.ARM_REST_DEG, T.arm_play_deg()
    tt_base = [("turntable_platter", PS.pose(TT_PLATTER))]
    empty = tt_base + [("turntable_spindle", PS.pose(TT_PLATTER)), ("tonearm", PS.pose(TT_ARM, yaw=rest))]
    loaded = tt_base + [("turntable_spindle", PS.pose(TT_PLATTER)), ("turntable_disc", PS.pose(TT_PLATTER)),
                        ("turntable_label", PS.pose(TT_PLATTER)), ("tonearm", PS.pose(TT_ARM, yaw=rest))]
    playing = tt_base + [("turntable_spindle", PS.pose(TT_PLATTER, yaw=-30)), ("turntable_disc", PS.pose(TT_PLATTER)),
                         ("turntable_label", PS.pose(TT_PLATTER, yaw=-30)), ("tonearm", PS.pose(TT_ARM, yaw=play))]
    PS.register("record_player", {"kind": "blocks", "scenes": [
        {"name": n, "block": PLAYER_ID, "shape": ONE, "state": st, "parts": p}
        for n, st, p in (("empty", {"playing": False}, empty), ("loaded", {"playing": False}, loaded),
                         ("playing", {"playing": True}, playing))]})

    pc = _shift(L.PLATTER_CENTER)
    hf, ht = _shift(L.HEAD_FROM), _shift(L.HEAD_TO)

    def head(t):
        return PS.pose(tuple(a + (b - a) * t for a, b in zip(hf, ht)))
    idle = [("lathe_platter", PS.pose(pc)), ("lathe_head", head(0))]
    cutting = [("lathe_platter", PS.pose(pc)), ("lathe_disc", PS.pose(pc)), ("lathe_spin", PS.pose(pc, yaw=-30)), ("lathe_head", head(0.5))]
    done = [("lathe_platter", PS.pose(pc)), ("lathe_disc", PS.pose(pc)), ("lathe_spin", PS.pose(pc, yaw=-75)), ("lathe_head", head(1))]
    PS.register("disc_burner", {"kind": "blocks", "scenes": [
        {"name": n, "block": BURNER_ID, "shape": TWO_WIDE, "state": st, "parts": p}
        for n, st, p in (("idle", {"active": False, "progress": 0}, idle),
                         ("exporting", {"active": True, "progress": 2}, cutting),
                         ("done", {"active": True, "progress": 4}, done))]})

    still = [("desk_reel", PS.pose(p)) for p in HOST_REELS]
    spin = [("desk_reel", PS.pose(p, yaw=45)) for p in HOST_REELS] + DESK.meter_parts((-30, -18, -9, -3, -1, -1))
    PS.register("recording_desk", {"kind": "blocks", "scenes": [
        {"name": n, "block": HOST_ID, "shape": ONE, "state": st, "parts": p}
        for n, st, p in (("idle", {"playing": False, "rec": "off"}, still),
                         ("rec", {"playing": True, "rec": "recording"}, spin),
                         ("play", {"playing": True, "rec": "off"}, spin))]})

    PS.register("monitor_speaker", {"kind": "blocks", "scenes": [
        {"name": n, "block": SPEAKER_ID, "shape": ONE, "state": {"paired": v}, "parts": []}
        for n, v in (("paired", True), ("unpaired", False))]})


_register_preview()


def render_combo(out, size=1200):
    """组合场景：主机居中，左右各隔 1 格空位放一只音箱（已配对）。主机在放音状态。"""
    import preview as PV
    import preview_sets as PS
    host = PS.SETS["recording_desk"]["scenes"][2]
    paths = []
    for view, cam, dark in PS.VIEWS:
        faces = PS.assemble(HOST_ID, ONE, "north", host["parts"], host["state"], dark=dark)
        spk = PS.assemble(SPEAKER_ID, ONE, "north", [], {"paired": True}, dark=dark)
        for dx in (32, -32):                    # +x 是观众左手边：中间空 1 格
            faces += [([(c[0] + dx, c[1], c[2]) for c in q], img) for q, img in spk]
        im = PV.render(faces, PS._cam("north", *cam), size=size)
        x0, y0, x1, y1 = im.getbbox()                      # 场景宽、正方形画布上下空太多：裁到内容 + 一圈边
        pad = 40
        im = PV.bg(im.crop((max(0, x0 - pad), max(0, y0 - pad), min(im.width, x1 + pad), min(im.height, y1 + pad))),
                   PS.BG_DARK if dark else PS.BG)
        p = os.path.join(out, f"j3_combo_host_speakers_{view}.png")
        im.save(p)
        paths.append(p)
    return paths


def main(argv=None):
    import preview_sets as PS
    argv = sys.argv[1:] if argv is None else argv
    out = argv[0] if argv else PS.DEFAULT_OUT
    os.makedirs(out, exist_ok=True)
    compact()
    for name in ("record_player", "disc_burner", "recording_desk", "monitor_speaker"):
        for p in PS.render_blocks(name, PS.SETS[name], out):
            print(p)
    for p in render_combo(out):
        print(p)


if __name__ == "__main__":
    sys.exit(main())
