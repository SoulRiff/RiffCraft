#!/usr/bin/env python3
"""
第 4b-2 期：现有设备的新风格模型（与吉他同一套：半像素分块 + 格内淡质感 + LabPBR；品牌/型号名可读）。
覆盖写出现有 id 的模型；外形包络、旋钮与插孔位置与旧模型一致（JackPicker 依赖）。
用法：python3 tools/gen_gear.py
"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import gear as Gr  # noqa: E402

# ------------------------------------------------------------------ 效果器
X0, X1, Z0, Z1, H = 4.0, 12.0, 1.5, 14.5, 3.0           # 外壳（与旧模型一致）
# 旋钮中心（旧模型 10.4 / 8.0 / 5.6、z 12.3，对齐到格子后三个一样大）
KNOB_POS = [(10.25, 12.25), (8.25, 12.25), (5.75, 12.25)]
RUBBER = (26, 26, 28)
CHROME = (205, 208, 214)

PEDALS = [
    dict(id="pedal_verdant_od", color=(52, 140, 72), brand="VERDANT", model="VD-9", sub="TUBE OVERDRIVE",
         style="pad", ink=(240, 240, 230), cap=(30, 30, 30)),
    dict(id="pedal_ember_ds", color=(232, 112, 28), brand="EMBER", model="DS-X", sub="DISTORTION",
         style="treadle", ink=(20, 20, 20), cap=(25, 25, 25)),
    dict(id="pedal_echolane_dl", color=(222, 222, 216), brand="ECHO LANE", model="EL-3", sub="ANALOG DELAY",
         style="round", ink=(30, 30, 40), cap=(25, 25, 25)),
    dict(id="pedal_halo_rv", color=(40, 92, 176), brand="HALO", model="HV-1", sub="HALL REVERB",
         style="round", ink=(235, 240, 250), cap=(210, 210, 215)),
    # 第 4c 期第 1 批
    dict(id="pedal_squeeze_cp", color=(196, 32, 36), brand="SQUEEZE", model="CP-1", sub="COMPRESSOR",
         style="round", ink=(245, 240, 230), cap=(25, 25, 25)),
    dict(id="pedal_shimmer_ch", color=(120, 182, 222), brand="SHIMMER", model="CH-2", sub="CHORUS",
         style="round", ink=(20, 30, 60), cap=(25, 25, 25)),
    # 第 4c 期第 2 批
    dict(id="pedal_orbit_ph", color=(238, 112, 24), brand="ORBIT", model="PZ-4", sub="PHASER",
         style="round", ink=(20, 16, 12), cap=(25, 25, 25)),
    dict(id="pedal_funkline_aw", color=(96, 52, 142), brand="FUNKLINE", model="FQ-3", sub="AUTO WAH",
         style="round", ink=(240, 232, 250), cap=(25, 25, 25)),
    # 第 4c 期第 3 批
    dict(id="pedal_gnawer_ds", color=(24, 24, 26), brand="GNAWER", model="GR-1", sub="DISTORTION",
         style="round", ink=(242, 242, 242), cap=(25, 25, 25)),
    dict(id="pedal_grizzly_fz", color=(214, 214, 208), brand="GRIZZLY", model="GZ-2", sub="FUZZ",
         style="round", ink=(176, 28, 30), cap=(25, 25, 25)),
    dict(id="pedal_quietus_ng", color=(236, 236, 230), brand="QUIETUS", model="NG-2", sub="NOISE GATE",
         style="round", ink=(30, 30, 38), cap=(25, 25, 25)),
    dict(id="pedal_truenote_tu", color=(28, 28, 30), brand="TRUENOTE", model="TN-3", sub="TUNER",
         style="treadle", ink=(235, 235, 235), cap=(25, 25, 25), knobs=0, screen=True),
]
SCREEN = (5.5, 11.0, 10.5, 13.5)          # 调音表显示窗（x0, z0, x1, z1）
SCREEN_DARK = (14, 20, 18)
SCREEN_GREEN = (70, 235, 110)


# ------------------------------------------------------------------ 面板布局（第 5 期界面：界面直接用这张贴图，旋钮放在同一位置）
PANEL_DIR = os.path.join(Gr.ASSETS, "panels")


def write_panel(dev_id, tex_ref, crop, knobs, switch=None, led=None, screen=None, rects=None):
    """写 assets/riffcraft/panels/<id>.txt（纯文本，Java 端 PanelLayout 解析）。坐标单位：贴图像素（细节层，每单位 8 像素）。
    knobs: [(u, v, 半径单位, 参数下标, 名字键或 None, 帽色, 指针色, 刻度色)]，u/v/半径都是"单位"，这里换算成像素。
    rects: [(名字, x0, y0, x1, y1)]，已经是贴图像素（录音台这类多控件面板的按键、显示窗），按顺序写成 rect 行。"""
    P = Gr.PX
    lines = [f"texture {tex_ref}", "crop " + " ".join(str(int(round(c * P))) for c in crop)]
    for u, v, r, idx, name, cap, ptr, tick in knobs:
        lines.append(f"knob {u * P:g} {v * P:g} {r * P:g} {idx} {name or '-'} {_hex(cap)} {_hex(ptr)} {_hex(tick)}")
    if switch:
        lines.append("switch " + " ".join(f"{c * P:g}" for c in switch))
    if led:
        lines.append("led " + " ".join(f"{c * P:g}" for c in led))
    if screen:
        lines.append("screen " + " ".join(f"{c * P:g}" for c in screen))
    for name, *r in rects or ():
        lines.append(f"rect {name} " + " ".join(f"{c:g}" for c in r))
    os.makedirs(PANEL_DIR, exist_ok=True)
    with open(os.path.join(PANEL_DIR, dev_id + ".txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def _hex(rgb):
    return "%02x%02x%02x" % tuple(rgb)


def knob_pos(p):
    return KNOB_POS[:p.get("knobs", 3)]

PEDAL_DISPLAY = {
    "gui": {"rotation": [35, 205, 0], "translation": [0, 2.5, 0], "scale": [0.85, 0.85, 0.85]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.5, 0.5, 0.5]},
    "fixed": {"rotation": [-90, 0, 0], "translation": [0, 0, -2], "scale": [1, 1, 1]},
    "thirdperson_righthand": {"rotation": [75, 180, 0], "translation": [0, 2.5, 1], "scale": [0.5, 0.5, 0.5]},
    "thirdperson_lefthand": {"rotation": [75, 180, 0], "translation": [0, 2.5, 1], "scale": [0.5, 0.5, 0.5]},
    "firstperson_righthand": {"rotation": [20, 160, 0], "translation": [1, 3, 0], "scale": [0.6, 0.6, 0.6]},
    "firstperson_lefthand": {"rotation": [20, 200, 0], "translation": [-1, 3, 0], "scale": [0.6, 0.6, 0.6]},
}


def pedal_top(p):
    """顶面（贴图 u 向左 = 模型 −x，v 向下 = 模型 −z；面上用 rotation 180 贴）：喷漆外壳 + 外沿一圈暗边 + 文字。"""
    W, D = X1 - X0, Z1 - Z0
    cw, ch = int(W * 2), int(D * 2)
    col = p["color"]

    def paint(i, j):
        edge = i in (0, cw - 1) or j in (0, ch - 1)
        return (Gr.shade(col, 0.82) if edge else col, "gloss", 110 if edge else 128)
    img = Gr.face(W, D, paint)
    ink = p["ink"]
    # 旋钮下方的小刻度记号（不写标注字）
    for x, z in knob_pos(p):
        Gr.mark(img, X1 - x, Z1 - z + 1.0, 4, 1, ink)
    # 品牌 + 型号（可读）、功能名
    if p["style"] == "round":
        Gr.text(img, p["brand"], W / 2, 5.6, ink)
        Gr.text(img, p["model"], W / 2, 6.6, ink, scale=2)
        Gr.text(img, p["sub"], W / 2, 8.1, ink)
    else:   # 大踩板/铰链踏板挡住下半部分，字印在上半部分
        Gr.text(img, p["brand"] + " " + p["model"], W / 2, 4.2, ink)
        Gr.text(img, p["sub"], W / 2, 5.2, ink)
    # 输入/输出箭头记号（观众视角：输入在右，输出在左）
    Gr.mark(img, 0.6, 9.0, 4, 1, ink)
    Gr.mark(img, W - 0.6, 9.0, 4, 1, ink)
    return img


def pedal_textures(p):
    col = p["color"]
    t = {
        "top": pedal_top(p),
        "body": Gr.flat(Gr.shade(col, 0.9), "gloss"),
        "rubber": Gr.flat(RUBBER, "rubber", edge=False),
        "chrome": Gr.flat(CHROME, "chrome"),
        "knob_side": Gr.flat((22, 22, 24), "plastic", edge=False),
        "led_on": Gr.flat((235, 40, 40), "led_on", edge=False),
        "led_off": Gr.flat((90, 20, 20), "plastic", edge=False),
    }
    cap = p["cap"]
    t["knob"] = Gr.face(1.5, 1.5, lambda i, j: ((245, 245, 245) if (i == 1 and j == 0) else cap, "plastic", 140))
    if p.get("screen"):
        sw, sd = SCREEN[2] - SCREEN[0], SCREEN[3] - SCREEN[1]
        cw, ch = int(sw * 2), int(sd * 2)

        def scr(on):
            def paint(i, j):
                if i in (0, cw - 1) or j in (0, ch - 1):
                    return ((40, 40, 44), "plastic", 120)               # 窗框
                if on and i == cw // 2 and 1 <= j <= ch - 2:
                    return (SCREEN_GREEN, "led_on", 130)               # 居中的绿色指针条（音准）
                if on and j == ch - 2 and 1 <= i <= cw - 2 and i % 2:
                    return ((40, 110, 60), "led_on", 126)              # 刻度点
                return (SCREEN_DARK, "glass", 126)
            return paint
        t["screen_on"] = Gr.face(sw, sd, scr(True))
        t["screen_off"] = Gr.face(sw, sd, scr(False))
    t["pad"] = Gr.face(6, 5, lambda i, j: (Gr.shade(RUBBER, 1.25) if j % 2 == 0 else RUBBER, "rubber", 140 if j % 2 == 0 else 120))
    return t


def pedal_elements(p, on):
    W, D = X1 - X0, Z1 - Z0
    els = [
        Gr.box(X0, 0.5, Z0, X1, H, Z1, {"up": ("top", [0, 0, W, D], 180), "north": "body", "south": "body",
                                        "east": "body", "west": "body", "down": "rubber"}, name="enclosure"),
        Gr.box(X0 + 0.5, 0, Z0 + 0.5, X1 - 0.5, 0.5, Z1 - 0.5,
               {f: "rubber" for f in ("north", "south", "east", "west", "down")}, name="rubber_base"),
    ]
    for x, z in knob_pos(p):
        els.append(Gr.box(x - 0.75, H, z - 0.75, x + 0.75, H + 1.5, z + 0.75,
                          {"up": ("knob", [0, 0, 1.5, 1.5], 180), "north": "knob_side", "south": "knob_side",
                           "east": "knob_side", "west": "knob_side"}, name="knob"))
    led = "led_on" if on else "led_off"
    els.append(Gr.box(7.5, H, 13.5, 8.5, H + 0.5, 14.0, {f: led for f in ("up", "north", "south", "east", "west")}, name="led", emissive=on))
    if p.get("screen"):
        x0, z0, x1, z1 = SCREEN
        st = "screen_on" if on else "screen_off"
        els.append(Gr.box(x0, H, z0, x1, H + 0.5, z1, {"up": (st, [0, 0, x1 - x0, z1 - z0], 180), "north": "knob_side",
                                                      "south": "knob_side", "east": "knob_side", "west": "knob_side"},
                          name="led", emissive=on))
    # 侧面插孔（JackHost.viewerX：模型 +x 是观众左 = 输出，−x 是观众右 = 输入）；背面 DC 电源口
    els.append(Gr.box(X1, 1.0, 10.0, X1 + 0.5, 2.5, 11.0, {f: "chrome" for f in ("up", "north", "south", "east", "down")}, name="jack"))
    els.append(Gr.box(X0 - 0.5, 1.0, 10.0, X0, 2.5, 11.0, {f: "chrome" for f in ("up", "north", "south", "west", "down")}, name="jack"))
    els.append(Gr.box(7.5, 1.0, Z1, 8.5, 2.0, Z1 + 0.5, {f: "rubber" for f in ("up", "south", "east", "west")}, name="dc_jack"))
    if p["style"] == "round":
        els.append(Gr.box(7.0, H, 3.5, 9.0, H + 0.5, 5.5, {f: "chrome" for f in ("up", "north", "south", "east", "west")}, name="switch_nut"))
        els.append(Gr.box(7.5, H + 0.5, 4.0, 8.5, H + 1.5, 5.0, {f: "chrome" for f in ("up", "north", "south", "east", "west")}, name="switch_plunger"))
    elif p["style"] == "pad":
        els.append(Gr.box(5.0, H, 2.0, 11.0, H + 0.5, 7.0, {"up": ("pad", [0, 0, 6, 5], 180), "north": "rubber", "south": "rubber",
                                                           "east": "rubber", "west": "rubber"}, name="pad"))
    else:   # treadle：前半是可踩下的铰链踏板，上面橡胶垫
        els.append(Gr.box(X0, H, Z0, X1, H + 1.0, 7.5, {f: "body" for f in ("up", "north", "south", "east", "west")}, name="treadle"))
        els.append(Gr.box(5.0, H + 1.0, 2.0, 11.0, H + 1.5, 7.0, {"up": ("pad", [0, 0, 6, 5], 180), "north": "rubber",
                                                                 "east": "rubber", "west": "rubber"}, name="treadle_rubber"))
    return els


def _pedal_panel(p, t):
    """效果器面板：顶面贴图（阅读方向）；u = X1 − x，v = Z1 − z。"""
    ref = Gr.write_texture(t["top"])
    W, D = X1 - X0, Z1 - Z0
    knobs = [(X1 - x, Z1 - z, 0.75, i, None, p["cap"], (245, 245, 245), p["ink"]) for i, (x, z) in enumerate(knob_pos(p))]
    if p["style"] == "round":
        sw = (X1 - 9.0, Z1 - 5.5, X1 - 7.0, Z1 - 3.5)
    elif p["style"] == "pad":
        sw = (X1 - 11.0, Z1 - 7.0, X1 - 5.0, Z1 - 2.0)
    else:
        sw = (0, Z1 - 7.5, W, D)
    led = (X1 - 8.5, Z1 - 14.0, X1 - 7.5, Z1 - 13.5)
    scr = None
    if p.get("screen"):
        x0, z0, x1, z1 = SCREEN
        scr = (X1 - x1, Z1 - z1, X1 - x0, Z1 - z0)
    write_panel(p["id"], ref, (0, 0, W, D), knobs, switch=sw, led=led, screen=scr)


def gen_pedals():
    import gen_gear_refined as RF                    # 精修版（试点）：在 RF.REFINED 里的效果器走新零件库
    for p in PEDALS:
        if p["id"] in RF.REFINED:
            RF.write_pedal(p, write_panel, PEDAL_DISPLAY)
            continue
        t = pedal_textures(p)
        pid = p["id"]
        Gr.write_model(f"item/{pid}_on", pedal_elements(p, True), t, {"display": PEDAL_DISPLAY})
        _pedal_panel(p, t)
        Gr.write_model(f"item/{pid}", pedal_elements(p, False), t, {
            "display": PEDAL_DISPLAY,
            "overrides": [{"predicate": {f"{Gr.MOD}:on": 1}, "model": f"{Gr.MOD}:item/{pid}_on"}]})


# ------------------------------------------------------------------ 箱头与箱体（英式：JCM800 式箱头 + 1960 式 4×12 箱体）
TOLEX = (24, 23, 24)
CREAM = (232, 224, 200)
GOLD = (196, 160, 82)
LEATHER = (46, 34, 24)
AMP_BRAND = "Crownwell"


HEAD_KNOB_X = (4.5, 6.0, 7.5, 9.0, 10.5, 12.0)


def amp_head():
    """英式箱头（精修版在 gen_gear_refined.py）。"""
    import gen_gear_refined as RF
    RF.amp_head(write_panel)


def cabinet():
    """英式 4×12（精修版在 gen_gear_refined.py）。"""
    import gen_gear_refined as RF
    RF.cabinet()


# ------------------------------------------------------------------ 效果器板（一格一块拼起来）、线材、无线接收器
CABLE_DISPLAY = {
    "gui": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.5, 0.5, 0.5]},
    "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
    "thirdperson_righthand": {"rotation": [0, 0, 0], "translation": [0, 2, 1], "scale": [0.45, 0.45, 0.45]},
    "thirdperson_lefthand": {"rotation": [0, 0, 0], "translation": [0, 2, 1], "scale": [0.45, 0.45, 0.45]},
    "firstperson_righthand": {"rotation": [0, -20, 10], "translation": [1, 3, 0], "scale": [0.6, 0.6, 0.6]},
    "firstperson_lefthand": {"rotation": [0, 20, -10], "translation": [1, 3, 0], "scale": [0.6, 0.6, 0.6]},
}


def receiver():
    """无线接收器（精修版在 gen_gear_refined.py）。"""
    import gen_gear_refined as RF
    RF.receiver()


# ------------------------------------------------------------------ 二合一音箱（美式干净：Twin Reverb 式 2×12）
SILVER = (184, 186, 190)       # 银色面网（细闪由 cloth 质感给）
PANEL = (20, 20, 22)           # 黑色控制面板
WHITE = (244, 244, 240)        # 面板字
LOGO = (236, 236, 242)         # 面网上的镀铬品牌字（黑描边）
COMBO_BRAND = "Fendrix"
COMBO_MODEL = "TWINLINE REVERB"
CW, CH, CZ0, CZ1 = 16, 13, 4.5, 11.5
COMBO_KNOBS_U = (5.5, 7.0, 8.5, 10.0, 11.5, 13.0)      # 放在 0.5 格上：模型方块会吸附到 0.5，刻度记号要对得上    # 正面看从左到右：音量、高音、中音、低音、混响、总音量
COMBO_JACKS_U = (1.5, 3.0)


def combo_twin():
    """美式 2×12 一体音箱（精修版在 gen_amps_refined.py）。"""
    import gen_amps_refined as RA
    RA.combo_twin(write_panel)


# ------------------------------------------------------------------ 二合一音箱（英式 A 类：AC30 Top Boost 式 2×12）
DIAMOND_A = (84, 56, 38)       # 棕色菱格面网底色
DIAMOND_B = (132, 96, 62)      # 菱格线（浅褐）
PIPING = (234, 228, 214)       # 白色滚边
COPPER = (178, 106, 62)        # 顶部铜色面板
AC_INK = (32, 22, 14)
AC_PRINT = (242, 226, 186)     # 铜色面板上的奶白丝印
AC_BRAND = "Voxley"
AC_MODEL = "AV-30 TOP BOOST"
AC_KNOBS_U = (5.5, 7.0, 8.5, 10.0, 11.5, 13.0)   # 顶部面板，正面看从左到右：音量、高音、低音、中音、削减、总音量
AC_JACKS_U = (1.5, 3.0)
AC_PANEL_V = (0.5, 3.0)        # 顶面贴图（rotation 180）上面板的 v 范围：z 11..8.5
AC_KNOB_V = 2.0                # 旋钮中心 z = 11.5 − 2.0 = 9.5


def combo_ac():
    """英式 A 类 2×12 一体音箱（精修版在 gen_amps_refined.py）。"""
    import gen_amps_refined as RA
    RA.combo_ac(write_panel)


# ------------------------------------------------------------------ 高增益箱头 + 4×12（Rectifier 式）
RECTO_BRAND = "Mesquite"
RECTO_MODEL = "DUAL RECTRON"
RECTO_INK = (18, 18, 20)


def amp_head_recto():
    """高增益箱头（精修版在 gen_amps_refined.py）。"""
    import gen_amps_refined as RA
    RA.amp_head_recto(write_panel)


def cabinet_recto():
    """高增益 4×12 箱体（精修版在 gen_amps_refined.py）。"""
    import gen_amps_refined as RA
    RA.cabinet_recto()


# ------------------------------------------------------------------ 厚重英式箱头（Rockerverb 式）
ORANGE_TOLEX = (222, 106, 26)
RV_BRAND = "Clementine"
RV_MODEL = "ROCKVAULT 50"
RV_ORANGE = (240, 124, 32)


def amp_head_rockvault():
    """厚重英式箱头（精修版在 gen_amps_refined.py）。"""
    import gen_amps_refined as RA
    RA.amp_head_rockvault(write_panel)


def _blockstate(bid):
    import json
    v = {f"facing={f}": ({"model": f"{Gr.MOD}:block/{bid}"} | ({"y": r} if r else {}))
         for f, r in (("north", 0), ("east", 90), ("south", 180), ("west", 270))}
    path = os.path.join(Gr.ASSETS, "blockstates", bid + ".json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"variants": v}, f, indent=1)


def _item_parent(bid):
    import json
    path = os.path.join(Gr.ASSETS, "models", "item", bid + ".json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"parent": f"{Gr.MOD}:block/{bid}"}, f, indent=1)


def main():
    Gr.clear_generated()
    gen_pedals()
    amp_head()
    cabinet()
    combo_twin()
    combo_ac()
    amp_head_recto()
    cabinet_recto()
    amp_head_rockvault()
    import gen_small_refined            # 效果器板、线材
    gen_small_refined.pedalboards()
    gen_small_refined.cables()
    receiver()
    import gen_compact                  # 唱机、刻录机、录音台主机、监听音箱（只留设备，不带家具）
    gen_compact.compact()
    import gen_gui_panels               # 操作界面的实物底图：读上面写好的模型，必须最后跑
    gen_gui_panels.main()
    import gen_gui_devices              # 录音台、刻录机、唱机的界面底图
    gen_gui_devices.main()
    print(f"gear: pedals {len(PEDALS)}, amp head, cabinet, combo, pedalboard, 4 cables, receiver, recording desk, record player, "
          "disc burner")


if __name__ == "__main__":
    sys.exit(main())
