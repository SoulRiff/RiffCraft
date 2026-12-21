#!/usr/bin/env python3
"""
J3 第二部分（审美关卡试做）：去掉设备底下的家具，只留设备本身，全部坐在方块底面上，可以放在任何方块上。
几何和贴图都沿用三台设备原来的生成器（gen_turntable / gen_lathe / gen_desk），只平移、挑元素，不重新画；
贴图照样走 Gr.write_texture（内容哈希 + LabPBR _n/_s）。旧的整套摆设模型先不删。

- record_player_deck（1 格）：SPINWELL 唱机本体（底座 + 唱盘 + 唱臂 + 按键），整体下移 16，减震脚落在 y 0。
- disc_burner_compact（2 宽 × 1 高）：左格 GROOVEWELL 电子机架（电平表、旋钮、进度灯、刻录灯），右格刻纹车床；
  不要机柜，只留 1 单位厚的台面板（带镀铬饰边）垫在两格底下，整体下移 15：机架顶 14、刻录灯顶正好 16。
- recording_desk_host（1 格）：TAPEWELL 4 轨机原样（格内坐标本来就是 0–16）坐在底面；REC / PLAY 灯箱原尺寸
  （15 × 4 单位，正好放得下 1 格宽）立在 4 轨机后面一根短杆上，灯箱 y 8–12，整台最高 12。
- monitor_speaker（1 格）：录音台的监听音箱（6.5 × 10 × 8 单位），落地、居中；单独一个方块不知道自己在左还是右，
  所以不做原来的"向内转"台阶，箱体是直的。正面电源灯：配对了亮蓝，没配对暗。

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

PLAYER_ID = "record_player_deck"
BURNER_ID = "disc_burner_compact"
HOST_ID = "recording_desk_host"
SPEAKER_ID = "monitor_speaker"

ONE = [(0, 0, 0)]
TWO_WIDE = [(0, 0, 0), (1, 0, 0)]          # 主格 + 观众右手边一格

ALL6 = Gr.ALL6


def _move(els, d):
    return [Gr._translate(e, d) for e in els]


# ------------------------------------------------------------------ 1. 唱机（1 格）
TT_DY = -T.CAB_TOP                          # 唱机原来坐在 1 格高的 Hi-Fi 柜上
TT_PLATTER = (T.PLATTER_CENTER[0], T.PLATTER_CENTER[1] + TT_DY, T.PLATTER_CENTER[2])
TT_ARM = (T.ARM_PIVOT[0], T.ARM_PIVOT[1] + TT_DY, T.ARM_PIVOT[2])


def record_player():
    els = _move(T._player(), (0, TT_DY, 0))
    for on in (True, False):
        lamp, tex = T._power_lamp(on)
        Gr.write_part(f"deck_power_{'on' if on else 'off'}", _move(lamp, (0, TT_DY, 0)), tex)
    lamps = [({"playing": True}, "part/deck_power_on"), ({"playing": False}, "part/deck_power_off")]
    Gr.write_multiblock(PLAYER_ID, ONE, els, T._player_textures(), parts=lamps)


# ------------------------------------------------------------------ 2. 刻录机（2 宽 × 1 高）
BURNER_DY = 1 - L.DECK_Y                    # 台面板顶面从 16 降到 1（台面板 y 0–1 直接落地）


def _shift(p, d=BURNER_DY):
    return (p[0], p[1] + d, p[2])


def disc_burner():
    deck = [e for e in L._cabinet() if e.get("name") == "deck"]
    els = _move(deck + L._lathe(), (0, BURNER_DY, 0))
    tex = L.set_textures()
    for k in ("kick", "cab_front_main", "cab_front", "cab_side"):      # 机柜的贴图不要了
        tex.pop(k)
    # 灯（multipart 叠加、主格坐标）：同 gen_lathe._lamp_parts，只是下移
    bx0, bx1, bz0, bz1 = L.BEACON
    top = L.RACK_TOP + BURNER_DY
    beacon = (bx0, top + 0.5, bz0, bx1, top + 0.5 + L.BEACON_H, bz1)
    for on in (True, False):
        s = "on" if on else "off"
        Gr.write_part(f"burner_active_{s}", *L._lamp("cut_lamp", beacon, L.CUT_ON, L.CUT_OFF, on))
        for k, cx in enumerate(L.LAMP_X):
            box = (cx - 0.5, L.LAMP_Y[0] + BURNER_DY, L.RACK[2] - 0.5, cx + 0.5, L.LAMP_Y[1] + BURNER_DY, L.RACK[2])
            Gr.write_part(f"burner_progress_{k}_{s}", *L._lamp(f"progress_{k}", box, L.PROG_ON, L.PROG_OFF, on))
    lamps = [(w, m.replace("lathe_", "burner_")) for w, m in L.lamp_conditions()]
    Gr.write_multiblock(BURNER_ID, TWO_WIDE, els, tex, parts=lamps)


# ------------------------------------------------------------------ 3. 录音台主机（1 格）
HOST_D = (-D.FOUR_TRACK_OFFSET[0], -D.FOUR_TRACK_OFFSET[1], -D.FOUR_TRACK_OFFSET[2])   # 整套坐标 → 4 轨机格内坐标
SIGN_Y0 = 8.0                               # 灯箱底边（原来 21：桌面 12 + 9）
SIGN_D = (8, SIGN_Y0 - D.SIGN_BOX[1], 0)    # 灯箱从整套正中挪到格子正中、降下来
HOST_REELS = [tuple(a + b for a, b in zip(p, HOST_D)) for p in D.REEL_PIVOTS]


def _host_sign():
    """灯箱：沿用 gen_desk._sign 的灯箱盒子；杆和底座重做（从地面起，站在 4 轨机背后 z 15–16）。"""
    box = [e for e in D._sign() if e.get("name") == "sign_box"]
    metal = {f: "frame" for f in ALL6}
    pz0, pz1 = D.SIGN_POLE[2], D.SIGN_POLE[3]
    return _move(box, SIGN_D) + [Gr.box(6.5, 0, pz0, 9.5, 0.5, pz1, metal, name="sign_pole_base"),
                                 Gr.box(7.5, 0.5, pz0, 8.5, SIGN_Y0, pz1, metal, name="sign_pole")]


def _host_sign_parts():
    z = D.SIGN_BOX[2]
    for key, (xl, xr, fy0, fy1) in D.SIGN_FIELDS.items():
        e = D._plate(xl, fy0, xr, fy1, z, "field", [0, 0, D.SIGN_FIELD_W, D.SIGN_FIELD_H])
        Gr.write_part(f"host_sign_{key}_on", _move([e], SIGN_D), {"field": D.sign_field_texture(key, True)})


def recording_desk_host():
    els = D.four_track_elements() + _host_sign()
    tex = D.four_track_textures()
    tex.update({"sign_front": D._sign_front(), "sign_body": Gr.flat(D.SIGN_BODY, "plastic"), "frame": Gr.flat(D.FRAME, "black_metal")})
    for name, (_, rgb) in D.LAMPS.items():
        for on in (True, False):
            lamp, t = D._lamp(name, rgb, on)
            Gr.write_part(f"host_lamp_{name}_{'on' if on else 'off'}", _move(lamp, HOST_D), t)
    _host_sign_parts()
    parts = [({"playing": True}, "part/host_lamp_play_on"), ({"playing": False}, "part/host_lamp_play_off"),
             ({"rec": "recording"}, "part/host_lamp_rec_on"), ({"rec": "off|count_in|uploading"}, "part/host_lamp_rec_off"),
             ({}, "part/host_lamp_amber_off"),
             ({"playing": True}, "part/host_sign_play_on"), ({"rec": "recording"}, "part/host_sign_rec_on")]
    Gr.write_multiblock(HOST_ID, ONE, els, tex, parts=parts)


def host_meter_parts(levels_db):
    """电平表灯段：gen_desk 的整套坐标平移到主机格内。"""
    import preview_sets as PS
    out = []
    for m, db in zip(D.METER_ORIGINS, levels_db):
        for k in range(D.meter_leds(D.meter_fill(10 ** (db / 20)), m["count"])):
            colour = "r" if k >= m["red_from"] else "y" if k >= m["yellow_from"] else "g"
            at = tuple(m["origin"][i] + k * m["step"][i] + HOST_D[i] for i in range(3))
            out.append((f"desk_meter_{colour}", PS.pose(at)))
    return out


# ------------------------------------------------------------------ 4. 监听音箱（1 格）
SPK_X = (5.0, 5.0 + D.SPEAKER_W)            # 宽 6.5：x 5–11.5（0.5 格上最接近居中）
SPK_Z = (4.0, 4.0 + D.SPEAKER_D)            # 深 8：z 4–12，前后居中
SPK_LED_COLOR = D.SPK_LED                   # 配对：亮蓝（和录音台空闲时的音箱灯同色）


def _speaker():
    x0, x1 = SPK_X
    z0, z1 = SPK_Z
    faces = {"north": ("spk_front", [0, 0, D.SPEAKER_W, D.SPEAKER_H]), "south": "spk_body", "up": "spk_body",
             "down": "spk_body", "east": "spk_body", "west": "spk_body"}
    return [Gr.box(x0, 0, z0, x1, D.SPEAKER_H, z1, faces, name="speaker")]


def _speaker_led(on):
    """电源灯：和录音台音箱同一个位置（高音右边，观众从左数 4.5–5 单位、顶下 1.5–2 单位），凸出正面 0.5。"""
    x_left = SPK_X[1]
    y1 = D.SPEAKER_H
    e = Gr.box(x_left - 5.0, y1 - 2, SPK_Z[0] - 0.5, x_left - 4.5, y1 - 1.5, SPK_Z[0],
               {f: "led" for f in ("north", "east", "west", "up", "down")}, name="speaker_power", emissive=on)
    if on:
        e["from"] = [Gr._num(v - 0.05) for v in e["from"]]
        e["to"] = [Gr._num(v + 0.05) for v in e["to"]]
    tex = Gr.flat(SPK_LED_COLOR, "led_on", edge=False) if on else Gr.flat(Gr.shade(SPK_LED_COLOR, 0.28), "glass", edge=False)
    return [e], {"led": tex}


def monitor_speaker():
    """音箱是普通方块（不是多方块）：blockstate 只按 facing × paired 选模型和电源灯部件，没有 cell。"""
    tex = {"spk_front": D._baffle(), "spk_body": Gr.flat(D.SPK_BODY, "matte", edge=False)}
    Gr.write_part("speaker_led_paired", *_speaker_led(True))
    Gr.write_part("speaker_led_unpaired", *_speaker_led(False))
    refs = {k: v if isinstance(v, str) else Gr.write_texture(v) for k, v in tex.items()}
    Gr.write_model(f"block/{SPEAKER_ID}", _speaker(), refs, {"parent": "minecraft:block/block"})
    with open(os.path.join(Gr.ASSETS, "models", "item", SPEAKER_ID + ".json"), "w", encoding="utf-8") as fh:
        json.dump({"parent": f"{Gr.MOD}:block/{SPEAKER_ID}"}, fh, separators=(",", ":"))
    mp = []
    for f in Gr.FACINGS:
        y = Gr.FACING_Y[f]
        rot = {"y": y} if y else {}
        mp.append({"when": {"facing": f}, "apply": {"model": f"{Gr.MOD}:block/{SPEAKER_ID}"} | rot})
        for paired, part in ((True, "speaker_led_paired"), (False, "speaker_led_unpaired")):
            mp.append({"when": {"facing": f, "paired": str(paired).lower()}, "apply": {"model": f"{Gr.MOD}:part/{part}"} | rot})
    path = os.path.join(Gr.ASSETS, "blockstates", SPEAKER_ID + ".json")
    with open(path, "w", encoding="utf-8") as fh:
        json.dump({"multipart": mp}, fh, indent=1)
    old = os.path.join(Gr.ASSETS, "models", "block", SPEAKER_ID + "_cell0.json")     # 试做时的单格模型已不用
    if os.path.exists(old):
        os.remove(old)


def compact():
    record_player()
    disc_burner()
    recording_desk_host()
    monitor_speaker()


# ------------------------------------------------------------------ 预览
def _register_preview():
    import preview_sets as PS
    rest, play = T.ARM_REST_DEG, T.arm_play_deg()
    tt_base = [("turntable_platter", PS.pose(TT_PLATTER))]
    empty = tt_base + [("turntable_spindle", PS.pose(TT_PLATTER)), ("tonearm", PS.pose(TT_ARM, yaw=rest))]
    loaded = tt_base + [("turntable_spindle", PS.pose(TT_PLATTER)), ("turntable_disc", PS.pose(TT_PLATTER)),
                        ("turntable_label", PS.pose(TT_PLATTER)), ("tonearm", PS.pose(TT_ARM, yaw=rest))]
    playing = tt_base + [("turntable_spindle", PS.pose(TT_PLATTER, yaw=-30)), ("turntable_disc", PS.pose(TT_PLATTER)),
                         ("turntable_label", PS.pose(TT_PLATTER, yaw=-30)), ("tonearm", PS.pose(TT_ARM, yaw=play))]
    PS.register("record_player_deck", {"kind": "blocks", "scenes": [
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
    PS.register("burner_compact", {"kind": "blocks", "scenes": [
        {"name": n, "block": BURNER_ID, "shape": TWO_WIDE, "state": st, "parts": p}
        for n, st, p in (("idle", {"active": False, "progress": 0}, idle),
                         ("exporting", {"active": True, "progress": 2}, cutting),
                         ("done", {"active": True, "progress": 4}, done))]})

    still = [("desk_reel", PS.pose(p)) for p in HOST_REELS]
    spin = [("desk_reel", PS.pose(p, yaw=45)) for p in HOST_REELS] + host_meter_parts((-30, -18, -9, -3, -1, -1))
    PS.register("desk_host", {"kind": "blocks", "scenes": [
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
    host = PS.SETS["desk_host"]["scenes"][2]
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
    for name in ("record_player_deck", "burner_compact", "desk_host", "monitor_speaker"):
        for p in PS.render_blocks(name, PS.SETS[name], out):
            print(p)
    for p in render_combo(out):
        print(p)


if __name__ == "__main__":
    sys.exit(main())
