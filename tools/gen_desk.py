#!/usr/bin/env python3
"""
录音台整套摆设（J3 §18，2 宽 × 2 高）：J2 的 4 轨机（"TAPEWELL TW-4"）原样居中坐在真实高度的录音桌上，两侧各一只放大的监听音箱。
与其他设备同一套（tools/models/gear.py：0.5 单位一格的格子层 → 细分质感 → _n/_s 贴图），不手画。
由 gen_gear.main() 调用（它会先清空 gear/gen 贴图目录，所以录音台必须跟着它一起重新生成）：
    python3 tools/gen_gear.py
审美关卡预览：python3 tools/preview_sets.py desk --out docs/preview

比例（§18）：家具按真实高度（1 格 = 1 m），器材按放大倍数 MM_PER_UNIT ≈ 26.2 mm/单位（约 2.4 倍），4 轨机和音箱共用。

4 轨机（J2 几何原样沿用，只平移；尺寸只用公开的规格文字，没有下载或描摹任何图片）：
- TASCAM 424MKIII 用户手册"Specifications"页：外形 419 × 115 × 357 mm（W × H × D），4.9 kg。
  https://www.manualsdir.com/manuals/216431/tascam-424mkiii.html?page=44
- Sound On Sound 评测 "Tascam 424 MkIII & 414 MkII"：每个通道条末端是声像旋钮 + 50 mm 推子；
  柱状电平表在显示窗下方，只显示 1–4 轨和立体声总线；走带键是轻触按键。
  https://www.soundonsound.com/reviews/tascam-424-mkiii-414-mkii
  规格里没有写面板分区，分区按任务给的典型台式 4 轨：推子在前、走带键在右、电平表窗在后。
  换算：宽 419 mm → 16 单位（MM_PER_UNIT = 419 / 16）；深 357 mm → 13.6 → 13.5 单位；后沿高 115 mm → 4.4 → 4.5 单位。
  前沿高度规格没给，取 2.5 单位（构建者取值），台面分四级台阶向后升高（对齐 0.5 格，不用旋转元素）。
  50 mm 推子行程 ≈ 1.9 单位 → 推子槽画 2 单位长。

监听音箱（方形 5 英寸近场监听）：
- Fostex PM0.5d 官方规格页（fostex.jp）：270 (H) × 165 (W) × 215 (D) mm；5 英寸锥盆低音 + 3/4 英寸软球顶高音。
  https://www.fostex.jp/?p=18725
  换算：宽 165 → 6.3 → 6.5 单位；高 270 → 10.3 → 10 单位（取用户认可的正视示意图的 10）；深 215 → 8.2 → 8 单位。
  5 英寸低音框约 4.8 单位，画成 4.5 单位的圆（9 格，居中对得上 0.5 格）；高音 3/4 英寸 ≈ 0.7 单位，放大画成 1.5 单位的圆环（看得清）。
  面板上的电源灯、品牌字的位置：构建者取值。向内转角用 0.5 单位的台阶近似（外侧 1 单位、中间 4.5、内侧 1 单位各退 0.5），不用旋转元素。

录音桌（家具，按真实尺寸）：
- 高 0.75 m（常见工作台高度）→ 12 单位；2 格宽（2 m）、1 格深（放得下 4 轨机 13.5 单位的深度）。
- 桌面板厚 1 单位、两侧深灰钢管桌腿（前后立柱 + 底横梁 + 上横梁）、后挡板：构建者取值。

名字是致敬名 "TAPEWELL TW-4"，不用任何真实品牌、型号或 logo。
整套坐标系（tools/models/gear.py 的约定）：朝北、主格 x 0…16（观众左手边），格 1 在 x −16…0，上排 y 16…32。
"""
import json
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import gear as Gr  # noqa: E402

DESK_ID = "recording_desk"
MM_PER_UNIT = 419 / 16              # 4 轨机宽 419 mm → 16 单位；音箱同一倍数
FOUR_TRACK_OFFSET = (-8, 12, 0)     # J2 4 轨机（格内 x 0…16）→ 整套正中、坐在桌面上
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
GUI_REC_IDLE = (92, 30, 28)  # 界面上空闲的录音键帽：暗红，录音时由 Java 盖上亮的（TransportLights）
GUI_REC_INK = (168, 70, 62)  # 空闲录音键上的圆点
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
# 电平表灯段（细节层像素，每单位 Gr.PX = 8）：6 行各 1 像素高（上下留 1 像素窗框），每隔 1 像素一段
METER_ROWS = 6
METER_PX0 = 5                                         # 第一段的 x（窗左框 4 像素 + 1）
METER_PX_STEP = 2
METER_SEGMENTS = (int((METER[1] - METER[0]) * 8) - 5 - METER_PX0 + METER_PX_STEP - 1) // METER_PX_STEP   # 到右框前
METER_YELLOW_FROM = next(k for k in range(METER_SEGMENTS) if k / (METER_SEGMENTS - 1) > 0.65)
METER_RED_FROM = next(k for k in range(METER_SEGMENTS) if k / (METER_SEGMENTS - 1) > 0.85)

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
    """电平表窗（正面）：4 轨 + 左右总线共 6 条横向 LED 柱，全灭（暗色灯段）；亮的灯段由 BER 按 METER_ORIGINS 盖上去。"""
    W, Hh = METER[1] - METER[0], METER_Y[1] - METER_Y[0]
    cw = int(W * 2)

    def paint(i, j):
        if i in (0, cw - 1):                     # 左右窗框
            return ((30, 30, 32), "plastic", 120)
        return (METER_OFF, "glass", 124)
    img = Gr.face(W, Hh, paint)
    px = img.load()
    cv = img.info["pbr"]
    for row in range(METER_ROWS):
        for k in range(METER_SEGMENTS):
            x, y = METER_PX0 + METER_PX_STEP * k, 1 + row
            col = _meter_colour(k)
            px[x, y] = Gr.shade(col, 0.25) + (255,)
            cv.set(x, y, "glass", 130)
    return img


def _meter_colour(k):
    """第 k 段的颜色：左低右高，绿 → 黄 → 红（和 J2 一样按位置 85% / 65% 分界）。"""
    return LED_R if k >= METER_RED_FROM else LED_Y if k >= METER_YELLOW_FROM else LED_G


def _cassette_top():
    """卡带仓门：灰框 + 深色透明窗，窗里两卷磁带（棕色圆盘）。卷盘轴是会转的部件（part/desk_reel，BER 画），不画在这里。"""
    u0, u1, z0, z1 = CASSETTE
    W, D = u1 - u0, z1 - z0
    cw, ch = int(W * 2), int(D * 2)

    def paint(i, j):
        if i in (0, cw - 1) or j in (0, ch - 1):
            return ((84, 86, 92), "plastic", 132)
        return ((26, 24, 22), "glass", 124)
    img = Gr.face(W, D, paint)
    # 左卷绕得多、右卷绕得少；圆心和卷盘轴的转轴对齐（贴图 u = 观众从左到右，v = z1 − z）
    for (x, _, z), r in zip(REEL_PIVOTS, (9, 6)):
        cu = 8 - x - u0                       # 整套 x → J2 的 x（+8）→ u = 16 − x
        _disc(img, cu * Gr.PX, (z1 - z) * Gr.PX, r, (92, 64, 44), "matte", 126)
        _disc(img, cu * Gr.PX, (z1 - z) * Gr.PX, 2, (40, 30, 22), "matte", 120)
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


def four_track_textures():
    """J2 4 轨机的贴图（键名和 four_track_elements 对应）。"""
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


def four_track_elements():
    """J2 4 轨机的几何（格内坐标 x 0…16，朝北），J3 原样沿用、只平移 FOUR_TRACK_OFFSET。"""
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


# ------------------------------------------------------------------ 界面面板（§18：简易版"库乐队"，紧凑像素风格）
# 224 × 142 GUI 像素的正面图（1 贴图像素 = 1 GUI 像素，见 models/guipanel.py），和 4 轨机同一套颜色：
#   顶排：上传 / 播放 / 录音三颗灯（在回到开头、播放·停止、录音键的正上方）、BPM 和小节数码管窗、节拍器键、
#         吉他输入状态窗（灯 + 一行字）、"更多"键、关闭键；右上角铭牌 TAPEWELL TW-4。
#   状态液晶窗。
#   音轨列表 6 行 × 14：头像框、胶带名签、8 段电平条、M / S 键、横推子槽、删除键。
#   底排："+ 新建音轨"键、翻页键。
# 会变的东西（数码管的数字、灯、文字、推子帽、头像）由 Java 端画在这些 rect 上；名字和 Java 的 RecordingDeskLayout 一致。
# 矩形 (x0, y0, x1, y1) 右下不含。

PANEL_W, PANEL_H = 224, 142
TAPE = (214, 206, 180)       # 胶带名签（调音台上贴纸胶带写音轨名的习惯）
KEY_MUTE = (96, 98, 104)
KEY_DEL = (96, 58, 56)
SEG_GLASS = (34, 12, 10)     # 红色数码管的暗红底
LED_OFF = {"led_play": (24, 60, 32), "led_rec": (70, 20, 18), "led_amber": (70, 52, 18)}
BAY = (48, 50, 55)           # 音轨列表区（比面板略深的一块）
ROWS, ROW_H = 6, 14
ROWS_Y = 39
KEY_Y = (9, 21)

# 小符号（1 = 亮）
GLYPH = {
    "rew": ["10001", "10011", "10111", "10011", "10001"],
    "play_stop": ["1000000", "1100111", "1110111", "1100111", "1000000"],
    "rec": ["01110", "11111", "11111", "11111", "01110"],
    "plus": ["010", "111", "010"],
    "x": ["101", "010", "101"],
    "prev": ["001", "011", "111", "011", "001"],
    "next": ["100", "110", "111", "110", "100"],
    "metro": ["00100", "00100", "01010", "01010", "11111"],
    "menu": ["111", "000", "111", "000", "111"],
    "M": ["10001", "11011", "10101", "10001"],
    "S": ["011", "100", "010", "001", "110"],
}


def _fill(img, x0, y0, x1, y1, rgb, mat="plastic", h=128):
    """细节层贴图上填一块（带材质，写 LabPBR 用）。"""
    px, cv = img.load(), img.info["pbr"]
    for y in range(y0, y1):
        for x in range(x0, x1):
            px[x, y] = tuple(rgb) + (255,)
            cv.set(x, y, mat, h)


def panel_texture():
    """返回 guipanel.Panel（img + rects）。"""
    from models import guipanel as GP
    P = GP.Panel(PANEL_W, PANEL_H, PANEL)
    put = P.put

    # 顶排：走带键 + 正上方的灯
    for name, x0, rgb, g, ink in (("rew", 4, KEY, "rew", INK), ("play", 17, KEY, "play_stop", INK),
                                  ("rec", 30, GUI_REC_IDLE, "rec", GUI_REC_INK)):
        P.key(put(name, (x0, KEY_Y[0], x0 + 12, KEY_Y[1])), rgb, GLYPH[g], ink=ink)
    for name, x0 in (("led_amber", 8), ("led_play", 21), ("led_rec", 34)):
        P.led_socket(put(name, (x0, 3, x0 + 4, 6)), LED_OFF[name])
    # BPM、小节数码管
    for name, r, label in (("bpm", (47, 9, 71, 21), "BPM"), ("bars", (74, 9, 90, 21), "BAR")):
        P.window(put(name, r), SEG_GLASS, glare=False)
        P.text(label, (r[0] + r[2]) / 2, 2, INK, center=True)
    metro = put("metro", (93, 9, 105, 21))
    P.key(metro, KEY, GLYPH["metro"])
    P.text("CLK", 99, 2, INK, center=True)
    # 吉他输入状态窗：左边一颗灯座，右边一行字（Java 画）
    lamp = put("lamp_input", (109, 9, 167, 21))
    P.window(lamp, (22, 24, 26), glare=False)
    P.led_socket((111, 13, 115, 17), (40, 44, 42))
    P.text("INPUT", 138, 2, INK, center=True)
    more = put("more", (171, 9, 207, 21))
    P.key(more, KEY, GLYPH["menu"], glyph_dx=-12)
    P.key(put("done", (208, 9, 220, 21)), KEY, GLYPH["x"])
    w = P.text(BRAND, 0, -100, INK)          # 量宽度（画到图外）
    wm = P.text(MODEL, 0, -100, INK)
    x = PANEL_W - 4 - (w + 3 + wm)
    P.text(BRAND, x, 2, INK)
    P.text(MODEL, x + w + 3, 2, (240, 200, 90))

    # 状态液晶窗
    P.window(put("status", (4, 24, 220, 36)), LCD)

    # 音轨列表
    rows = put("rows", (4, ROWS_Y, 220, ROWS_Y + ROWS * ROW_H))
    P.well(rows[0] - 1, rows[1] - 1, rows[2] + 1, rows[3] + 1, BAY)
    for r in range(ROWS):
        y = ROWS_Y + r * ROW_H
        if r:
            P.fill(rows[0] + 1, y, rows[2] - 1, y + 1, Gr.shade(BAY, 0.8))     # 行间分隔线
        head = put(f"head{r}", (6, y + 2, 16, y + 12))
        P.well(*head, (20, 20, 22))
        name = put(f"name{r}", (18, y + 2, 84, y + 12))
        P.fill(*name, TAPE)
        P.fill(name[0], name[3] - 1, name[2], name[3], Gr.shade(TAPE, 0.82))   # 胶带下沿
        P.fill(name[2] - 1, name[1], name[2], name[3], Gr.shade(TAPE, 0.9))
        meter = put(f"meter{r}", (87, y + 4, 119, y + 10))
        P.well(*meter, (14, 16, 14))
        for k in range(8):                                                   # 8 段灯（灭着的颜色；Java 点亮）
            sx = meter[0] + 1 + 4 * k
            off = METER_OFF if k < 5 else ((34, 30, 14) if k < 7 else (36, 16, 14))
            P.fill(sx, meter[1] + 1, sx + 3, meter[3] - 1, off)
        P.key(put(f"mute{r}", (122, y + 1, 134, y + 13)), KEY_MUTE, GLYPH["M"])
        P.key(put(f"solo{r}", (135, y + 1, 147, y + 13)), KEY_MUTE, GLYPH["S"])
        fader = put(f"fader{r}", (151, y + 4, 191, y + 10))
        P.fill(fader[0] + 1, y + 6, fader[2] - 1, y + 8, SLOT)               # 推子槽
        P.fill(fader[0] + 1, y + 8, fader[2] - 1, y + 9, Gr.shade(BAY, 1.25))  # 槽下沿反光
        for t in range(0, 41, 8):                                            # 刻度
            P.dot(min(fader[2] - 1, fader[0] + t), y + 4, Gr.shade(INK, 0.7))
        P.key(put(f"delete{r}", (206, y + 1, 218, y + 13)), KEY_DEL, GLYPH["x"])

    # 底排
    by = (126, 138)
    add = put("add_track", (4, by[0], 100, by[1]))
    P.key(add, KEY, GLYPH["plus"], glyph_dx=-42)
    for name, x0 in (("prev", 194), ("next", 207)):
        P.key(put(name, (x0, by[0], x0 + 12, by[1])), KEY, GLYPH[name])
    return P


def panel():
    """录音台操作面板：textures/gui/panels/recording_desk.png + panels/recording_desk.txt（没有旋钮：BPM / 小节数就是数码管）。"""
    P = panel_texture()
    P.write(Gr.ASSETS, Gr.MOD, DESK_ID)


# ------------------------------------------------------------------ J3 整套摆设（§18）
# 下面的坐标都是整套坐标系（朝北；主格 x 0…16 在观众左手边，格 1 在 x −16…0；上排 y 16…32）。

TABLE_TOP = 12                      # 录音桌 0.75 m
TABLE_SLAB = 1                      # 桌面板厚
WOOD = (150, 106, 66)               # 橡木色桌面
WOOD_GRAIN = (132, 92, 56)
WOOD_EDGE = (112, 78, 48)           # 桌面前沿封边（略深）
FRAME = (52, 54, 58)                # 深灰钢管桌腿
BACKBOARD = (44, 46, 50)

SPEAKER_W, SPEAKER_H, SPEAKER_D = 6.5, 10, 8
SPEAKER_Z = 3                       # 音箱最靠前的那一条（外侧）的前沿
# 向内转：从外侧到内侧的三条（宽度），每条比外侧那条退后 0.5
SPEAKER_SLICES = (1, 4.5, 1)
SPK_BODY = (34, 34, 38)             # 黑色乙烯皮面
SPK_BAFFLE = (42, 42, 46)
SPK_CONE = (222, 220, 210)          # 白色锥盆（经典近场监听的样子，在黑箱体上也看得清）
SPK_SURROUND = (20, 20, 22)
SPK_CAP = (70, 70, 74)
SPK_RING = (190, 192, 198)
SPK_LED = (80, 170, 255)

# 卷盘轴（BER 转的部件 part/desk_reel）的转轴：卡带仓门顶面上，左右两卷；x、z 落在 0.25 上，让 1.5 × 0.5 的十字轴两臂都对齐 0.5 格
REEL_PIVOTS = ((-3.75, TABLE_TOP + TIERS[1][2] + 0.5, 7.75), (-6.25, TABLE_TOP + TIERS[1][2] + 0.5, 7.75))

# 指示灯（走带键上方一排，观众从左到右：上传 琥珀 / 播放 绿 / 录音 红），各在停止、播放、录音键的正后方
LAMPS = {"amber": (13.0, (236, 150, 40)), "play": (14.0, LED_G), "rec": (15.0, LED_R)}
LAMP_Z = (4.5, 5.0)
AMBER = LAMPS["amber"][1]

# 灯箱（"ON AIR" 那种录音室门口的灯箱，用户在审美关卡上要求"状态要更显眼"）：桌子后部正中、4 轨机后面，
# 立在一根短杆上，伸进上排格子，从 8 格外也认得出。两块字区：观众左手边 REC（红）、右手边 PLAY（绿）；上传中边框亮琥珀色。
# 尺寸构建者取值：15 × 4 单位（外框 0.5、字区 6.5 × 3、中间隔条 1），深 2 单位；比两侧音箱顶（y 22）略高。
SIGN_BOX = (-7.5, 21.0, 14.0, 7.5, 25.0, 16.0)          # x0, y0, z0, x1, y1, z1（整套坐标）
SIGN_POLE = (-0.5, 0.5, 15.0, 16.0)                      # 杆：x0, x1, z0, z1（从桌面到灯箱底）
SIGN_FIELD_W, SIGN_FIELD_H = 6.5, 3.0
# 字区：(观众看的左沿 x, 右沿 x, y0, y1)；左沿 x 大（整套坐标观众左手边是 +x）
SIGN_FIELDS = {"rec": (7.0, 0.5, 21.5, 24.5), "play": (-0.5, -7.0, 21.5, 24.5)}
SIGN_TEXT = {"rec": "REC", "play": "PLAY"}
SIGN_SCALE = 3                                           # 像素字放大 3 倍：15 像素（约 1.9 单位）高
# 字区颜色：(底色, 字色)；亮的是自发光部件，灭的画在灯箱的静态贴图上（字仍隐约看得出）
SIGN_LIT = {"rec": ((226, 40, 34), (255, 238, 230)), "play": ((54, 196, 86), (238, 255, 240))}
SIGN_DARK = {"rec": ((52, 14, 12), (98, 36, 32)), "play": ((12, 44, 20), (36, 98, 50))}
SIGN_BODY = (36, 36, 40)
SIGN_GAP = 0.05                                          # 亮的部件贴在灯箱正面前 0.05，不和静态面打架

# 音箱电源灯跟着状态换颜色：空闲蓝、在放绿、录音红、上传琥珀、预备拍时灭着（BER 按拍子闪红）
SPK_LEDS = {"blue": SPK_LED, "green": LED_G, "red": LED_R, "amber": AMBER}
SPK_LED_OFF = (40, 40, 44)


def _x(u):
    """J2 4 轨机贴图的 u（观众从左到右）→ 整套的 x。"""
    return 16 - u + FOUR_TRACK_OFFSET[0]


def _meter_origins():
    """6 条电平表：第一段（最左、电平最低）左上角的位置和每段的步长（整套坐标，第一段在 x 最大处，往右是 −x）。
    灯段是 1 × 1 细节像素（1/8 单位）的小方片，贴在电平表窗前面；颜色从第几段起变黄 / 变红一起写出。"""
    m0, _ = METER
    x_left = _x(m0)                               # 窗的左沿（观众看）
    y_top = METER_Y[1] + FOUR_TRACK_OFFSET[1]
    z = TIERS[3][0] - 0.5 + FOUR_TRACK_OFFSET[2]  # 窗的正面
    out = []
    for row in range(METER_ROWS):
        out.append({"origin": [x_left - METER_PX0 / Gr.PX, y_top - (1 + row) / Gr.PX, z],
                    "step": [-METER_PX_STEP / Gr.PX, 0, 0], "count": METER_SEGMENTS,
                    "yellow_from": METER_YELLOW_FROM, "red_from": METER_RED_FROM})
    return out


METER_ORIGINS = _meter_origins()


def _wood_top(w, d):
    """桌面顶面：木纹顺着长边（x）——每三行一条略深的纹。"""
    return Gr.face(w, d, lambda i, j: (WOOD_GRAIN if j % 3 == 1 else WOOD, "wood", 128))


def _wood_edge(w):
    return Gr.face(w, TABLE_SLAB, lambda i, j: (WOOD_EDGE, "wood", 124))


def _backboard():
    """后挡板：深灰钢板，上下各一道压筋。"""
    Hh = 5.5
    ch = int(Hh * 2)
    return Gr.face(16, Hh, lambda i, j: (Gr.shade(BACKBOARD, 0.8) if j in (1, ch - 2) else BACKBOARD, "black_metal", 120 if j in (1, ch - 2) else 128))


def _baffle():
    """音箱正面（6.5 × 10 单位，13 × 20 格）：上面高音圆环、中间白色锥盆低音、下面品牌字；电源灯另起一个发光小块。"""
    img = Gr.face(SPEAKER_W, SPEAKER_H, lambda i, j: (Gr.shade(SPK_BAFFLE, 0.85) if j in (0, 19) or i in (0, 12) else SPK_BAFFLE,
                                                      "matte", 118 if j in (0, 19) or i in (0, 12) else 128))
    cx = SPEAKER_W / 2 * Gr.PX
    # 高音：银色圆环 + 深色软球顶（中心在第 3 行，1.5 单位的圆）
    ty = 1.75 * Gr.PX
    _disc(img, cx, ty, 6, SPK_RING, "chrome", 136)
    _disc(img, cx, ty, 4, (28, 28, 30), "cloth", 128)
    _disc(img, cx - 1, ty - 1, 1, (90, 90, 96), "cloth", 132)       # 球顶上一点高光
    # 低音：9 格（4.5 单位）的圆：黑色橡胶折环、白色锥盆、灰色防尘罩
    wy = 5.25 * Gr.PX
    _disc(img, cx, wy, 18, SPK_SURROUND, "rubber", 120)
    _disc(img, cx, wy, 15, SPK_CONE, "matte", 130)
    _disc(img, cx, wy, 13, Gr.shade(SPK_CONE, 0.93), "matte", 128)  # 锥盆往里略暗一圈
    _disc(img, cx, wy, 5, SPK_CAP, "plastic", 136)
    Gr.text(img, BRAND, SPEAKER_W / 2, 8.4, (200, 200, 196))
    return img


def _set_textures():
    t = four_track_textures()
    t.update({
        "wood_top": _wood_top(16, 16),
        "wood_edge": _wood_edge(16),
        "frame": Gr.flat(FRAME, "black_metal"),
        "backboard": _backboard(),
        "spk_front": _baffle(),
        "spk_body": Gr.flat(SPK_BODY, "matte", edge=False),
        "sign_front": _sign_front(),
        "sign_body": Gr.flat(SIGN_BODY, "plastic"),             # 灯箱外壳：塑料（ABS）
    })
    return t


def _table():
    els = []
    y0 = TABLE_TOP - TABLE_SLAB
    for x0 in (-16, 0):                     # 桌面分左右两块（贴图一张 16 单位宽），木纹对得上
        els.append(Gr.box(x0, y0, 0, x0 + 16, TABLE_TOP, 16,
                          {"up": ("wood_top", [0, 0, 16, 16]), "down": "frame",
                           "north": ("wood_edge", [0, 0, 16, TABLE_SLAB]), "south": ("wood_edge", [0, 0, 16, TABLE_SLAB]),
                           "east": ("wood_edge", [0, 0, 16, TABLE_SLAB]), "west": ("wood_edge", [0, 0, 16, TABLE_SLAB])},
                          name="table_top"))
    frame = {f: "frame" for f in ALL6}
    for x0, x1 in ((14.5, 15.5), (-15.5, -14.5)):
        for z0 in (1, 14):                  # 前后立柱
            els.append(Gr.box(x0, 1, z0, x1, y0, z0 + 1, frame, name="leg"))
        els.append(Gr.box(x0, 0, 0.5, x1, 1, 15.5, frame, name="leg_foot"))          # 底横梁（落地）
        els.append(Gr.box(x0, y0 - 1, 1, x1, y0, 15, frame, name="leg_rail"))      # 上横梁（托着桌面）
    # 后挡板：两腿之间，从桌面下沿往下 5.5 单位
    els.append(Gr.box(-14.5, y0 - 5.5, 14.5, 14.5, y0, 15,
                      {"north": ("backboard", [0, 0, 16, 5.5]), "south": ("backboard", [0, 0, 16, 5.5]),
                       "up": "frame", "down": "frame"}, name="backboard"))
    return els


def _speaker(side):
    """一只监听音箱，side = "l"（观众左手边，+x）或 "r"。三条竖条拼成向内转的箱体（外侧在前、内侧各退 0.5），
    正面贴图按条裁开；每条都带四个侧面（相邻条之间的侧面被另一条的体积挡住，只露出台阶那 0.5）。"""
    els = []
    y0, y1 = TABLE_TOP, TABLE_TOP + SPEAKER_H
    widths = SPEAKER_SLICES                     # 外、中、内（两只对称，外侧都 1 单位）
    setback = (0, 0.5, 1) if side == "l" else (1, 0.5, 0)            # 按观众从左到右
    x_left = 16 if side == "l" else -16 + SPEAKER_W                    # 观众看的左沿（x 大）
    u = 0.0
    for k, (w, back) in enumerate(zip(widths, setback)):
        x1, x0 = x_left - u, x_left - u - w
        z0 = SPEAKER_Z + back
        faces = {"north": ("spk_front", [u, 0, u + w, SPEAKER_H]), "south": "spk_body", "up": "spk_body",
                 "down": "spk_body", "east": "spk_body", "west": "spk_body"}
        els.append(Gr.box(x0, y0, z0, x1, y1, z0 + SPEAKER_D, faces, name=f"speaker_{side}{k}"))
        u += w
    return els


def _spk_led_box(side):
    """电源灯的位置：高音右边（观众看），贴在音箱正面的小块。颜色跟状态走，是 multipart / BER 的部件，不在静态几何里。"""
    x_left = 16 if side == "l" else -16 + SPEAKER_W
    lu, y1 = 4.5, TABLE_TOP + SPEAKER_H
    return (x_left - lu - 0.5, y1 - 2, SPEAKER_Z, x_left - lu, y1 - 1.5, SPEAKER_Z + 0.5)


def _spk_leds(rgb, on):
    """两只音箱的电源灯（一个部件）。亮的稍大一圈（0.05），盖住灭的，BER 闪红时不打架。"""
    els = []
    for side in ("l", "r"):
        e = Gr.box(*_spk_led_box(side), {f: "led" for f in ("north", "east", "west", "up", "down")},
                   name=f"speaker_{side}_power", emissive=on)
        if on:
            e["from"] = [Gr._num(v - 0.05) for v in e["from"]]
            e["to"] = [Gr._num(v + 0.05) for v in e["to"]]
        els.append(e)
    tex = Gr.flat(rgb, "led_on", edge=False) if on else Gr.flat(rgb, "glass", edge=False)
    return els, {"led": tex}


def _sign_field(img, key, lit, u0, v0):
    """在贴图 img 上 (u0, v0)（单位）处画一块字区：底色 + 居中的像素字（和 TAPEWELL 面板同一套像素字体）。"""
    bg, ink = (SIGN_LIT if lit else SIGN_DARK)[key]
    x0, y0 = int(round(u0 * Gr.PX)), int(round(v0 * Gr.PX))
    w, h = int(SIGN_FIELD_W * Gr.PX), int(SIGN_FIELD_H * Gr.PX)
    mat, height = ("led_on", 132) if lit else ("glass", 124)
    _fill(img, x0, y0, x0 + w, y0 + h, bg, mat, height)
    text_h = 5 * SIGN_SCALE
    Gr.text(img, SIGN_TEXT[key], u0 + SIGN_FIELD_W / 2, v0 + (h - text_h) / 2 / Gr.PX, ink, scale=SIGN_SCALE)
    cv = img.info["pbr"]
    for y in range(y0, y0 + h):                 # 字也是灯箱的一部分：和底色同一种材质（亮着时光影下也发光）
        for x in range(x0, x0 + w):
            cv.set(x, y, mat, height)


def sign_field_texture(key, lit):
    """一块字区的贴图（6.5 × 3 单位）：亮的给自发光部件，灭的画法和灯箱静态正面里的一样。"""
    img = Gr.face(SIGN_FIELD_W, SIGN_FIELD_H, lambda i, j: (SIGN_DARK[key][0], "glass", 124))
    _sign_field(img, key, lit, 0, 0)
    return img


def _sign_front():
    """灯箱正面（15 × 4 单位）：深色外框和中间隔条，两块灭着的字区（字隐约可见）。"""
    x0, y0, _, x1, y1, _ = SIGN_BOX
    W, H = x1 - x0, y1 - y0
    img = Gr.face(W, H, lambda i, j: (SIGN_BODY, "plastic", 120 if j in (0, int(H * 2) - 1) else 128))
    for key, (xl, _, fy0, fy1) in SIGN_FIELDS.items():
        _sign_field(img, key, False, x1 - xl, y1 - fy1)       # 贴图 u = 观众从左到右 = x1 − x，v = 自上而下
    return img


def _sign():
    """灯箱的静态几何：桌面上的底座 + 短杆（钢）+ 灯箱（塑料外壳，字区是玻璃 / 亚克力灯片）。"""
    px0, px1, pz0, pz1 = SIGN_POLE
    x0, y0, z0, x1, y1, z1 = SIGN_BOX
    body = {f: "sign_body" for f in ALL6}
    metal = {f: "frame" for f in ALL6}                       # 杆和底座：和桌腿同一种深灰钢
    return [Gr.box(px0 - 1, TABLE_TOP, pz0, px1 + 1, TABLE_TOP + 0.5, pz1, metal, name="sign_pole_base"),
            Gr.box(px0, TABLE_TOP + 0.5, pz0, px1, y0, pz1, metal, name="sign_pole"),
            Gr.box(x0, y0, z0, x1, y1, z1, {**body, "north": ("sign_front", [0, 0, x1 - x0, y1 - y0])}, name="sign_box")]


def _plate(x0, y0, x1, y1, z, tex, uv=None):
    """贴在灯箱正面前面的薄片（不吸附 0.5 格，只有朝北一面）。"""
    return {"from": [min(x0, x1), y0, Gr._num(z - SIGN_GAP)], "to": [max(x0, x1), y1, z],
            "faces": {"north": {"texture": "#" + tex, "uv": uv or [0, 0, abs(x1 - x0), y1 - y0]}},
            "name": "sign_lit", "neoforge_data": {"block_light": 15, "sky_light": 15}}


def _sign_parts():
    """灯箱的亮字（REC / PLAY）和上传中的琥珀色边框。"""
    z = SIGN_BOX[2]
    for key, (xl, xr, fy0, fy1) in SIGN_FIELDS.items():
        e = _plate(xl, fy0, xr, fy1, z, "field", [0, 0, SIGN_FIELD_W, SIGN_FIELD_H])
        Gr.write_part(f"desk_sign_{key}_on", [e], {"field": sign_field_texture(key, True)})
    x0, y0, _, x1, y1, z1 = SIGN_BOX
    t = 0.5
    frame = [_plate(x0, y1 - t, x1, y1, z, "amber"), _plate(x0, y0, x1, y0 + t, z, "amber"),
             _plate(x1 - t, y0 + t, x1, y1 - t, z, "amber"), _plate(x0, y0 + t, x0 + t, y1 - t, z, "amber")]
    top = {"from": [x0, y1, z], "to": [x1, Gr._num(y1 + SIGN_GAP), z1], "faces": {"up": {"texture": "#amber", "uv": [0, 0, x1 - x0, z1 - z]}},
           "name": "sign_lit", "neoforge_data": {"block_light": 15, "sky_light": 15}}
    Gr.write_part("desk_sign_amber_on", frame + [top], {"amber": Gr.flat(AMBER, "led_on", edge=False)})


def set_elements():
    """整套的静态几何（整套坐标系）：录音桌 + 居中的 J2 4 轨机 + 两只音箱。会动 / 会亮的部件另见 _parts()。"""
    els = _table()
    els += [Gr._translate(e, FOUR_TRACK_OFFSET) for e in four_track_elements()]
    els += _speaker("l") + _speaker("r")
    els += _sign()
    return els


def _lamp(name, rgb, on):
    """一颗指示灯：1 × 0.5 × 0.5 的灯罩。亮的稍大一圈（0.05），盖住灭的那颗，BER 闪灯时不打架。"""
    x = _x(LAMPS[name][0])
    y0 = TABLE_TOP + TIERS[0][2]
    e = Gr.box(x - 0.5, y0, LAMP_Z[0], x + 0.5, y0 + 0.5, LAMP_Z[1], {f: "lamp" for f in ("north", "east", "west", "up", "south")},
               name=f"lamp_{name}", emissive=on)
    if on:
        g = 0.05
        e["from"] = [Gr._num(v - g) for v in e["from"]]
        e["to"] = [Gr._num(v + g) for v in e["to"]]
    tex = Gr.flat(rgb, "led_on", edge=False) if on else Gr.flat(Gr.shade(rgb, 0.3), "glass", edge=False)
    return [e], {"lamp": tex}


def _parts():
    """部件模型：multipart 叠加的灯（主格坐标 = 整套坐标），BER 画的卷盘轴、电平表灯段、闪灯。"""
    for name, (u, rgb) in LAMPS.items():
        for on in (True, False):
            els, tex = _lamp(name, rgb, on)
            Gr.write_part(f"desk_lamp_{name}_{'on' if on else 'off'}", els, tex)
    # 卷盘轴：白色十字（1.5 × 0.5 两臂），以转轴为原点
    px, py, pz = REEL_PIVOTS[0]
    hub = {f: "hub" for f in ("north", "south", "east", "west", "up")}
    reel = [Gr.box(px - 0.75, py, pz - 0.25, px + 0.75, py + 0.5, pz + 0.25, hub, name="reel"),
            Gr.box(px - 0.25, py, pz - 0.75, px + 0.25, py + 0.5, pz + 0.75, hub, name="reel")]
    Gr.write_part("desk_reel", reel, {"hub": Gr.flat((214, 210, 200), "plastic", edge=False)}, pivot=REEL_PIVOTS[0])
    # 电平表灯段：1/8 × 1/8 的小方片，贴在窗前 0.02；原点在灯段的左上角（观众看），向 −x、−y 长
    s = 1 / Gr.PX
    seg = {"from": [-s, -s, -0.02], "to": [0, 0, 0], "faces": {"north": {"texture": "#led", "uv": [0, 0, 1, 1]}},
           "name": "meter_segment", "neoforge_data": {"block_light": 15, "sky_light": 15}}
    for k, rgb in (("g", LED_G), ("y", LED_Y), ("r", LED_R)):
        Gr.write_part(f"desk_meter_{k}", [seg], {"led": Gr.flat(rgb, "led_on", edge=False)})
    _sign_parts()
    for name, rgb in SPK_LEDS.items():
        Gr.write_part(f"desk_spk_led_{name}", *_spk_leds(rgb, True))
    Gr.write_part("desk_spk_led_off", *_spk_leds(SPK_LED_OFF, False))


def _parts_json():
    """BER 用的坐标（Task 6 的 Java 读这个文件，不手抄数字）。"""
    data = {"frame": "north-facing set coordinates in 1/16 block; main cell spans x 0..16, the cell to the viewer's right x -16..0",
            "reel_pivots": [list(p) for p in REEL_PIVOTS], "meters": METER_ORIGINS}
    path = os.path.join(Gr.ASSETS, "riffcraft_parts", DESK_ID + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(data, fh, indent=1)


ITEM_DISPLAY = {     # 物品显示整套（2 × 2 格）：比单格方块缩小一半左右
    "gui": {"rotation": [30, 225, 0], "translation": [0, -1, 0], "scale": [0.32, 0.32, 0.32]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.12, 0.12, 0.12]},
    "fixed": {"rotation": [0, 180, 0], "translation": [0, -1, 0], "scale": [0.3, 0.3, 0.3]},
    "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2, 0], "scale": [0.18, 0.18, 0.18]},
    "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 0, 0], "scale": [0.2, 0.2, 0.2]},
    "firstperson_lefthand": {"rotation": [0, 225, 0], "translation": [0, 0, 0], "scale": [0.2, 0.2, 0.2]},
}


def desk():
    els, tex = set_elements(), _set_textures()
    lamps = [({"playing": True}, "part/desk_lamp_play_on"), ({"playing": False}, "part/desk_lamp_play_off"),
             ({"rec": "recording"}, "part/desk_lamp_rec_on"), ({"rec": "off|count_in|uploading"}, "part/desk_lamp_rec_off"),
             ({}, "part/desk_lamp_amber_off"),
             ({"playing": True}, "part/desk_sign_play_on"), ({"rec": "recording"}, "part/desk_sign_rec_on"),
             ({"rec": "uploading"}, "part/desk_sign_amber_on"),
             ({"rec": "off", "playing": False}, "part/desk_spk_led_blue"), ({"rec": "off", "playing": True}, "part/desk_spk_led_green"),
             ({"rec": "recording"}, "part/desk_spk_led_red"), ({"rec": "uploading"}, "part/desk_spk_led_amber"),
             ({"rec": "count_in"}, "part/desk_spk_led_off")]
    Gr.write_multiblock(DESK_ID, Gr.SHAPES["DESK"], els, tex, parts=lamps)
    _parts()
    _parts_json()
    panel()
    # 物品：整套居中（x 往 +8 挪，整套 −16…16 → −8…24，在模型允许的 −16…32 里）
    refs = {k: v if isinstance(v, str) else Gr.write_texture(v) for k, v in tex.items()}
    Gr.write_model(f"item/{DESK_ID}", [Gr._translate(e, (8, 0, 0)) for e in els], refs,
                   {"parent": "minecraft:block/block", "display": ITEM_DISPLAY})
    old = os.path.join(Gr.ASSETS, "models", "block", DESK_ID + ".json")      # J2 的单格模型已不用
    if os.path.exists(old):
        os.remove(old)


# ------------------------------------------------------------------ 审美关卡预览（tools/preview_sets.py desk）
METER_FLOOR_DB = -48


def meter_fill(level):
    """电平（线性峰值）→ 表上亮到哪儿（0–1，−48…0 dB 线性），与 Java 的 DeskVisuals.fill 相同。"""
    if not level > 0:
        return 0.0
    return max(0.0, min(1.0, (20 * math.log10(level) - METER_FLOOR_DB) / -METER_FLOOR_DB))


def meter_leds(fill, count):
    """一条 count 颗灯的表点亮几颗：ceil(fill · count)，与 Java 的 DeskVisuals.leds 相同。"""
    if not fill > 0:
        return 0
    return math.ceil(min(1.0, fill) * count)


def _meter_parts(levels_db):
    """电平表灯段的部件姿势（和 RecordingDeskRenderer 一样按 METER_ORIGINS 一颗颗摆）。levels_db：6 条表各自的电平。"""
    import preview_sets as PS
    out = []
    for m, db in zip(METER_ORIGINS, levels_db):
        for k in range(meter_leds(meter_fill(10 ** (db / 20)), m["count"])):
            colour = "r" if k >= m["red_from"] else "y" if k >= m["yellow_from"] else "g"
            at = tuple(m["origin"][i] + k * m["step"][i] for i in range(3))
            out.append((f"desk_meter_{colour}", PS.pose(at)))
    return out


def _register_preview():
    import preview_sets as PS
    shape = Gr.SHAPES["DESK"]
    still = [("desk_reel", PS.pose(p)) for p in REEL_PIVOTS]           # 空闲：卷盘轴 0°，电平表全灭
    # 走着的场景：卷盘轴转 45°，电平表第 1–4 轨 −30 / −18 / −9 / −3 dB、L R −1 dB（一颗颗亮，平滑）
    spin = [("desk_reel", PS.pose(p, yaw=45)) for p in REEL_PIVOTS] + _meter_parts((-30, -18, -9, -3, -1, -1))
    here = PS.pose((0, 0, 0))
    blink = [(p, here) for p in ("desk_lamp_rec_on", "desk_sign_rec_on", "desk_spk_led_red")]   # 预备拍闪亮的那一下（BER 画）
    scenes = [{"name": n, "block": DESK_ID, "shape": shape, "state": st, "parts": parts}
              for n, st, parts in (("idle", {"playing": False, "rec": "off"}, still),
                                   ("play", {"playing": True, "rec": "off"}, spin),
                                   ("countin", {"playing": True, "rec": "count_in"}, spin + blink),
                                   ("rec", {"playing": True, "rec": "recording"}, spin),
                                   ("upload", {"playing": True, "rec": "uploading"}, spin + [("desk_lamp_amber_on", here)]))]
    # 远处看：约 8 格外（1080p、视野 70°）的实际像素大小，四个状态并排，白天一排、夜里一排
    far = {"scenes": ["idle", "play", "countin", "upload"], "distance": 8}
    # 比例对照：观众右手边放 J2 的箱头叠箱体（各 1 格），再往右地上放一个效果器（世界里按 0.5 倍画，同 PedalBlockRenderer）
    compare = [("riffcraft:block/cabinet_brit_412", PS.place((-40, 0, 0))),
               ("riffcraft:block/amp_head_brit", PS.place((-40, 16, 0))),
               ("riffcraft:item/pedal_verdant_od", PS.place((-52, 0, -2), scale=0.5))]
    PS.register("desk", {"kind": "blocks", "scenes": scenes, "compare": compare, "far": far})


_register_preview()


if __name__ == "__main__":
    import gen_gear
    sys.exit(gen_gear.main())
