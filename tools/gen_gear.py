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
import gen_desk  # noqa: E402
import gen_turntable  # noqa: E402
import gen_lathe  # noqa: E402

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
    for p in PEDALS:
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
GRILLE = (40, 37, 34)
LEATHER = (46, 34, 24)
AMP_BRAND = "Crownwell"


def _common_tex():
    return {
        "tolex": Gr.flat(TOLEX, "tolex", edge=False),
        "chrome": Gr.flat(CHROME, "chrome"),
        "leather": Gr.flat(LEATHER, "matte"),
        "jewel": Gr.flat((220, 30, 30), "led_on", edge=False),
        "jack": Gr.flat((18, 18, 18), "rubber", edge=False),
    }


def _corners(x0, x1, y0, y1, z0, z1, s, tex="chrome"):
    out = []
    for x in (x0, x1 - s):
        for y in (y0, y1 - s):
            for z in (z0, z1 - s):
                out.append(Gr.box(x, y, z, x + s, y + s, z + s, {f: tex for f in ("north", "south", "east", "west", "up", "down")}, name="corner"))
    return out


HEAD_KNOB_X = (4.5, 6.0, 7.5, 9.0, 10.5, 12.0)


def _head_panel(dev_id, front, order, names, cap, ptr, tick):
    """箱头面板：正面贴图 15×7 单位；order/names 按观众从左到右（u 从小到大）给参数下标与旋钮名。"""
    xs = sorted(HEAD_KNOB_X, reverse=True)          # x 大 = 观众左
    knobs = [(15.5 - x, 5.5, 0.5, order[i], names[i], cap, ptr, tick) for i, x in enumerate(xs)]
    write_panel(dev_id, Gr.write_texture(front), (0, 0, 15, 7), knobs)


def amp_head():
    """正面朝北（z=5）：上沿皮面、奶白滚边、面网 + 可读品牌名、滚边、金色面板（6 旋钮刻度）。"""
    W, Hh = 15, 7
    cw, ch = W * 2, Hh * 2

    def paint(i, j):
        if j == 0 or j == ch - 1 or i in (0, cw - 1):
            return (TOLEX, "tolex", 120)
        if j in (1, 8):
            return (CREAM, "plastic", 140)
        if 2 <= j <= 7:
            return (GRILLE, "cloth", 118)
        return (GOLD, "gold", 132)
    front = Gr.face(W, Hh, paint)
    Gr.text(front, AMP_BRAND, W / 2, 1.3, CREAM, scale=2)
    Gr.text(front, "CROWN LEAD 100", W / 2, 3.0, CREAM)      # 致敬型号名，不用原厂型号
    for k, x in enumerate((4.5, 6.0, 7.5, 9.0, 10.5, 12.0)):
        Gr.mark(front, 15.5 - x, 4.65, 3, 1, (30, 26, 18))   # 金面板上旋钮的刻度记号（正面看 x 左右镜像）
    back = Gr.face(W, Hh, lambda i, j: ((GRILLE, "cloth", 118) if (2 <= i <= cw - 3 and 2 <= j <= ch - 3) else (TOLEX, "tolex", 120)))
    t = _common_tex()
    t.update({"front": front, "back": back,
              "knob": Gr.face(1, 1, lambda i, j: ((30, 26, 18) if (i == 1 and j == 0) else (206, 172, 90), "gold", 140))})
    els = [Gr.box(0.5, 0, 5, 15.5, 7, 12, {"north": ("front", [0, 0, W, Hh]), "south": ("back", [0, 0, W, Hh]),
                                          "east": "tolex", "west": "tolex", "up": "tolex", "down": "tolex"}, name="front")]
    for x in (4.5, 6.0, 7.5, 9.0, 10.5, 12.0):
        els.append(Gr.box(x - 0.5, 1, 4.5, x + 0.5, 2, 5, {"north": "knob", "east": "jack", "west": "jack", "up": "jack", "down": "jack"}, name="knob"))
    els.append(Gr.box(13, 1, 4.5, 14, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="jack"))
    els.append(Gr.box(14, 1, 4.5, 15, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="jack"))
    els.append(Gr.box(1, 1, 4.5, 2, 2, 5, {f: "jewel" for f in ("north", "east", "west", "up", "down")}, name="jewel", emissive=True))
    for x in (2.5, 3.5):
        els.append(Gr.box(x, 1, 4, x + 0.5, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="toggle"))
    els.append(Gr.box(5, 7, 8, 11, 7.5, 9, {f: "leather" for f in ("north", "south", "east", "west", "up")}, name="handle"))
    els += _corners(0, 16, 0, 7.5, 4.5, 12.5, 1)
    Gr.write_model("block/amp_head_brit", els, t, {"parent": "minecraft:block/block"})
    # JCM800 式面板从左到右：临场感、低音、中音、高音、总音量、增益
    _head_panel("amp_head_brit", front, (4, 1, 2, 3, 5, 0), ("presence", "bass", "middle", "treble", "master", "gain"),
                (206, 172, 90), (30, 26, 18), (30, 26, 18))


def cabinet():
    """1960 式 4×12：正面面网（编织）+ 奶白滚边内框 + 右上角黑底品牌名牌；四角护角、两侧皮提手、背面接线板。"""
    W, Hh = 15, 15
    cw, ch = W * 2, Hh * 2

    def paint(i, j):
        if i in (0, cw - 1) or j in (0, ch - 1):
            return (TOLEX, "tolex", 120)
        if i in (1, cw - 2) or j in (1, ch - 2):
            return (CREAM, "plastic", 140)
        if 17 <= i <= 27 and 3 <= j <= 6:
            return (TOLEX, "plastic", 140)            # 名牌底板
        return ((62, 57, 50), "cloth", 118)
    front = Gr.face(W, Hh, paint)
    Gr.text(front, AMP_BRAND, 11.25, 1.85, CREAM)
    back = Gr.face(W, Hh, lambda i, j: ((CHROME, "chrome", 140) if (10 <= i <= 19 and 21 <= j <= 26) else (TOLEX, "tolex", 120)))
    t = _common_tex()
    t.update({"front": front, "back": back})
    els = [Gr.box(0.5, 0.5, 3, 15.5, 15.5, 14, {"north": ("front", [0, 0, W, Hh]), "south": ("back", [0, 0, W, Hh]),
                                               "east": "tolex", "west": "tolex", "up": "tolex", "down": "tolex"}, name="front")]
    els += _corners(0, 16, 0, 16, 2.5, 14.5, 1.5)
    for x0, x1 in ((0, 0.5), (15.5, 16)):
        els.append(Gr.box(x0, 7, 6.5, x1, 8.5, 10.5, {f: "leather" for f in ("north", "south", "east", "west", "up", "down")}, name="side_handle"))
    for x in (2, 12.5):
        for z in (4, 12):
            els.append(Gr.box(x, 0, z, x + 1.5, 0.5, z + 1.5, {f: "jack" for f in ("north", "south", "east", "west", "down")}, name="foot"))
    Gr.write_model("block/cabinet_brit_412", els, t, {"parent": "minecraft:block/block"})


# ------------------------------------------------------------------ 效果器板（一格一块拼起来）、线材、无线接收器
ALU = (172, 174, 178)
VELCRO = (24, 24, 26)


def pedalboard():
    """铝合金边框 + 黑色魔术贴面板（面板顶 y=2.5，PedalboardRenderer 的 DECK_Y）+ 橡胶脚。"""
    t = {"alu": Gr.flat(ALU, "chrome"), "velcro": Gr.flat(VELCRO, "cloth", edge=False),
         "rubber": Gr.flat(RUBBER, "rubber", edge=False)}
    all6 = ("north", "south", "east", "west", "up", "down")
    els = [
        Gr.box(0.5, 0.5, 2, 15.5, 2.5, 14, {"up": "velcro", "north": "alu", "south": "alu", "east": "alu", "west": "alu", "down": "alu"}, name="deck"),
        Gr.box(0, 0.5, 1.5, 0.5, 3, 14.5, {f: "alu" for f in all6}, name="rail_left"),
        Gr.box(15.5, 0.5, 1.5, 16, 3, 14.5, {f: "alu" for f in all6}, name="rail_right"),
        Gr.box(0.5, 0.5, 1.5, 15.5, 1.5, 2, {f: "alu" for f in all6}, name="front_lip"),
        Gr.box(0.5, 0.5, 14, 15.5, 3, 14.5, {f: "alu" for f in all6}, name="back_rail"),
    ]
    for x in (0.5, 14.5):
        for z in (2, 13):
            els.append(Gr.box(x, 0, z, x + 1, 0.5, z + 1, {f: "rubber" for f in all6}, name="foot"))
    Gr.write_model("block/pedalboard_small", els, t, {"parent": "minecraft:block/block"})


CABLES = [
    ("instrument_cable_3m", (28, 28, 30), (230, 230, 230), 1.0, "3M"),
    ("instrument_cable_6m", (40, 40, 44), (220, 60, 60), 1.0, "6M"),
    ("patch_cable", (60, 140, 230), (240, 200, 40), 0.5, ""),
    ("speaker_cable", (55, 55, 62), (240, 150, 40), 1.5, "SPK"),
]
CABLE_DISPLAY = {
    "gui": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.5, 0.5, 0.5]},
    "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
    "thirdperson_righthand": {"rotation": [0, 0, 0], "translation": [0, 2, 1], "scale": [0.45, 0.45, 0.45]},
    "thirdperson_lefthand": {"rotation": [0, 0, 0], "translation": [0, 2, 1], "scale": [0.45, 0.45, 0.45]},
    "firstperson_righthand": {"rotation": [0, -20, 10], "translation": [1, 3, 0], "scale": [0.6, 0.6, 0.6]},
    "firstperson_lefthand": {"rotation": [0, 20, -10], "translation": [1, 3, 0], "scale": [0.6, 0.6, 0.6]},
}


def cable(cid, rgb, label, thick, tag):
    """方形两圈线卷 + 扎带标签（可读长度/类型）+ 一个镀铬插头。"""
    t = {"cable": Gr.flat(rgb, "rubber", edge=False), "metal": Gr.flat(CHROME, "chrome")}
    lab = Gr.face(2, 2.5, lambda i, j: (label, "plastic", 135))
    if tag:
        Gr.text(lab, tag, 1, 0.9, Gr.PF.ink_for(label))
    t["label"] = lab
    all6 = ("north", "south", "east", "west", "up", "down")
    th = max(0.5, thick)
    els = []
    for inset in (0.0, 2.0):
        x0, x1, y0, y1 = 3 + inset, 13 - inset, 3 + inset, 13 - inset
        for b in ((x0, y0, x1, y0 + th), (x0, y1 - th, x1, y1), (x0, y0, x0 + th, y1), (x1 - th, y0, x1, y1)):
            els.append(Gr.box(b[0], b[1], 7.5, b[2], b[3], 7.5 + th, {f: "cable" for f in all6}))
    els.append(Gr.box(7, 2.5, 7, 9, 5, 8.5 + th, {"south": ("label", [0, 0, 2, 2.5]), "north": "cable", "east": "cable",
                                                 "west": "cable", "up": "cable", "down": "cable"}, name="label"))
    els.append(Gr.box(11.5, 13, 7.5, 12.5, 15.5, 8.5, {f: "metal" for f in all6}, name="plug"))
    els.append(Gr.box(11, 12, 7, 13, 13.5, 9, {f: "cable" for f in all6}, name="plug_boot"))
    Gr.write_model(f"item/{cid}", els, t, {"display": CABLE_DISPLAY})


def receiver():
    """无线接收器：黑色拉丝外壳、天线、绿色指示灯、正面插孔，顶上可读品牌名。"""
    top = Gr.face(6, 5, lambda i, j: ((42, 42, 46), "black_metal", 128))
    Gr.text(top, "RIFF", 3, 1.8, (210, 210, 214))
    t = {"body": Gr.flat((42, 42, 46), "black_metal"), "top": top, "chrome": Gr.flat(CHROME, "chrome"),
         "led": Gr.flat((60, 200, 90), "led_on", edge=False)}
    all5 = ("north", "south", "east", "west", "down")
    els = [
        Gr.box(5, 0, 5, 11, 3, 10, {"up": ("top", [0, 0, 6, 5], 180), **{f: "body" for f in all5}}, name="body"),   # 字头朝正面
        Gr.box(9.5, 3, 8, 10.5, 8, 9, {f: "body" for f in ("north", "south", "east", "west", "up")}, name="antenna"),
        Gr.box(6, 1.5, 4.5, 7, 2.5, 5, {f: "led" for f in ("north", "east", "west", "up", "down")}, name="led", emissive=True),
        Gr.box(7.5, 1, 4.5, 8.5, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="jack"),
    ]
    Gr.write_model("block/wireless_receiver", els, t, {"parent": "minecraft:block/block"})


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
KNOB_Y = (10.0, 11.0)


def _logo(img, s, u, v, scale):
    """镀铬字 + 一圈黑描边（在银色面网上也读得清）。"""
    for dx, dy in ((-1, -1), (0, -1), (1, -1), (-1, 0), (1, 0), (-1, 1), (0, 1), (1, 1)):
        w = Gr.PF.text_width(s, scale)
        x = int(round(u * Gr.PX - w / 2)) + dx
        Gr.PF.stamp(img, s, x, int(round(v * Gr.PX)) + dy, (16, 16, 18), scale=scale,
                    canvas=img.info["pbr"], material="plastic", height=146)
    w = Gr.PF.text_width(s, scale)
    Gr.PF.stamp(img, s, int(round(u * Gr.PX - w / 2)), int(round(v * Gr.PX)), LOGO, scale=scale,
                canvas=img.info["pbr"], material="chrome", height=150)


def _back_paint(i, j):
    cw, ch = CW * 2, CH * 2
    if i in (0, cw - 1) or j in (0, ch - 1) or j <= 7:
        return (TOLEX, "tolex", 120)           # 上方背板（装电子管/底盘）
    if j in (8, 20):
        return (TOLEX, "tolex", 120)           # 中间横档
    # 下方开口：两只 12 寸喇叭的背面（磁铁）
    for cx in (9.5, 22.5):
        if (i - cx) ** 2 + ((j - 14.5) * 1.0) ** 2 <= 9:
            return ((120, 120, 124), "black_metal", 126) if (i - cx) ** 2 + (j - 14.5) ** 2 > 3 else ((60, 60, 64), "black_metal", 132)
    return ((10, 10, 10), "matte", 100)


def _open_back():
    return Gr.face(CW, CH, _back_paint)


def combo_twin():
    """正面朝北（z=4.5）：上方黑色控制面板（型号字 + 旋钮刻度）、银色饰条、银色面网 + 品牌字；背面开背露出两只喇叭。"""
    cw, ch = CW * 2, CH * 2
    panel_rows = range(1, 7)        # 面板：y 12.5..9.5

    def paint(i, j):
        if i in (0, cw - 1) or j in (0, ch - 1):
            return (TOLEX, "tolex", 120)
        if j in panel_rows:
            return (PANEL, "plastic", 132)
        if j == 7:
            return (CHROME, "chrome", 136)           # 面板下沿的银色饰条
        return (SILVER, "cloth", 118)
    front = Gr.face(CW, CH, paint)
    Gr.text(front, COMBO_MODEL, 9.4, 0.75, WHITE)
    for u in COMBO_KNOBS_U:
        for k in range(5):        # 旋钮下方 0–10 刻度点
            Gr.mark(front, u - 0.5 + k * 0.25, 3.15, 1, 1, WHITE)
    for u in COMBO_JACKS_U:
        Gr.mark(front, u, 2.0 + 0.95, 3, 1, WHITE)
    lw = Gr.PF.text_width(COMBO_BRAND, 2) / Gr.PX
    _logo(front, COMBO_BRAND, 1.25 + lw / 2, 4.5, 2)        # 面网左上角（真机的位置），左边留出皮面框

    back = _open_back()
    t = _common_tex()
    t.update({"front": front, "back": back,
              "knob": Gr.face(1, 1, lambda i, j: (WHITE if (i == 1 and j == 0) else (18, 18, 20), "plastic", 140)),
              "knob_side": Gr.flat((16, 16, 18), "plastic", edge=False)})
    els = [Gr.box(0, 0, CZ0, CW, CH, CZ1, {"north": ("front", [0, 0, CW, CH]), "south": ("back", [0, 0, CW, CH]),
                                           "east": "tolex", "west": "tolex", "up": "tolex", "down": "tolex"}, name="front")]
    y0, y1 = KNOB_Y
    for u in COMBO_KNOBS_U:
        x = CW - u
        els.append(Gr.box(x - 0.5, y0, CZ0 - 0.5, x + 0.5, y1, CZ0, {"north": "knob", "east": "knob_side", "west": "knob_side",
                                                                     "up": "knob_side", "down": "knob_side"}, name="knob"))
    for u in COMBO_JACKS_U:
        x = CW - u
        els.append(Gr.box(x - 0.5, y0, CZ0 - 0.5, x + 0.5, y1, CZ0, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="jack"))
    els.append(Gr.box(CW - 15.0 - 0.5, y0, CZ0 - 0.5, CW - 15.0 + 0.5, y1, CZ0,
                      {f: "jewel" for f in ("north", "east", "west", "up", "down")}, name="jewel", emissive=True))
    els.append(Gr.box(5.5, CH, 7.5, 10.5, CH + 1, 8.5, {f: "leather" for f in ("north", "south", "east", "west", "up")}, name="handle"))
    Gr.write_model("block/amp_combo_twin", els, t, {"parent": "minecraft:block/block"})
    names = ("volume", "treble", "middle", "bass", "reverb", "master")
    order = (0, 3, 2, 1, 4, 5)
    kv = CH - (KNOB_Y[0] + KNOB_Y[1]) / 2
    write_panel("amp_combo_twin", Gr.write_texture(front), (0, 0, CW, 6.5),
                [(u, kv, 0.5, order[i], names[i], (18, 18, 20), WHITE, WHITE) for i, u in enumerate(COMBO_KNOBS_U)])
    _blockstate("amp_combo_twin")
    _item_parent("amp_combo_twin")


# ------------------------------------------------------------------ 二合一音箱（英式 A 类：AC30 Top Boost 式 2×12）
DIAMOND_A = (84, 56, 38)       # 棕色菱格面网底色
DIAMOND_B = (132, 96, 62)      # 菱格线（浅褐）
PIPING = (234, 228, 214)       # 白色滚边
COPPER = (178, 106, 62)        # 顶部铜色面板
AC_INK = (32, 22, 14)
AC_BRAND = "Voxley"
AC_MODEL = "AV-30 TOP BOOST"
AC_KNOBS_U = (5.5, 7.0, 8.5, 10.0, 11.5, 13.0)   # 顶部面板，正面看从左到右：音量、高音、低音、中音、削减、总音量
AC_JACKS_U = (1.5, 3.0)
AC_PANEL_V = (0.5, 3.0)        # 顶面贴图（rotation 180）上面板的 v 范围：z 11..8.5
AC_KNOB_V = 2.0                # 旋钮中心 z = 11.5 − 2.0 = 9.5


def combo_ac():
    """正面朝北：黑皮面 + 白色滚边框 + 棕色菱格面网 + 上方居中的金边品牌牌；顶部后方铜色面板 + 奶白鸡头旋钮。"""
    cw, ch = CW * 2, CH * 2
    plate = (8, 23, 3, 7)           # 品牌牌：格 i 8..23、j 3..7

    def paint(i, j):
        if i in (0, cw - 1) or j in (0, ch - 1):
            return (TOLEX, "tolex", 120)
        if i in (1, cw - 2) or j in (1, ch - 2):
            return (PIPING, "plastic", 138)
        i0, i1, j0, j1 = plate
        if i0 <= i <= i1 and j0 <= j <= j1:
            edge = i in (i0, i1) or j in (j0, j1)
            return (GOLD, "gold", 140) if edge else ((22, 16, 12), "plastic", 136)
        if (i + j) % 6 == 0 or (i - j) % 6 == 0:
            return (DIAMOND_B, "cloth", 122)
        return (DIAMOND_A, "cloth", 116)
    front = Gr.face(CW, CH, paint)
    _logo_plain(front, AC_BRAND, CW / 2, 2.0, PIPING, 2)

    D = CZ1 - CZ0
    tw, td = int(CW * 2), int(D * 2)
    pv0, pv1 = AC_PANEL_V

    def top_paint(i, j):
        if 2 <= i <= tw - 3 and pv0 * 2 <= j < pv1 * 2:
            edge = i in (2, tw - 3) or j in (int(pv0 * 2), int(pv1 * 2) - 1)
            return (Gr.shade(COPPER, 0.8) if edge else COPPER, "gold", 128 if edge else 134)
        return (TOLEX, "tolex", 120)
    top = Gr.face(CW, D, top_paint)
    Gr.text(top, AC_MODEL, 9.4, 0.75, AC_INK)
    for u in AC_KNOBS_U:
        for k in range(5):
            Gr.mark(top, u - 0.5 + k * 0.25, AC_KNOB_V + 0.6, 1, 1, AC_INK)
    for u in AC_JACKS_U:
        Gr.mark(top, u, AC_KNOB_V + 0.6, 3, 1, AC_INK)

    t = _common_tex()
    t.update({"front": front, "back": _open_back(), "top": top,
              "knob": Gr.face(1, 1, lambda i, j: (AC_INK if (i == 1 and j == 0) else (232, 222, 196), "plastic", 140)),
              "knob_side": Gr.flat((214, 204, 178), "plastic", edge=False)})
    els = [Gr.box(0, 0, CZ0, CW, CH, CZ1, {"north": ("front", [0, 0, CW, CH]), "south": ("back", [0, 0, CW, CH]),
                                           "up": ("top", [0, 0, CW, D], 180),
                                           "east": "tolex", "west": "tolex", "down": "tolex"}, name="front")]
    kz = CZ1 - AC_KNOB_V
    for u in AC_KNOBS_U:
        x = CW - u
        els.append(Gr.box(x - 0.5, CH, kz - 0.5, x + 0.5, CH + 1, kz + 0.5,
                          {"up": ("knob", [0, 0, 1, 1], 180), "north": "knob_side", "south": "knob_side",
                           "east": "knob_side", "west": "knob_side"}, name="knob"))
    for u in AC_JACKS_U:
        x = CW - u
        els.append(Gr.box(x - 0.5, CH, kz - 0.5, x + 0.5, CH + 0.5, kz + 0.5,
                          {f: "chrome" for f in ("up", "north", "south", "east", "west")}, name="jack"))
    els.append(Gr.box(0.5, CH, kz - 0.5, 1.5, CH + 0.5, kz + 0.5,
                      {f: "jewel" for f in ("up", "north", "south", "east", "west")}, name="jewel", emissive=True))
    els.append(Gr.box(5.5, CH, 6, 10.5, CH + 1, 7, {f: "leather" for f in ("north", "south", "east", "west", "up")}, name="handle"))
    Gr.write_model("block/amp_combo_ac", els, t, {"parent": "minecraft:block/block"})
    names = ("volume", "treble", "bass", "middle", "cut", "master")
    order = (0, 3, 1, 2, 4, 5)
    write_panel("amp_combo_ac", Gr.write_texture(top), (0, 0, CW, 3.5),
                [(u, AC_KNOB_V, 0.5, order[i], names[i], (232, 222, 196), AC_INK, AC_INK) for i, u in enumerate(AC_KNOBS_U)])
    _blockstate("amp_combo_ac")
    _item_parent("amp_combo_ac")


def _logo_plain(img, s, u, v, rgb, scale):
    w = Gr.PF.text_width(s, scale)
    Gr.PF.stamp(img, s, int(round(u * Gr.PX - w / 2)), int(round(v * Gr.PX)), rgb, scale=scale,
                canvas=img.info["pbr"], material="plastic", height=150)


# ------------------------------------------------------------------ 高增益箱头 + 4×12（Rectifier 式）
BLACK_GRILLE = (30, 30, 32)
RECTO_BRAND = "Mesquite"
RECTO_MODEL = "DUAL RECTRON"
RECTO_INK = (18, 18, 20)


def _diamond_plate(i, j):
    """镀铬菱纹板：错开排列的凸起小菱块（只差高度和一点亮度，不画花）。"""
    raised = (i % 4 == 0 and j % 2 == 0) or (i % 4 == 2 and j % 2 == 1)
    return (Gr.shade(CHROME, 1.06) if raised else CHROME, "chrome", 142 if raised else 128)


def amp_head_recto():
    """与英式箱头同外形/插孔：上部黑色面网 + 镀铬品牌字，下部镀铬菱纹面板 + 黑色旋钮与型号字。"""
    W, Hh = 15, 7
    cw, ch = W * 2, Hh * 2

    def paint(i, j):
        if j == 0 or j == ch - 1 or i in (0, cw - 1):
            return (TOLEX, "tolex", 120)
        if j <= 6:
            return (BLACK_GRILLE, "cloth", 116)
        return _diamond_plate(i, j)
    front = Gr.face(W, Hh, paint)
    _logo_plain(front, RECTO_BRAND, W / 2, 0.9, LOGO, 2)
    Gr.text(front, RECTO_MODEL, W / 2, 3.75, RECTO_INK)
    for x in (4.5, 6.0, 7.5, 9.0, 10.5, 12.0):
        Gr.mark(front, 15.5 - x, 4.7, 3, 1, RECTO_INK)
    back = Gr.face(W, Hh, lambda i, j: ((BLACK_GRILLE, "cloth", 118) if (2 <= i <= cw - 3 and 2 <= j <= ch - 3) else (TOLEX, "tolex", 120)))
    t = _common_tex()
    t.update({"front": front, "back": back, "corner": Gr.flat((58, 58, 62), "black_metal"),
              "knob": Gr.face(1, 1, lambda i, j: ((240, 240, 240) if (i == 1 and j == 0) else (20, 20, 22), "plastic", 140))})
    els = [Gr.box(0.5, 0, 5, 15.5, 7, 12, {"north": ("front", [0, 0, W, Hh]), "south": ("back", [0, 0, W, Hh]),
                                          "east": "tolex", "west": "tolex", "up": "tolex", "down": "tolex"}, name="front")]
    for x in (4.5, 6.0, 7.5, 9.0, 10.5, 12.0):
        els.append(Gr.box(x - 0.5, 1, 4.5, x + 0.5, 2, 5, {"north": "knob", "east": "jack", "west": "jack", "up": "jack", "down": "jack"}, name="knob"))
    els.append(Gr.box(13, 1, 4.5, 14, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="jack"))
    els.append(Gr.box(14, 1, 4.5, 15, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="jack"))
    els.append(Gr.box(1, 1, 4.5, 2, 2, 5, {f: "jewel" for f in ("north", "east", "west", "up", "down")}, name="jewel", emissive=True))
    for x in (2.5, 3.5):
        els.append(Gr.box(x, 1, 4, x + 0.5, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="toggle"))
    els.append(Gr.box(5, 7, 8, 11, 7.5, 9, {f: "leather" for f in ("north", "south", "east", "west", "up")}, name="handle"))
    els += _corners(0, 16, 0, 7.5, 4.5, 12.5, 1, "corner")
    Gr.write_model("block/amp_head_recto", els, t, {"parent": "minecraft:block/block"})
    _head_panel("amp_head_recto", front, (0, 3, 2, 1, 4, 5), ("gain", "treble", "middle", "bass", "presence", "master"),
                (20, 20, 22), (240, 240, 240), RECTO_INK)
    _blockstate("amp_head_recto")
    _item_parent("amp_head_recto")


def cabinet_recto():
    """闭背 4×12：黑色面网 + 镀铬品牌字、黑色金属护角、两侧提手。外形与英式箱体一致（可叠放）。"""
    W, Hh = 15, 15
    cw, ch = W * 2, Hh * 2

    def paint(i, j):
        if i in (0, cw - 1) or j in (0, ch - 1):
            return (TOLEX, "tolex", 120)
        return (BLACK_GRILLE, "cloth", 116)
    front = Gr.face(W, Hh, paint)
    _logo_plain(front, RECTO_BRAND, W / 2, 1.2, LOGO, 2)
    back = Gr.face(W, Hh, lambda i, j: ((CHROME, "chrome", 140) if (10 <= i <= 19 and 21 <= j <= 26) else (TOLEX, "tolex", 120)))
    t = _common_tex()
    t.update({"front": front, "back": back, "corner": Gr.flat((58, 58, 62), "black_metal")})
    els = [Gr.box(0.5, 0.5, 3, 15.5, 15.5, 14, {"north": ("front", [0, 0, W, Hh]), "south": ("back", [0, 0, W, Hh]),
                                               "east": "tolex", "west": "tolex", "up": "tolex", "down": "tolex"}, name="front")]
    els += _corners(0, 16, 0, 16, 2.5, 14.5, 1.5, "corner")
    for x0, x1 in ((0, 0.5), (15.5, 16)):
        els.append(Gr.box(x0, 7, 6.5, x1, 8.5, 10.5, {f: "leather" for f in ("north", "south", "east", "west", "up", "down")}, name="side_handle"))
    for x in (2, 12.5):
        for z in (4, 12):
            els.append(Gr.box(x, 0, z, x + 1.5, 0.5, z + 1.5, {f: "jack" for f in ("north", "south", "east", "west", "down")}, name="foot"))
    Gr.write_model("block/cabinet_recto_412", els, t, {"parent": "minecraft:block/block"})
    _blockstate("cabinet_recto_412")
    _item_parent("cabinet_recto_412")


# ------------------------------------------------------------------ 厚重英式箱头（Rockerverb 式）
ORANGE_TOLEX = (222, 106, 26)
BASKET_A = (198, 180, 142)     # 米色编织面网
BASKET_B = (178, 160, 124)
CREAM_PANEL = (232, 226, 208)
RV_BRAND = "Clementine"
RV_MODEL = "ROCKVAULT 50"
RV_ORANGE = (240, 124, 32)


def amp_head_rockvault():
    """橙色皮面；上部米色编织面网 + 居中黑底橙字品牌牌；下部奶白面板 + 黑色旋钮/型号字。外形与插孔同英式箱头。"""
    W, Hh = 15, 7
    cw, ch = W * 2, Hh * 2

    def paint(i, j):
        if j == 0 or j == ch - 1 or i in (0, cw - 1):
            return (ORANGE_TOLEX, "tolex", 120)
        if j <= 6:
            if 7 <= i <= 22 and 1 <= j <= 4:
                return ((16, 14, 12), "plastic", 136)               # 品牌牌
            weave = ((i // 2) + (j // 2)) % 2                       # 编织：两格一组交错
            return (BASKET_A if weave else BASKET_B, "cloth", 120 if weave else 114)
        return (CREAM_PANEL, "plastic", 132)
    front = Gr.face(W, Hh, paint)
    _logo_plain(front, RV_BRAND, W / 2, 1.0, RV_ORANGE, 1)
    Gr.text(front, RV_MODEL, W / 2, 3.75, RECTO_INK)
    for x in (4.5, 6.0, 7.5, 9.0, 10.5, 12.0):
        Gr.mark(front, 15.5 - x, 4.7, 3, 1, RECTO_INK)
    back = Gr.face(W, Hh, lambda i, j: ((BASKET_B, "cloth", 118) if (2 <= i <= cw - 3 and 2 <= j <= ch - 3) else (ORANGE_TOLEX, "tolex", 120)))
    t = _common_tex()
    t.update({"front": front, "back": back, "tolex": Gr.flat(ORANGE_TOLEX, "tolex", edge=False),
              "corner": Gr.flat((58, 58, 62), "black_metal"),
              "knob": Gr.face(1, 1, lambda i, j: ((240, 240, 240) if (i == 1 and j == 0) else (20, 20, 22), "plastic", 140))})
    els = [Gr.box(0.5, 0, 5, 15.5, 7, 12, {"north": ("front", [0, 0, W, Hh]), "south": ("back", [0, 0, W, Hh]),
                                          "east": "tolex", "west": "tolex", "up": "tolex", "down": "tolex"}, name="front")]
    for x in (4.5, 6.0, 7.5, 9.0, 10.5, 12.0):
        els.append(Gr.box(x - 0.5, 1, 4.5, x + 0.5, 2, 5, {"north": "knob", "east": "jack", "west": "jack", "up": "jack", "down": "jack"}, name="knob"))
    els.append(Gr.box(13, 1, 4.5, 14, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="jack"))
    els.append(Gr.box(14, 1, 4.5, 15, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="jack"))
    els.append(Gr.box(1, 1, 4.5, 2, 2, 5, {f: "jewel" for f in ("north", "east", "west", "up", "down")}, name="jewel", emissive=True))
    for x in (2.5, 3.5):
        els.append(Gr.box(x, 1, 4, x + 0.5, 2, 5, {f: "chrome" for f in ("north", "east", "west", "up", "down")}, name="toggle"))
    els.append(Gr.box(5, 7, 8, 11, 7.5, 9, {f: "leather" for f in ("north", "south", "east", "west", "up")}, name="handle"))
    els += _corners(0, 16, 0, 7.5, 4.5, 12.5, 1, "corner")
    Gr.write_model("block/amp_head_rockvault", els, t, {"parent": "minecraft:block/block"})
    _head_panel("amp_head_rockvault", front, (0, 1, 2, 3, 4, 5), ("gain", "bass", "middle", "treble", "reverb", "master"),
                (20, 20, 22), (240, 240, 240), RECTO_INK)
    _blockstate("amp_head_rockvault")
    _item_parent("amp_head_rockvault")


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
    pedalboard()
    for c in CABLES:
        cable(*c)
    receiver()
    gen_desk.desk()
    gen_turntable.turntable()
    gen_lathe.lathe()
    import gen_compact                  # J3 第二部分试做：去掉家具的单体设备（旧整套暂时保留）
    gen_compact.compact()
    print(f"gear: pedals {len(PEDALS)}, amp head, cabinet, combo, pedalboard, 4 cables, receiver, recording desk, record player, "
          "disc burner")


if __name__ == "__main__":
    sys.exit(main())
