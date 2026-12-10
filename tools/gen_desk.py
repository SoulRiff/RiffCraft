#!/usr/bin/env python3
"""
J2 录音台（"四轨录音台"）：参考台式 4 轨卡带多轨录音机 / 小调音台，生成方块模型 + 贴图 + LabPBR。
与其他设备同一套（tools/models/gear.py：0.5 单位一格的格子层 → 细分质感 → _n/_s 贴图），不手画。
由 gen_gear.main() 调用（它会先清空 gear/gen 贴图目录，所以录音台必须跟着它一起重新生成）：
    python3 tools/gen_gear.py

尺寸来源（只用公开的规格文字，没有下载或描摹任何图片）：
- TASCAM 424MKIII 用户手册"Specifications"页：外形 419 × 115 × 357 mm（W × H × D），4.9 kg。
  https://www.manualsdir.com/manuals/216431/tascam-424mkiii.html?page=44
- Sound On Sound 评测 "Tascam 424 MkIII & 414 MkII"：每个通道条末端是声像旋钮 + 50 mm 推子；
  柱状电平表在显示窗下方，只显示 1–4 轨和立体声总线；走带键是轻触按键。
  https://www.soundonsound.com/reviews/tascam-424-mkiii-414-mkii
规格里没有写面板分区，分区按任务给的典型台式 4 轨：推子在前、走带键在右、电平表窗在后。

换算：宽 419 mm → 16 单位（1 单位 ≈ 26 mm）；深 357 mm → 13.6 → 13.5 单位；后沿高 115 mm → 4.4 → 4.5 单位。
前沿高度规格没给，取 2.5 单位，台面分四级台阶向后升高（像调音台那样略微倾斜；台阶对齐 0.5 格，不用旋转元素）。
50 mm 推子行程 ≈ 1.9 单位 → 推子槽画 2 单位长。
名字是致敬名 "TAPEWELL TW-4"，不用任何真实品牌、型号或 logo。
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import gear as Gr  # noqa: E402

DESK_ID = "recording_desk"
BRAND = "TAPEWELL"
MODEL = "TW-4"

# 外形（朝北设计：正面 z 小、背面 z 大；观众左手边是模型 +x，所以贴图 u = 16 − x）
Z_FRONT, Z_BACK = 1.5, 15.0
FOOT_H = 0.5
# 四级台阶：(z0, z1, 顶面高度)。前→后：推子区、EQ 旋钮区、声像/计数器区、电平表桥
TIERS = [(1.5, 6.0, 2.5), (6.0, 10.0, 3.0), (10.0, 12.5, 3.5), (12.5, 15.0, 4.5)]

BODY = (40, 40, 44)          # 机身深灰塑料
PANEL = (58, 60, 66)         # 面板（略浅的金属灰）
INK = (226, 226, 220)        # 面板字
SLOT = (14, 14, 16)          # 推子槽
CAP = (232, 232, 226)        # 推子帽（白）
CAP_MASTER = (196, 40, 36)   # 总推子帽（红）
KNOB_EQ = (40, 92, 170)      # EQ 旋钮帽（蓝）
KNOB_PAN = (200, 200, 196)   # 声像旋钮帽（灰白）
KEY = (70, 72, 78)           # 走带键
KEY_REC = (190, 36, 32)      # 录音键
LCD = (18, 30, 22)
LCD_INK = (90, 230, 120)
METER_OFF = (20, 24, 20)
LED_G, LED_Y, LED_R = (70, 220, 100), (236, 200, 60), (236, 60, 50)

# 通道条：4 个通道 + 1 个总推子（u = 观众从左到右的中心）
STRIP_U = (1.5, 3.5, 5.5, 7.5)
MASTER_U = 9.5
FADER_Z = (2.5, 4.5)            # 推子槽（z 范围，前推子区）
KNOB_Z = ((6.5, 7.5), (8.5, 9.5))   # 两个 EQ 旋钮（高 / 低）
PAN_Z = (10.5, 11.5)
# 右侧：卡带仓 + 走带键
TRANSPORT_U = (11.0, 12.0, 13.0, 14.0, 15.0)   # 倒带、快进、停止、播放、录音（键宽 1 单位）
KEYS_Z = (2.0, 4.0)
CASSETTE = (10.5, 15.5, 6.5, 9.5)   # u0, u1, z0, z1（卡带仓门，在 EQ 区那一级上）
COUNTER = (11.0, 15.0, 10.5, 12.0)  # 计数器显示窗（u0, u1, z0, z1）
METER = (0.5, 10.0)                 # 电平表窗 u 范围（立在电平表桥的前立面上）
METER_Y = (3.5, 4.5)

ALL6 = ("north", "south", "east", "west", "up", "down")


def _top(z0, z1, extra):
    """一级台阶的顶面贴图：u = 16 − x，v = z1 − z（面上 rotation 180，字头朝后、从正面读）。"""
    D = z1 - z0
    ch = int(D * 2)

    def paint(i, j):
        if j == 0 or j == ch - 1:
            return (Gr.shade(PANEL, 0.85), "black_metal", 118)   # 前后沿一圈略低（倒角）
        return (PANEL, "black_metal", 128)
    img = Gr.face(16, D, paint)
    if extra is not _bridge_tier:              # 通道条之间的分隔细线（电平表桥上是品牌字，不画）
        for k in range(len(STRIP_U)):
            Gr.mark(img, STRIP_U[k] + 1.0, 0.25, 1, int((D - 0.5) * Gr.PX), Gr.shade(PANEL, 0.7))
    extra(img, z1)
    return img


def _fader_tier(img, z1):
    for u in STRIP_U + (MASTER_U,):
        v0 = z1 - FADER_Z[1]
        Gr.mark(img, u, v0, 2, int((FADER_Z[1] - FADER_Z[0]) * Gr.PX), SLOT)   # 推子槽
        for k in range(5):                                                       # 刻度
            Gr.mark(img, u - 0.5, v0 + k * 0.5, 2, 1, INK)
    # 走带键下面的凹槽底板
    Gr.mark(img, 13.0, z1 - KEYS_Z[1] - 0.25, int(5.5 * Gr.PX), int(2.5 * Gr.PX), (24, 24, 26))
    Gr.text(img, "MIX", MASTER_U, z1 - FADER_Z[1] - 0.9, INK)


def _knob_tier(img, z1):
    for u in STRIP_U:
        for z0, zz in KNOB_Z:
            Gr.mark(img, u - 0.75, z1 - zz, 1, 1, INK)       # 旋钮两侧的刻度点
            Gr.mark(img, u + 0.75, z1 - zz, 1, 1, INK)
    Gr.text(img, "HI", 9.5, z1 - KNOB_Z[1][1] + 0.25, INK)
    Gr.text(img, "LO", 9.5, z1 - KNOB_Z[0][1] + 0.25, INK)


def _pan_tier(img, z1):
    for n, u in enumerate(STRIP_U):
        Gr.text(img, str(n + 1), u + 0.75, z1 - PAN_Z[1] + 0.25, INK)    # 通道号
    Gr.text(img, "PAN", 9.5, z1 - PAN_Z[1] + 0.25, INK)
    u0, u1, zz0, zz1 = COUNTER
    Gr.mark(img, (u0 + u1) / 2, z1 - zz1, int((u1 - u0) * Gr.PX), int((zz1 - zz0) * Gr.PX), (20, 20, 22))


def _bridge_tier(img, z1):
    Gr.text(img, BRAND, 4.75, 0.6, INK, scale=2)
    Gr.text(img, MODEL, 13.0, 0.6, INK, scale=2)


def _meter_face():
    """电平表窗（正面）：4 轨 + 左右总线共 6 条横向 LED 柱，左低右高：绿 → 黄 → 红。"""
    W, Hh = METER[1] - METER[0], METER_Y[1] - METER_Y[0]
    cw = int(W * 2)

    def paint(i, j):
        if i in (0, cw - 1):                     # 左右窗框
            return ((30, 30, 32), "plastic", 120)
        return (METER_OFF, "glass", 124)
    img = Gr.face(W, Hh, paint)
    px = img.load()
    cv = img.info["pbr"]
    # 细节层上画 6 条 LED 柱（每条 1 像素高，上下各留 1 像素窗框），亮到不同长度
    levels = (0.7, 0.55, 0.8, 0.45, 0.75, 0.72)
    x0, x1 = int(Gr.PX) // 2 + 1, int(W * Gr.PX) - int(Gr.PX) // 2 - 1
    for row, lv in enumerate(levels):
        y = 1 + row
        for x in range(x0, x1, 2):
            t = (x - x0) / (x1 - x0)
            col = LED_R if t > 0.85 else LED_Y if t > 0.65 else LED_G
            on = t <= lv
            px[x, y] = (col if on else Gr.shade(col, 0.25)) + (255,)
            cv.set(x, y, "led_on" if on else "glass", 130)
    return img


def _cassette_top():
    """卡带仓门：灰框 + 深色透明窗，窗里两个卷盘（孔）和磁带。"""
    u0, u1, z0, z1 = CASSETTE
    W, D = u1 - u0, z1 - z0
    cw, ch = int(W * 2), int(D * 2)

    def paint(i, j):
        if i in (0, cw - 1) or j in (0, ch - 1):
            return ((84, 86, 92), "plastic", 132)
        return ((26, 24, 22), "glass", 124)
    img = Gr.face(W, D, paint)
    # 窗里的磁带卷：左卷绕得多、右卷绕得少（棕色圆盘），中间白色卷盘轴
    for cu, r in ((W * 0.3, 9), (W * 0.7, 6)):
        _disc(img, cu * Gr.PX, D / 2 * Gr.PX, r, (92, 64, 44), "matte", 126)
        _disc(img, cu * Gr.PX, D / 2 * Gr.PX, 3, (214, 210, 200), "plastic", 136)
        _disc(img, cu * Gr.PX, D / 2 * Gr.PX, 1, (20, 20, 20), "plastic", 120)
    return img


def _disc(img, cx, cy, r, rgb, mat, h):
    """细节层上的实心圆（卷盘这种圆形小件，用格子画不圆）。"""
    px, cv = img.load(), img.info["pbr"]
    for y in range(int(cy - r) - 1, int(cy + r) + 2):
        for x in range(int(cx - r) - 1, int(cx + r) + 2):
            if (x + 0.5 - cx) ** 2 + (y + 0.5 - cy) ** 2 <= r * r and 0 <= x < img.width and 0 <= y < img.height:
                px[x, y] = tuple(rgb) + (255,)
                cv.set(x, y, mat, h)


def _counter_top():
    u0, u1, z0, z1 = COUNTER
    W, D = u1 - u0, z1 - z0
    img = Gr.face(W, D, lambda i, j: (LCD, "glass", 124))
    Gr.text(img, "0000", W / 2, 0.45, LCD_INK)
    return img


def _key_top(rgb):
    """走带键顶面：前沿略亮，左右各一像素暗缝（相邻的键才分得开）。"""
    front_row = 3                              # 键面 1 × 2 单位 = 2 × 4 格，最后一行（v 最大）是朝向观众的前沿
    img = Gr.face(1, 2, lambda i, j: (Gr.shade(rgb, 1.15) if j == front_row else rgb, "plastic", 140 if j == front_row else 132))
    for u in (0.0625, 0.9375):
        Gr.mark(img, u, 0, 1, 2 * Gr.PX, Gr.shade(rgb, 0.45))
    return img


def _front_face():
    """前立面（16 × 2 单位）：机身 + 一条细饰线。"""
    img = Gr.face(16, TIERS[0][2] - FOOT_H, lambda i, j: (BODY, "plastic", 128))
    Gr.mark(img, 8, 0.5, int(15 * Gr.PX), 1, (90, 92, 98))
    return img


def textures():
    extras = (_fader_tier, _knob_tier, _pan_tier, _bridge_tier)
    t = {f"tier{k}": _top(z0, z1, extras[k]) for k, (z0, z1, _) in enumerate(TIERS)}
    t.update({
        "body": Gr.flat(BODY, "plastic"),
        "rubber": Gr.flat((24, 24, 26), "rubber", edge=False),
        "front": _front_face(),
        "meter": _meter_face(),
        "cassette": _cassette_top(),
        "counter": _counter_top(),
        "fader": Gr.face(1, 1, lambda i, j: (CAP if j == 0 else Gr.shade(CAP, 0.8), "plastic", 140)),
        "fader_master": Gr.face(1, 1, lambda i, j: (CAP_MASTER if j == 0 else Gr.shade(CAP_MASTER, 0.8), "plastic", 140)),
        "knob_eq": Gr.face(1, 1, lambda i, j: ((245, 245, 245) if (i == 1 and j == 0) else KNOB_EQ, "plastic", 140)),
        "knob_pan": Gr.face(1, 1, lambda i, j: ((20, 20, 20) if (i == 1 and j == 0) else KNOB_PAN, "plastic", 140)),
        "knob_side": Gr.flat((22, 22, 24), "plastic", edge=False),
        "key": _key_top(KEY),
        "key_rec": _key_top(KEY_REC),
    })
    return t


def elements():
    els = []
    # 机身：四级台阶
    for k, (z0, z1, top) in enumerate(TIERS):
        faces = {"up": (f"tier{k}", [0, 0, 16, z1 - z0], 180), "east": "body", "west": "body", "down": "body",
                 "north": ("front", [0, 0, 16, top - FOOT_H]) if k == 0 else "body"}
        if k == len(TIERS) - 1:
            faces["south"] = "body"
        els.append(Gr.box(0, FOOT_H, z0, 16, top, z1, faces, name=f"tier{k}"))
    # 橡胶脚
    for x in (1, 14):
        for z in (2, 13.5):
            els.append(Gr.box(x, 0, z, x + 1, FOOT_H, z + 1, {f: "rubber" for f in ALL6}, name="foot"))
    y0 = TIERS[0][2]
    # 推子帽（推到大约 3/4 的位置）
    for u in STRIP_U + (MASTER_U,):
        x = 16 - u
        tex = "fader_master" if u == MASTER_U else "fader"
        els.append(Gr.box(x - 0.5, y0, 3.5, x + 0.5, y0 + 0.5, 4.0,
                          {"up": (tex, [0, 0, 1, 0.5], 180), **{f: "knob_side" for f in ("north", "south", "east", "west")}},
                          name="fader"))
    # EQ 旋钮、声像旋钮
    y1, y2 = TIERS[1][2], TIERS[2][2]
    for u in STRIP_U:
        x = 16 - u
        for z0, z1 in KNOB_Z:
            els.append(Gr.box(x - 0.5, y1, z0, x + 0.5, y1 + 0.5, z1,
                              {"up": ("knob_eq", [0, 0, 1, 1], 180), **{f: "knob_side" for f in ("north", "south", "east", "west")}},
                              name="knob"))
        els.append(Gr.box(x - 0.5, y2, PAN_Z[0], x + 0.5, y2 + 0.5, PAN_Z[1],
                          {"up": ("knob_pan", [0, 0, 1, 1], 180), **{f: "knob_side" for f in ("north", "south", "east", "west")}},
                          name="knob"))
    # 走带键（最右是录音键）
    for n, u in enumerate(TRANSPORT_U):
        x = 16 - u
        tex = "key_rec" if n == len(TRANSPORT_U) - 1 else "key"
        els.append(Gr.box(x - 0.5, y0, KEYS_Z[0], x + 0.5, y0 + 0.5, KEYS_Z[1],
                          {"up": (tex, [0, 0, 1, 2], 180), **{f: "knob_side" for f in ("north", "east", "west")}},
                          name="transport_key"))
    # 卡带仓门（略高出台面）
    u0, u1, z0, z1 = CASSETTE
    els.append(Gr.box(16 - u1, y1, z0, 16 - u0, y1 + 0.5, z1,
                      {"up": ("cassette", [0, 0, u1 - u0, z1 - z0], 180), **{f: "body" for f in ("north", "south", "east", "west")}},
                      name="cassette"))
    # 计数器显示窗（自发光）
    u0, u1, z0, z1 = COUNTER
    els.append(Gr.box(16 - u1, y2, z0, 16 - u0, y2 + 0.5, z1,
                      {"up": ("counter", [0, 0, u1 - u0, z1 - z0], 180), **{f: "knob_side" for f in ("north", "south", "east", "west")}},
                      name="counter", emissive=True))
    # 电平表窗：立在电平表桥的前立面上（自发光）
    m0, m1 = METER
    els.append(Gr.box(16 - m1, METER_Y[0], TIERS[3][0] - 0.5, 16 - m0, METER_Y[1], TIERS[3][0],
                      {"north": ("meter", [0, 0, m1 - m0, METER_Y[1] - METER_Y[0]]), "east": "knob_side", "west": "knob_side",
                       "up": "knob_side"}, name="meter", emissive=True))
    return els


# ------------------------------------------------------------------ 界面面板（Task 7：录音台操作面板，实物面板风格）
# 一张 16 × 12 单位（128 × 96 贴图像素）的正面图：与方块同一套颜色和材质，走带键、BPM / 小节数码管窗、
# 状态液晶窗、8 条通道条（胶带名签、M / S 键、推子槽、删除键）、底下一排乐队成员键 / 清空键 / 翻页键。
# 会变的东西（数码管的数字、推子帽、指示灯、文字）由 Java 端在这些位置上画；这里只出底板，位置写进 panels/recording_desk.txt。
# 坐标都是贴图像素（细节层每单位 8 像素），矩形 (x0, y0, x1, y1) 右下不含。

PANEL_W, PANEL_H = 16, 12
TAPE = (214, 206, 180)       # 胶带名签（调音台上贴纸胶带写音轨名的习惯）
WELL = (24, 24, 26)          # 按键 / 显示窗周围的凹槽
KEY_MUTE = (96, 98, 104)
KEY_DEL = (84, 70, 70)

STRIP_X0, STRIP_W = 4, 15    # 8 条通道条：x = 4 + 15k
STRIP_Y = (37, 88)           # 通道条区域（成员弹窗盖在这里）

# 走带键：倒回开头、停止、播放、录音（观众从左到右）
TRANSPORT = (("rew", 92), ("stop", 100), ("play", 108), ("rec", 116))
KEY_Y = (4, 16)

# 小符号（1 = 亮），比 pixfont 更小的键面图案
GLYPH = {
    "rew": ["10001", "10011", "10111", "10011", "10001"],
    "stop": ["111", "111", "111"],
    "play": ["100", "110", "111", "110", "100"],
    "rec": ["01110", "11111", "11111", "11111", "01110"],
    "plus": ["010", "111", "010"],
    "minus": ["111"],
    "x": ["101", "010", "101"],
    "prev": ["001", "011", "111", "011", "001"],
    "next": ["100", "110", "111", "110", "100"],
    "metro": ["00100", "00100", "01010", "01010", "11111"],
}


def _fill(img, x0, y0, x1, y1, rgb, mat="plastic", h=128):
    px, cv = img.load(), img.info["pbr"]
    for y in range(y0, y1):
        for x in range(x0, x1):
            px[x, y] = tuple(rgb) + (255,)
            cv.set(x, y, mat, h)


def _glyph(img, rows, cx, cy, rgb):
    """把小符号按中心 (cx, cy) 盖上去（贴图像素）。"""
    w, hh = len(rows[0]), len(rows)
    x0, y0 = int(round(cx - w / 2)), int(round(cy - hh / 2))
    for j, row in enumerate(rows):
        for i, c in enumerate(row):
            if c == "1":
                _fill(img, x0 + i, y0 + j, x0 + i + 1, y0 + j + 1, rgb, "plastic", 150)


def _key(img, x0, y0, x1, y1, rgb, glyph=None, ink=INK):
    """轻触键：四周 1 像素凹槽（与相邻键共用）、上沿亮一行、下沿暗一行，中间印符号。"""
    _fill(img, x0, y0, x1, y1, WELL, "plastic", 112)
    _fill(img, x0 + 1, y0 + 1, x1 - 1, y1 - 1, rgb, "plastic", 140)
    _fill(img, x0 + 1, y0 + 1, x1 - 1, y0 + 2, Gr.shade(rgb, 1.2), "plastic", 144)
    _fill(img, x0 + 1, y1 - 2, x1 - 1, y1 - 1, Gr.shade(rgb, 0.75), "plastic", 136)
    if glyph:
        _glyph(img, GLYPH[glyph] if isinstance(glyph, str) and glyph in GLYPH else glyph,
               (x0 + x1) / 2, (y0 + y1) / 2, ink)


def _window(img, x0, y0, x1, y1, rgb=LCD):
    """显示窗：外圈凹槽 + 深色玻璃。"""
    _fill(img, x0, y0, x1, y1, WELL, "plastic", 112)
    _fill(img, x0 + 1, y0 + 1, x1 - 1, y1 - 1, rgb, "glass", 124)


def _label(img, s, cx, y):
    Gr.text(img, s, cx / Gr.PX, y / Gr.PX, INK)


def panel_texture():
    """返回 (贴图, rects)。rects 按 Java 端 RecordingDeskLayout 的名字。"""
    W, H = PANEL_W * Gr.PX, PANEL_H * Gr.PX
    img = Gr.face(PANEL_W, PANEL_H, lambda i, j: (PANEL, "black_metal", 128))
    # 外沿一圈倒角
    for x0, y0, x1, y1 in ((0, 0, W, 1), (0, H - 1, W, H), (0, 0, 1, H), (W - 1, 0, W, H)):
        _fill(img, x0, y0, x1, y1, Gr.shade(PANEL, 0.8), "black_metal", 116)
    rects = []

    def put(name, r):
        rects.append((name,) + tuple(r))

    # 顶排：BPM 数码管（3 位）、速度旋钮、小节数码管（2 位）、小节旋钮、节拍器键、走带键
    for name, r in (("bpm", (4, 4, 28, 16)), ("bars", (44, 4, 60, 16))):
        _window(img, *r, rgb=(20, 10, 10))      # 红色数码管的暗红底
        put(name, r)
    for cx, label in ((16, "BPM"), (52, "BARS"), (83, "CLICK")):
        _label(img, label, cx, 17.5)
    for cx in (36, 68):                          # 旋钮外圈的刻度环底座
        _fill(img, cx - 5, 5, cx + 5, 15, Gr.shade(PANEL, 0.9), "black_metal", 124)
    metro = (78, 4, 88, 16)
    _key(img, *metro, KEY, "metro")
    put("metro", metro)
    for name, x in TRANSPORT:
        r = (x, KEY_Y[0], x + 8, KEY_Y[1])
        _key(img, *r, KEY_REC if name == "rec" else KEY, name)
        put(name, r)
    # 指示灯（灯座）：节拍器、播放、录音键上方
    for name, x in (("led_metro", 81), ("led_play", 110), ("led_rec", 118)):
        r = (x, 1, x + 4, 3)
        _fill(img, r[0] - 1, 0, r[2] + 1, 4, WELL, "plastic", 112)
        _fill(img, *r, (60, 20, 18), "glass", 124)
        put(name, r)

    # 状态液晶窗
    status = (4, 23, 124, 35)
    _window(img, *status)
    put("status", status)

    # 通道条
    y0, y1 = STRIP_Y
    put("strips", (STRIP_X0, y0, STRIP_X0 + 8 * STRIP_W, y1))
    for k in range(8):
        x = STRIP_X0 + k * STRIP_W
        if k:
            _fill(img, x, y0, x + 1, y1 - 1, Gr.shade(PANEL, 0.7), "black_metal", 120)   # 通道之间的分隔线
        name = (x + 1, 37, x + 14, 45)
        _fill(img, *name, TAPE, "matte", 132)
        _fill(img, name[0], name[3] - 1, name[2], name[3], Gr.shade(TAPE, 0.85), "matte", 130)
        put(f"name{k}", name)
        mute, solo = (x + 1, 47, x + 7, 54), (x + 8, 47, x + 14, 54)
        _key(img, *mute, KEY_MUTE, ["10001", "11011", "10101", "10001"])          # M
        _key(img, *solo, KEY_MUTE, ["011", "100", "010", "001", "110"])           # S
        put(f"mute{k}", mute)
        put(f"solo{k}", solo)
        fader = (x + 2, 56, x + 13, 80)
        _fill(img, x + 6, 57, x + 9, 79, SLOT, "plastic", 108)                    # 推子槽
        for t in range(0, 23, 4):                                                 # 槽左边的刻度
            _fill(img, x + 3, 57 + t, x + 5, 58 + t, INK, "plastic", 150)
        put(f"fader{k}", fader)
        delete = (x + 4, 81, x + 11, 87)
        _key(img, *delete, KEY_DEL, "x")
        put(f"delete{k}", delete)

    # 底排：加 / 减乐队成员、成员名单窗、清空、翻页
    bottom = 88, 95
    for name, x0, x1, g in (("add", 4, 12, "plus"), ("remove", 13, 21, "minus")):
        r = (x0, bottom[0], x1, bottom[1])
        _key(img, *r, KEY, g)
        put(name, r)
    band = (23, bottom[0], 93, bottom[1])
    _window(img, *band)
    put("band", band)
    clear = (95, bottom[0], 109, bottom[1])
    _key(img, *clear, KEY_DEL)
    Gr.text(img, "CLR", (clear[0] + clear[2]) / 2 / Gr.PX, (bottom[0] + 1) / Gr.PX, INK)
    put("clear", clear)
    for name, x0, x1, g in (("prev", 111, 117, "prev"), ("next", 118, 124, "next")):
        r = (x0, bottom[0], x1, bottom[1])
        _key(img, *r, KEY, g)
        put(name, r)
    return img, rects


def panel():
    """录音台操作面板：贴图 + panels/recording_desk.txt（两个旋钮：0 = 速度，1 = 小节数）。"""
    import gen_gear
    img, rects = panel_texture()
    knob = ((36 / Gr.PX, 10 / Gr.PX, 0.5, 0, "tempo", (200, 200, 196), (20, 20, 20), INK),
            (68 / Gr.PX, 10 / Gr.PX, 0.5, 1, "bars", (200, 200, 196), (20, 20, 20), INK))
    gen_gear.write_panel(DESK_ID, Gr.write_texture(img), (0, 0, PANEL_W, PANEL_H), knob, rects=rects)


def _blockstate():
    """朝向 × 红石信号：信号只用于检测边沿，外观不变。"""
    v = {}
    for f, r in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
        for p in ("false", "true"):
            v[f"facing={f},powered={p}"] = {"model": f"{Gr.MOD}:block/{DESK_ID}"} | ({"y": r} if r else {})
    path = os.path.join(Gr.ASSETS, "blockstates", DESK_ID + ".json")
    with open(path, "w", encoding="utf-8") as fh:
        json.dump({"variants": v}, fh, indent=1)


def desk():
    Gr.write_model(f"block/{DESK_ID}", elements(), textures(), {"parent": "minecraft:block/block"})
    _blockstate()
    panel()
    with open(os.path.join(Gr.ASSETS, "models", "item", DESK_ID + ".json"), "w", encoding="utf-8") as fh:
        json.dump({"parent": f"{Gr.MOD}:block/{DESK_ID}"}, fh, indent=1)


if __name__ == "__main__":
    import gen_gear
    sys.exit(gen_gear.main())
