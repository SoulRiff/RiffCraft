#!/usr/bin/env python3
"""
精修版录音台（TAPEWELL TW-4 盒带四轨 + REC / PLAY 灯箱）与监听音箱。
入口：recording_desk()、monitor_speaker()，各自写齐模型、部件、blockstate、物品、部件坐标（和界面面板）。
比例、外形包络、卷盘轴心、灯箱位置沿用 gen_desk / gen_compact（Java 的碰撞箱和插口按它们写死）；
零件与画布同 gen_gear_refined：models/surface.py + models/gearkit.py。朝北，+x 是观众左手边。
预览里的点亮灯段用 meter_parts(dB)；卷盘轴心是 REELS。
"""
import json
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_desk as D  # noqa: E402
from models import gear as Gr, gearkit as K, surface as S  # noqa: E402
from models.luthier import side_faces  # noqa: E402

DESK_ID, SPEAKER_ID = "recording_desk", "monitor_speaker"
SIDES = ("north", "south", "east", "west")
ALL6 = K.ALL6

# ------------------------------------------------------------------ 材质
def p_vinyl(x, y):
    """细皮纹贴膜：比箱体皮面细一半、浅得多（小音箱近看不起棋盘格）。"""
    a, b = (x + 2 * ((y // 2) % 3)) % 5, y % 2
    if a == 0 and b == 0:
        return 0.55, 0.04, 8
    if a == 3 and b == 1:
        return -0.45, -0.04, -8
    return 0, 0, 0


PANEL = S.Mat((64, 66, 76), 150, 11, 0, S.p_brush_h, 0.18)         # 石墨灰喷漆面板
PANEL_DK = S.Mat((38, 39, 46), 120, 11, 0, S.p_flat, 0.6)
SILVER = S.Mat((168, 171, 178), 182, 255, 0, S.p_brush_h, 0.3)     # 拉丝铝（表桥、框条）
SHELL = S.Mat((48, 48, 55), 112, 9, 6, S.p_flat, 0.7)              # 模压机壳
WALNUT = S.Mat((116, 68, 40), 184, 10, 8, lambda x, y: S.p_rosewood(y, x), 0.75)   # 胡桃木侧板（清漆）
LEATHER = S.Mat((58, 42, 34), 96, 6, 30, S.p_tolex, 0.25)           # 手托皮垫
SMOKE = S.Mat((20, 22, 28), 238, 12)                               # 深色光面玻璃 / 亚克力
VINYL = S.Mat((33, 32, 38), 100, 4, 18, p_vinyl, 0.5)            # 音箱乙烯皮
BAFFLE = S.Mat((54, 55, 62), 146, 11, 0, S.p_flat, 0.6)
CONE = S.Mat((214, 210, 196), 62, 9, 30, S.p_flat, 0.75)           # 纸盆
SURROUND = S.Mat((34, 32, 36), 112, 8, 0, S.p_flat, 0.9)
PLATE = S.Mat((32, 33, 40), 150, 255, 0, S.p_flat, 0.8)            # 黑色阳极铝（哑面）
FRAME = S.Mat((172, 175, 184), 196, 255, 0, S.p_flat, 0.8)        # 灯箱铝框
RED_PL = S.Mat((188, 40, 36), 178, 11)

INK = (228, 230, 224)
INK_DIM = (150, 154, 160)
CH_RGB = ((222, 70, 56), (236, 186, 46), (70, 184, 100), (66, 136, 222))     # 四个通道的识别色
MASTER_RGB = (232, 232, 226)


def _px(u):
    return int(round(u * 8))


# ------------------------------------------------------------------ 录音台布局（单位；u = 观众从左到右 = 16 − x）
STRIP_U = (1.75, 3.5, 5.25, 7.0)
MASTER_U = 8.75
FADER_Z = (2.75, 5.0)
FADER_POS = (3.875, 4.25, 3.375, 3.75, 4.125)          # 每根推子停的位置（z）
KNOB_HI, KNOB_LO, KNOB_PAN = 9.0, 7.25, 11.0
TOP = (2.0, 2.5, 3.0, 4.5)                             # 四级台面高度（不超过碰撞箱 4.5）
KEY_U = (10.5, 11.5, 12.5, 13.5, 14.5)                 # 倒带、快进、停止、播放、录音
LAMP_U = {"amber": 12.5, "play": 13.5, "rec": 14.5}
LAMP_RGB = {"amber": (255, 164, 40), "play": (70, 232, 110), "rec": (255, 58, 44)}
BAY_U = (10.875, 15.125)
BAY_Z = (6.25, 9.625)
LCD_U, LCD_Z = (11.125, 14.875), (10.5, 11.75)
REELS = [(p[0] + 8, p[1] - 12, p[2]) for p in D.REEL_PIVOTS]      # 主机格内坐标（与 gen_compact.HOST_REELS 一致）

# 电平表窗：表桥正面（z 12.5），6 行 × 一排分段
METER_X = (6.0, 15.0)
METER_Y = (3.0, 4.5)
METER_Z = 12.5
SEG_PX0, SEG_STEP, SEG_W = 4, 3, 2
SEG_COUNT = (int((METER_X[1] - METER_X[0]) * 8) - SEG_PX0 - 2) // SEG_STEP
YELLOW_FROM = next(k for k in range(SEG_COUNT) if k / (SEG_COUNT - 1) > 0.65)
RED_FROM = next(k for k in range(SEG_COUNT) if k / (SEG_COUNT - 1) > 0.85)
METERS = [{"origin": [METER_X[1] - SEG_PX0 / 8, METER_Y[1] - (1 + 2 * r) / 8, METER_Z], "step": [-SEG_STEP / 8, 0, 0],
           "count": SEG_COUNT, "yellow_from": YELLOW_FROM, "red_from": RED_FROM} for r in range(6)]


def meter_parts(levels_db):
    """预览用：按电平摆出点亮的灯段（替代 gen_compact.host_meter_parts）。"""
    import preview_sets as PS
    out = []
    for m, db in zip(METERS, levels_db):
        for k in range(D.meter_leds(D.meter_fill(10 ** (db / 20)), m["count"])):
            c = "r" if k >= m["red_from"] else "y" if k >= m["yellow_from"] else "g"
            out.append((f"desk_meter_{c}", PS.pose(tuple(m["origin"][i] + k * m["step"][i] for i in range(3)))))
    return out


# ------------------------------------------------------------------ 画布：按位置取图
def _deck_uv(x0, z0, x1, z1):
    """台面（顶面，转 180°）：画布横向 = u = 16 − x，纵向 = 15 − z（上 = 后）。"""
    return ("deck", [16 - x1, 15 - z1, 16 - x0, 15 - z0], 180)


def _screw(s, x, y):
    x, y = int(round(x)), int(round(y))
    s.disc(x, y, 1.6, K.CHROME, 0.6, 0.5, dome=0.6)
    s.px(x - 1, y - 1, K.HOLE, 0, 0.1)
    s.px(x, y, K.HOLE, 0, 0.1)


def _line(s, x0, y0, x1, y1, rgb, smooth=140):
    for y in range(y0, y1):
        for x in range(x0, x1):
            s.set(x, y, rgb, smooth, 11, None)


ICONS = {"rew": ("..#..#", ".##.##", "######", ".##.##", "..#..#"), "ff": ("#..#..", "##.##.", "######", "##.##.", "#..#.."),
         "stop": ("#####", "#####", "#####", "#####", "#####"), "play": ("#....", "###..", "#####", "###..", "#...."),
         "rec": (".###.", "#####", "#####", "#####", ".###.")}


def _icon(s, name, cx, y, rgb):
    g = ICONS[name]
    for j, row in enumerate(g):
        for i, c in enumerate(row):
            if c == "#":
                s.set(cx - len(row) // 2 + i, y + j, rgb, 130, 11, 0.15)


def _deck():
    """四级台面共用一张顶视图。"""
    s = S.Surf(128)
    Y = lambda z: _px(15 - z)
    X = lambda u: _px(u)
    s.rect(0, 0, 128, 128, PANEL)
    # 各级前沿：一道亮棱；后沿（贴着上一级的立面）一道接触阴影
    for z0, z1, mat in ((2.25, 6.0, PANEL), (6.0, 10.0, PANEL), (10.0, 12.5, PANEL), (12.5, 15.0, SILVER)):
        a, b = Y(z1), Y(z0)
        s.rect(0, a, 128, b, mat, 0.2 if mat is SILVER else 0)
        s.rect(0, b - 1, 128, b, mat, 1.8, -0.5)
        if z1 < 15:
            s.shade(0, a, 128, a + 1, 2.0, 160)
            s.shade(0, a + 1, 128, a + 2, 0.9, 200)
    for u in (0.875, 14.875):
        for z in (2.6, 5.7, 12.0):
            _screw(s, X(u) + 1, Y(z))
    # 通道条：竖分隔线、推子槽 + 刻度、底部色条与号码
    for u in (2.625, 4.375, 6.125, 7.875, 9.625):
        _line(s, X(u), Y(12.25), X(u) + 1, Y(2.5), (30, 31, 37))
        _line(s, X(u) + 1, Y(12.25), X(u) + 2, Y(2.5), (104, 108, 120))
    for n, u in enumerate(STRIP_U + (MASTER_U,)):
        cx = X(u)
        rgb = (CH_RGB + (MASTER_RGB,))[n]
        a, b = Y(FADER_Z[1]), Y(FADER_Z[0])
        s.rect(cx - 2, a - 1, cx + 2, b + 1, PANEL_DK, -1.0, -0.6)
        s.rect(cx - 1, a, cx + 1, b, K.HOLE, -0.5, -2.0)
        for i in range(0, b - a + 1, 3):
            long = i % 9 == 0
            for side in (-1, 1):
                x0 = cx + (3 if side > 0 else -3 - (2 if long else 1))
                _line(s, x0, a + i, x0 + (2 if long else 1), a + i + 1, INK if long else INK_DIM)
        s.drop(cx - 2, a - 1, cx + 2, b + 1, 1, 0.5)
        _line(s, cx - 6, Y(5.875), cx + 6, Y(5.875) + 7, rgb)
        s.text(str(n + 1) if n < 4 else "ST", cx, Y(5.875) + 1, (24, 24, 30), z=0.12)
    # 旋钮座：影子 + 一圈刻度点
    for u in STRIP_U:
        for z in (KNOB_HI, KNOB_LO, KNOB_PAN):
            cx, cy = X(u), Y(z)
            s.disc(cx + 0.5, cy + 1.0, 5.6, PANEL_DK, -0.3, -0.3)
            for k in range(7):
                t = math.radians(-135 + 45 * k)
                s.set(int(math.floor(cx + 6.4 * math.sin(t))), int(math.floor(cy - 6.4 * math.cos(t))), INK, 130, 11, 0.1)
    for t, z in (("HI", KNOB_HI), ("LO", KNOB_LO), ("PAN", KNOB_PAN)):
        s.text(t, X(MASTER_U), Y(z) - 2, INK, z=0.12)
    s.text("EQ", X(MASTER_U), Y((KNOB_HI + KNOB_LO) / 2) - 2, INK_DIM, z=0.12)
    _line(s, X(1.0), Y(12.25) + 0, X(9.5), Y(12.25) + 1, INK_DIM)
    # 走带键底槽、指示灯座与小字
    s.rect(X(9.9), Y(4.375), X(15.1), Y(2.375), PANEL_DK, -1.2, -1.2)
    s.drop(X(9.9), Y(4.375), X(15.1), Y(2.375), 1, 0.7)
    for name in ("amber", "play", "rec"):
        cx = X(LAMP_U[name])
        s.disc(cx, Y(4.875), 3.4, K.CHROME, -0.8, 0.2)
        s.disc(cx, Y(4.875), 2.4, K.HOLE, 0, -0.5)
        _line(s, cx - 2, Y(5.5), cx + 2, Y(5.5) + 1, LAMP_RGB[name])
    s.text("TAPE", X(11.0), Y(5.5), INK_DIM, z=0.1)
    # 卡带仓底：深色凹槽、两卷磁带、磁带路径与磁头
    a, b, c, d = X(BAY_U[0]), Y(BAY_Z[1]), X(BAY_U[1]), Y(BAY_Z[0])
    s.rect(a, b, c, d, SMOKE, -0.6, -2.0)
    tape = S.Mat((128, 80, 48), 186, 10, 0, S.p_flat, 0.9)
    mid = Y(7.75)
    for (x, _, _), r in zip(REELS, (10.5, 7.5)):
        cx = X(16 - x)
        s.disc(cx, mid, r, tape, 0.2, -1.4)
        for rr in range(4, int(r), 2):
            for i in range(160):
                t = i * math.pi / 80
                s.px(int(cx + rr * math.cos(t)), int(mid + rr * math.sin(t)), tape, -1.0, -1.45)
        s.disc(cx, mid, 4, PANEL_DK, -0.6, -1.3)
    _line(s, a + 4, d - 5, c - 4, d - 4, (116, 76, 50), 176)
    s.rect((a + c) // 2 - 4, d - 4, (a + c) // 2 + 4, d - 1, K.CHROME, 0.2, -1.0)
    for x in (a + 3, c - 6):
        s.disc(x + 1.5, d - 4.5, 2, K.CHROME, -0.3, -1.0, dome=0.5)
    s.shade(a, b, c, b + 3, 1.3, 150)
    s.shade(a, b, a + 2, d, 0.9, 170)
    # 计数器液晶（自发光）
    a, b, c, d = X(LCD_U[0]), Y(LCD_Z[1]), X(LCD_U[1]), Y(LCD_Z[0])
    for y in range(b, d):
        for x in range(a, c):
            s.px(x, y, S.Mat((14, 40, 30), 240, 12), 0.6 if y - b < 2 else 0, -0.5, emit=70)
    s.text("00 42", (a + c) // 2 - 3, b + 3, (130, 255, 170), z=-0.5, emit=240)
    for y in (b + 4, b + 6):
        s.set((a + c) // 2 - 3, y, (130, 255, 170), 200, 10, -0.5, 240)
    for k, h in enumerate((2, 4, 6)):
        for y in range(d - 2 - h, d - 2):
            s.set(c - 7 + k * 2, y, (130, 255, 170), 200, 10, -0.5, 220)
    # 表桥顶：铭牌
    y0 = Y(15.0)
    s.text("TAPEWELL", X(4.75), y0 + 2, (26, 26, 34), scale=2, z=-0.3, smooth=90)
    s.rect(X(10.25), y0 + 1, X(15.0), y0 + 13, PLATE, 0, 0.3)
    s.text("TW-4", X(12.625), y0 + 2, (240, 196, 90), scale=2, z=0.4)
    # 电平刻度（和灯段对齐）
    for db, t in ((-48, "48"), (-24, "24"), (-12, "12"), (0, "0")):
        k = D.meter_leds(D.meter_fill(10 ** (db / 20)), SEG_COUNT)
        u = 16 - METER_X[1] + (SEG_PX0 + SEG_STEP * max(0, k - 1) + 1) / 8
        s.text(t, X(u), Y(12.5) - 6, (44, 44, 54), z=-0.3, smooth=90)
    return s


def _riser():
    """所有朝前的立面共用（按位置：u = 16 − x，v = 6 − y）。"""
    s = S.Surf(128)
    Y = lambda y: _px(6 - y)
    s.rect(0, 0, 128, 128, SHELL)
    # 手托皮垫（y 0.5–1.875）：缝线 + 耳机口标字
    s.panel(0, Y(1.875), 128, Y(0.5), LEATHER, 0, 0, 1.6, -1.6)
    for x in range(9, 119, 5):
        for y in (Y(1.875) + 2, Y(0.5) - 3):
            _line(s, x, y, x + 3, y + 1, (104, 80, 60), 90)
    s.text("PHONES", _px(16 - 11.0), Y(1.375), (168, 144, 114), z=-0.1)
    # 台阶立面：一道细银线
    for y in (2.5, 3.0):
        s.rect(0, Y(y), 128, Y(y) + 1, SILVER, 1.4, 0.2)
    # 电平表窗：深色玻璃 + 6 行熄灭的灯段
    a, b, c, d = _px(16 - METER_X[1]), Y(METER_Y[1]), _px(16 - METER_X[0]), Y(METER_Y[0])
    s.rect(a, b, c, d, SMOKE, -0.8, -1.0)
    for r in range(6):
        for k in range(SEG_COUNT):
            rgb = (74, 30, 28) if k >= RED_FROM else (70, 58, 24) if k >= YELLOW_FROM else (26, 62, 38)
            x = a + SEG_PX0 + SEG_STEP * k
            _line(s, x, b + 1 + 2 * r, x + SEG_W, b + 2 + 2 * r, rgb, 228)
        _line(s, a + 1, b + 1 + 2 * r, a + 3, b + 2 + 2 * r, (CH_RGB + (MASTER_RGB, MASTER_RGB))[r], 200)
    # 表窗右边：磁带机型号
    s.text("4-TRACK", _px(12.75), Y(4.375), INK, z=0.1)
    s.text("CASSETTE", _px(12.75), Y(3.75), INK_DIM, z=0.1)
    return s


def _rear():
    """背板（朝后面共用：u = x，v = 6 − y）。"""
    s = S.Surf(128)
    Y = lambda y: _px(6 - y)
    s.rect(0, 0, 128, 128, SHELL)
    s.panel(8, Y(4.375), 120, Y(0.625), PLATE, 0, 0, 1.4, -1.4)
    for x in (11, 116):
        for y in (Y(4.375) + 3, Y(0.625) - 3):
            _screw(s, x, y)
    for x in range(72, 108, 4):                                   # 散热缝（右上）
        s.rect(x, Y(4.0), x + 2, Y(3.25), K.HOLE, 0, -1.5)
        s.rect(x, Y(3.25), x + 2, Y(3.25) + 1, SILVER, -0.5, 0.2)
    s.text("TAPEWELL TW-4", 40, Y(3.875), INK, z=0.1)
    for x, t, rgb in ((5.6, "SPK", (236, 186, 46)), (10.4, "INST", (222, 70, 56))):
        _line(s, _px(x) - 9, Y(1.625) - 1, _px(x) + 9, Y(1.625) + 7, rgb)
        s.text(t, _px(x), Y(1.625), (22, 22, 28), z=0.12)
        s.disc(_px(x), Y(2.5), 6, SILVER, -0.6, 0.1)
    s.text("PWR", _px(2.75), Y(1.625), INK, z=0.1)
    s.text("12V", _px(13.375), Y(1.625), INK, z=0.1)
    return s


def _wood():
    s = S.Surf(128)
    s.rect(0, 0, 128, 128, WALNUT)
    return s


def _desk_parts(k):
    """四轨机的小零件贴图。"""
    for n, rgb in enumerate(CH_RGB + (MASTER_RGB,)):
        m = S.Mat(rgb, 176, 11, 0, S.p_flat, 0.9)

        def cap(s, x, y, m=m, white=n == 4):
            s.panel(x, y, x + 8, y + 5, m, 0, 0.2, 1.8, -1.6)
            s.rect(x + 1, y + 2, x + 7, y + 3, K.BLACK_PLASTIC if white else S.Mat((244, 242, 232), 160, 11), 0, -0.5)
        k.add(f"cap{n}", 8, 5, cap)
        k.add(f"cap_side{n}", 8, 3, lambda s, x, y, m=m: [s.px(x + a, y + b, m, 0.4 - b) for a in range(8) for b in range(3)])
    for name, rgb in (("eq", (52, 112, 196)), ("lo", (56, 160, 132)), ("pan", (196, 198, 204))):
        m = S.Mat(rgb, 170, 11, 0, S.p_flat, 0.9)

        def top(s, x, y, m=m):
            s.disc(x + 5, y + 5, 7.5, m, 0, dome=0.4)
            s.disc(x + 4.5, y + 4.5, 2.2, m, 1.0)
        k.add(f"knob_{name}", 10, 10, top)
    for n, icon in enumerate(("rew", "ff", "stop", "play", "rec")):
        mat = RED_PL if icon == "rec" else SILVER

        def key(s, x, y, mat=mat, icon=icon):
            s.panel(x, y, x + 7, y + 14, mat, 0, 0.2, 1.6, -1.6)
            s.rect(x + 1, y + 11, x + 6, y + 12, mat, -1.2, -0.3)
            _icon(s, icon, x + 3, y + 4, (250, 240, 236) if icon == "rec" else (26, 26, 34))
        k.add(f"key{n}", 7, 14, key)
    k.add("key_side", 8, 5, lambda s, x, y: [s.px(x + a, y + b, SILVER, 0.4 - 0.6 * b) for a in range(8) for b in range(5)])
    k.add("key_red", 8, 5, lambda s, x, y: [s.px(x + a, y + b, RED_PL, 0.4 - 0.6 * b) for a in range(8) for b in range(5)])
    k.add("silver", 16, 8, lambda s, x, y: s.panel(x, y, x + 16, y + 8, SILVER, 0, 0.2, 1.4, -1.2))
    k.add("bezel", 24, 4, lambda s, x, y: s.panel(x, y, x + 24, y + 4, PLATE, 0, 1.0, 1.8, -1.0))
    k.add("door", 40, 6, lambda s, x, y: [s.panel(x, y, x + 40, y + 6, SILVER, 0, 0.2, 1.4, -1.2),
                                          s.text("HI-SPEED", x + 20, y, (30, 30, 38), z=0)])
    k.add("shell", 16, 16, lambda s, x, y: s.rect(x, y, x + 16, y + 16, SHELL))
    k.add("shell_edge", 16, 4, lambda s, x, y: [s.px(x + a, y + b, SHELL, 1.4 if b == 0 else -0.4) for a in range(16) for b in range(4)])
    k.add("leather", 16, 8, lambda s, x, y: s.panel(x, y, x + 16, y + 8, LEATHER, 0, 0.6, 1.6, -0.6))
    k.jack_face()

    def socket(s, x, y):
        s.panel(x, y, x + 10, y + 8, K.BLACK_PLASTIC, 0, 0.6, 1.4, -1.2)
        s.rect(x + 3, y + 2, x + 7, y + 6, K.HOLE, 0, -1.5)
        s.px(x + 4, y + 3, K.CHROME, 1)
        s.px(x + 5, y + 4, K.CHROME, 0)
    k.add("socket", 10, 8, socket)
    k.add("rocker", 6, 10, lambda s, x, y: [s.panel(x, y, x + 6, y + 10, RED_PL, 0, 0, 1.6, -1.6), s.rect(x + 2, y + 2, x + 4, y + 4, K.BLACK_PLASTIC, 2)])


def _f(k, key, dirs):
    return {d: k[key] for d in dirs}


def _knob(k, x, z, y, cap):
    """小旋钮：像素圆柱（两盒）+ 指针。"""
    k.star((x, z), "y", y, y + 0.5, 0.5, cap, "knurl", "knob")
    k.box(x - 0.0625, y + 0.48, z, x + 0.0625, y + 0.54, z + 0.54, _f(k, "ink", ("up",) + SIDES), "knob_part")


# ------------------------------------------------------------------ 灯箱
BX0, BY0, BZ0, BX1, BY1, BZ1 = 0.5, 8.0, 14.25, 15.5, 12.0, 16.0
FIELD_X = {"rec": (8.5, 15.0), "play": (1.0, 7.5)}                  # 与 gen_desk.SIGN_FIELDS + gen_compact.SIGN_D 一致
SIGN_RGB = {"rec": (232, 36, 30), "play": (34, 184, 82)}
LETTERS = {
    "R": ("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
    "E": ("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
    "C": (".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
    "P": ("####.", "#...#", "#...#", "####.", "#....", "#....", "#...."),
    "L": ("#....", "#....", "#....", "#....", "#....", "#....", "#####"),
    "A": (".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
    "Y": ("#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."),
}


def _word(text, w, h):
    """亚克力大字的像素集合：5×7 放大 2 倍，外角削一像素。"""
    cells = set()
    total = len(text) * 10 + (len(text) - 1) * 2
    x0, y0 = (w - total) // 2, (h - 14) // 2
    for n, ch in enumerate(text):
        g = LETTERS[ch]
        on = lambda i, j: 0 <= j < 7 and 0 <= i < 5 and g[j][i] == "#"
        for j in range(7):
            for i in range(5):
                if not on(i, j):
                    continue
                for a in range(2):
                    for b in range(2):
                        dx, dy = (-1 if a == 0 else 1), (-1 if b == 0 else 1)
                        if not (on(i + dx, j) or on(i, j + dy) or on(i + dx, j + dy)):
                            continue
                        cells.add((x0 + n * 12 + i * 2 + a, y0 + j * 2 + b))
    return cells


def _field(s, ox, oy, key, lit):
    """一块字区（52 × 24 像素）。亮：中间热、四边深，字白热、字外一圈光晕；灭：深色半透明亚克力，字隐约可见。"""
    w, h = 52, 24
    rgb = SIGN_RGB[key]
    letters = _word("REC" if key == "rec" else "PLAY", w, h)
    halo = {(x + a, y + b) for x, y in letters for a in (-1, 0, 1) for b in (-1, 0, 1)} - letters
    s.rect(ox, oy, ox + w, oy + h, SMOKE, 0, 0)
    for y in range(h):
        for x in range(w):
            edge = min(x, y, w - 1 - x, h - 1 - y)
            if lit:
                if (x, y) in letters:
                    top = (x, y - 1) not in letters
                    c, e = S.mix(rgb, (255, 252, 244), 0.97 if top else 0.88), 254
                elif (x, y) in halo:
                    c, e = S.mix(rgb, (255, 236, 200), 0.34), 235
                else:
                    c = S.mix(rgb, (0, 0, 0), 0.42) if edge == 0 else S.mix(rgb, (0, 0, 0), 0.22) if edge < 3 else S.mix(rgb, (255, 210, 160), 0.10 if 5 <= y < h - 5 else 0.0)
                    e = 150 if edge < 3 else 205
                s.set(ox + x, oy + y, c, 232, 12, 0.3 if (x, y) in letters else 0.0, e)
            else:
                base = S.mix((20, 16, 22), rgb, 0.17)
                if (x, y) in letters:
                    c = S.mix(base, rgb, 0.34 if (x, y - 1) in letters else 0.55)
                else:
                    c = S.mix(base, (0, 0, 0), 0.35) if edge == 0 else base
                    if 0 <= x + y * 2 - 14 < 4 or 0 <= x + y * 2 - 21 < 2:       # 斜向反光
                        c = S.mix(c, (190, 200, 224), 0.10)
                s.set(ox + x, oy + y, c, 238, 12, 0.3 if (x, y) in letters else 0.0)


def _sign_tex():
    """灯箱外壳：上 = 正面（铝框 + 两块熄灭的字区），下 = 背面与四周。"""
    s = S.Surf(128)
    s.rect(0, 0, 128, 128, SHELL)
    s.panel(0, 0, 120, 32, FRAME, 0, 0.0, 1.8, -1.8)
    for key, (xa, xb) in FIELD_X.items():
        ox = _px(BX1 - xb)
        s.rect(ox - 1, 3, ox + 53, 29, K.HOLE, 0, -1.2)
        _field(s, ox, 4, key, False)
    for x in (2, 60, 118):
        for y in (2, 30):
            _screw(s, x, y)
    # 背面（v 5–9 单位）
    s.panel(0, 40, 120, 72, SHELL, 0, 0, 1.6, -1.6)
    for x in range(8, 40, 4):
        for a in (x, x + 80):
            s.rect(a, 46, a + 2, 66, K.HOLE, 0, -1.4)
            s.rect(a + 2, 46, a + 3, 66, SHELL, 1.4, 0.2)
    s.rect(42, 45, 78, 67, PLATE, 0.2, 0.3)
    s.drop(42, 45, 78, 67, 1, 0.8)
    s.text("STUDIO", 60, 49, INK, z=0.4)
    s.text("SIGN", 60, 57, INK_DIM, z=0.4)
    for x in (4, 115):
        for y in (44, 68):
            _screw(s, x, y)
    # 顶 / 底（v 10–11.75）、两侧（v 12–16）
    s.panel(0, 80, 120, 94, SHELL, 0, 0.4, 1.4, -1.2)
    s.panel(0, 96, 14, 128, SHELL, 0, 0, 1.4, -1.2)
    return s


def _sign_front_uv(x0, y0, x1, y1):
    return ("sign", [BX1 - x1, BY1 - y1, BX1 - x0, BY1 - y0])


def _sign(k):
    k.add("pole", 8, 16, lambda s, x, y: [s.px(x + a, y + b, K.CHROME, (-1.6, -0.4, 1.4, 2.6, 0.6, -0.8, -1.8, -0.6)[a], slope=((a - 3.5) * 0.12, 0)) for a in range(8) for b in range(16)])
    k.add("frame", 16, 4, lambda s, x, y: s.panel(x, y, x + 16, y + 4, FRAME, 0, 0.4, 1.4, -1.2))
    k.add("steel_top", 24, 8, lambda s, x, y: s.panel(x, y, x + 24, y + 8, K.STEEL, 0, 0, 1.6, -1.6))
    # 底座与灯杆（钢）：底座在机身背后 z 15–16
    k.box(6.5, 0, 15.0, 9.5, 0.5, 16.0, _f(k, "steel_top", ALL6), "sign_pole_base")
    k.star((8.0, 15.5), "y", 0.5, BY0, 0.42, "steel_top", "pole", "sign_pole")
    k.box(7.25, BY0 - 0.625, 15.0, 8.75, BY0 - 0.012, 16.0, _f(k, "steel_top", ALL6), "sign_collar")
    k.box(BX0, BY0, BZ0, BX1, BY1, BZ1, {"north": ("sign", [0, 0, 15, 4]), "south": ("sign", [0, 5, 15, 9]), "up": ("sign", [0, 10, 15, 11.75]),
                                          "down": ("sign", [0, 10, 15, 11.75]), "east": ("sign", [0, 12, 1.75, 16]), "west": ("sign", [0, 12, 1.75, 16])}, "sign_box")
    # 凸出的铝框（字区缩在里面）
    front = BZ0 - 0.25
    for x0, y0, x1, y1 in ((BX0, 11.5, BX1, BY1), (BX0, BY0, BX1, 8.5), (15.0, 8.5, BX1, 11.5), (BX0, 8.5, 1.0, 11.5), (7.5, 8.5, 8.5, 11.5)):
        f = {d: _sign_front_uv(x0, y0, x1, y1) for d in ("north",)}
        f.update({d: k["frame"] for d in ("up", "down", "east", "west")})
        k.box(x0, y0, front, x1, y1, BZ0, f, "sign_frame")


def _sign_parts():
    for key, (xa, xb) in FIELD_X.items():
        s = S.Surf(128)
        s.rect(0, 0, 52, 24, SMOKE)
        _field(s, 0, 0, key, True)
        e = {"from": [xa, 8.5, BZ0 - 0.05], "to": [xb, 11.5, BZ0],
             "faces": {"north": {"texture": "#field", "uv": [0, 0, 6.5, 3]}},
             "name": "sign_lit", "neoforge_data": {"block_light": 15, "sky_light": 15}}
        Gr.write_part(f"host_sign_{key}_on", [e], _refs({"field": s}))


# ------------------------------------------------------------------ 四轨机几何
def _refs(tex):
    return {n: (v if isinstance(v, str) else S.write(v, Gr.TEX_DIR, f"{Gr.MOD}:item/gear/gen")) for n, v in tex.items()}


def _slab(k, x0, y0, z0, x1, y1, z1, name, top=True, extra=()):
    """一层机身：顶面取台面图，前后面按位置取立面 / 背板图。"""
    f = {"north": ("riser", [16 - x1, 6 - y1, 16 - x0, 6 - y0]), "south": ("rear", [x0, 6 - y1, x1, 6 - y0]),
         "east": k["shell_edge"], "west": k["shell_edge"], **{d: k["shell"] for d in extra}}
    if top:
        f["up"] = _deck_uv(x0, z0, x1, z1)
    k.box(x0, y0, z0, x1, y1, z1, f, name)


def _cheek(k, x0, x1, y0, y1, z0, z1):
    side = ("wood", [z0, 6 - y1, z1, 6 - y0])
    end = ("wood", [x0, 6 - y1, x1, 6 - y0])
    k.box(x0, y0, z0, x1, y1, z1, {"east": side, "west": side, "north": end, "south": end,
                                   "up": ("wood", [0, 8, z1 - z0, 8 + x1 - x0], 90), "down": end}, "cheek")


def four_track():
    """返回 (Kit, 贴图)。"""
    k = K.Kit(128, "parts")
    _desk_parts(k)
    xa, xb = 0.75, 15.25
    # 机身四级 + 手托
    _slab(k, xa, 0.5, 2.25, xb, TOP[0], 15.0, "tier0", extra=("down",))
    _slab(k, xa, TOP[0], 6.0, xb, TOP[1], 15.0, "tier1")
    _slab(k, xa, TOP[1], 10.0, xb, TOP[2], 15.0, "tier2")
    _slab(k, xa, TOP[2], 12.5, xb, TOP[3], 15.0, "tier3")
    k.box(xa, 0.5, 1.5, xb, 1.875, 2.25, {"north": ("riser", [16 - xb, 6 - 1.875, 16 - xa, 5.5]), "up": k["leather"],
                                          "down": k["shell"], "east": k["shell"], "west": k["shell"]}, "wrist_rest")
    # 胡桃木侧板（跟着台阶升高，比台面高一线）
    for x0, x1 in ((0.0, xa), (xb, 16.0)):
        _cheek(k, x0, x1, 0.5, 2.25, 1.5, 15.0)
        _cheek(k, x0, x1, 2.25, 3.25, 6.0, 15.0)
        _cheek(k, x0, x1, 3.25, 4.5, 12.25, 15.0)
    for x in (0.5, 14.0):
        for z in (2.0, 13.25):
            k.box(x, 0, z, x + 1.5, 0.5, z + 1.25, {**_f(k, "rubber_side", SIDES), "down": k["rubber"]}, "foot")
    # 推子：细柄 + 宽帽
    for n, (u, z) in enumerate(zip(STRIP_U + (MASTER_U,), FADER_POS)):
        x = 16 - u
        k.box(x - 0.125, TOP[0], z - 0.125, x + 0.125, TOP[0] + 0.375, z + 0.125, _f(k, "chrome_v", SIDES), "fader_stem")
        k.box(x - 0.5, TOP[0] + 0.375, z - 0.3125, x + 0.5, TOP[0] + 0.875, z + 0.3125,
              {"up": (k[f"cap{n}"][0], k[f"cap{n}"][1], 180), **_f(k, f"cap_side{n}", SIDES)}, "fader")
    # 旋钮
    for u in STRIP_U:
        _knob(k, 16 - u, KNOB_HI, TOP[1], "knob_eq")
        _knob(k, 16 - u, KNOB_LO, TOP[1], "knob_lo")
        _knob(k, 16 - u, KNOB_PAN, TOP[2], "knob_pan")
    # 走带键
    for n, u in enumerate(KEY_U):
        x = 16 - u
        side = "key_red" if n == 4 else "key_side"
        k.box(x - 0.4375, TOP[0], 2.5, x + 0.4375, TOP[0] + 0.625, 4.25,
              {"up": (k[f"key{n}"][0], k[f"key{n}"][1], 180), **_f(k, side, SIDES)}, "transport_key")
    # 卡带仓门：框 + 铰链 + 弹出钮（中间镂空就是窗）
    x0, x1 = 16 - BAY_U[1], 16 - BAY_U[0]
    z0, z1 = BAY_Z
    y0, y1 = TOP[1], TOP[1] + 0.75
    k.box(x0, y0, z0, x1, y1, z0 + 0.625, {"up": (k["door"][0], k["door"][1], 180), **_f(k, "silver", SIDES)}, "cassette_door")
    k.box(x0, y0, z1 - 0.375, x1, y1, z1, _f(k, "silver", ("up",) + SIDES), "cassette_door")
    for a, b in ((x0, x0 + 0.375), (x1 - 0.375, x1)):
        k.box(a, y0, z0 + 0.625, b, y1, z1 - 0.375, _f(k, "silver", ("up", "east", "west")), "cassette_door")
    for a in (x0 + 0.25, x1 - 1.25):
        k.box(a, y0, z1, a + 1.0, y0 + 0.5, z1 + 0.25, _f(k, "chrome_v", ("up", "south", "north", "east", "west")), "hinge")
    # 计数器边框（液晶在台面上）
    x0, x1 = 16 - LCD_U[1], 16 - LCD_U[0]
    z0, z1 = LCD_Z
    k.box(x0, TOP[2], z0, x1, TOP[2] + 0.02, z1, {"up": _deck_uv(x0, z0, x1, z1)}, "counter", glow=True)
    for a, b, c, d in ((x0 - 0.25, z0 - 0.25, x1 + 0.25, z0), (x0 - 0.25, z1, x1 + 0.25, z1 + 0.25), (x0 - 0.25, z0, x0, z1), (x1, z0, x1 + 0.25, z1)):
        k.box(a, TOP[2], b, c, TOP[2] + 0.25, d, _f(k, "bezel", ("up",) + SIDES), "counter_bezel")
    # 电平表遮光檐与两根立柱
    k.box(METER_X[0] - 0.25, 4.375, 12.125, METER_X[1] + 0.25, 4.51, 12.5, _f(k, "bezel", ("up", "down") + SIDES), "meter_hood")
    for x in (METER_X[0] - 0.25, METER_X[1]):
        k.box(x, TOP[2], 12.25, x + 0.25, 4.375, 12.5, _f(k, "bezel", ("north", "east", "west")), "meter_post")
    # 背面插口：SPK（x 0.35）、INST（x 0.65），高 2.5，露在 z 15.2（与 RecordingDeskBlock 一致）
    for x in (5.6, 10.4):
        k.star((x, 2.5), "z", 15.0, 15.2, 0.5, "chrome_nut", "chrome_v", "jack_nut")
        k.box(x - 0.3125, 2.1875, 15.0, x + 0.3125, 2.8125, 15.25, {"south": k["jack_face"], **_f(k, "chrome_v", ("up", "down", "east", "west"))}, "jack")
    k.box(13.125, 1.875, 15.0, 14.375, 2.875, 15.25, {"south": k["socket"], **_f(k, "dark_side", ("up", "down", "east", "west"))}, "power_in")
    k.box(2.125, 1.875, 15.0, 2.875, 2.75, 15.3, {"south": k["rocker"], **_f(k, "dark_side", ("up", "down", "east", "west"))}, "power_switch")
    # 正面耳机口
    k.star((13.25, 1.125), "z", 1.3, 1.5, 0.375, "chrome_nut", "chrome_v", "phones")
    k.box(13.0625, 0.9375, 1.25, 13.4375, 1.3125, 1.3, {"north": k["jack_face"]}, "phones_hole")
    tex = {"deck": _deck(), "riser": _riser(), "rear": _rear(), "wood": _wood()}
    return k, tex


def _reel_elements():
    """卷盘轴（BER 转）：轮毂 + 三根齿条 + 轴芯。写成主机格内坐标，部件以轴心为原点；高度落在仓门框以内。"""
    k = K.Kit(64, "hub")
    white = S.Mat((226, 222, 210), 150, 11, 0, S.p_flat, 0.9)
    k.add("white", 10, 10, lambda s, x, y: s.panel(x, y, x + 10, y + 10, white, 0, 0, 1.4, -1.0))
    x, y, z = REELS[0]
    k.star((x, z), "y", y - 1.0, y - 0.55, 0.3125, "white", "white", "reel")
    for n, ang in enumerate((0, 45, -45)):
        lift = y - 0.62 + 0.014 * n
        k.box(x - 0.625, y - 1.0, z - 0.09375, x + 0.625, lift - 0.05, z + 0.09375, _f(k, "white", ("up",) + SIDES), "reel",
              (ang, "y", (x, y, z)) if ang else None)
    for a, b in ((-0.625, -0.125), (0.125, 0.625)):
        k.box(x - 0.09375, y - 1.0, z + a, x + 0.09375, y - 0.6, z + b, _f(k, "white", ("up",) + SIDES), "reel")
    k.star((x, z), "y", y - 0.55, y - 0.4, 0.125, "chrome_dome", "chrome_v", "reel")
    return k


def _lamp(name, on):
    """一颗指示灯珠：亮的稍大一圈盖住灭的（BER 闪灯时不打架）。"""
    a = K.led_atlas(LAMP_RGB[name], on)
    x, y, z0, z1, g = 16 - LAMP_U[name], TOP[0], 4.625, 5.125, 0.03 if on else 0.0
    from models.luthier import el
    e = el(x - 0.25 - g, y, z0 - g, x + 0.25 + g, y + 0.375 + g, z1 + g, {d: a["lamp"] for d in ("up",) + SIDES}, f"lamp_{name}")
    if on:
        e["neoforge_data"] = {"block_light": 15, "sky_light": 15}
    return [e], _refs({a.key: a.s})


def _meter_segments():
    for key, rgb in (("g", (80, 240, 120)), ("y", (255, 208, 60)), ("r", (255, 70, 56))):
        s = S.Surf(16)
        m = S.Mat(rgb, 214, 11, 0, S.p_flat, 0.7)
        for y in range(16):
            for x in range(16):
                s.px(x, y, m, 1.2 if y < 8 else 0.2, emit=240)
        seg = {"from": [-SEG_W / 8, -1 / 8, -0.02], "to": [0, 0, 0], "faces": {"north": {"texture": "#led", "uv": [0, 0, 16, 16]}},
               "name": "meter_segment", "neoforge_data": {"block_light": 15, "sky_light": 15}}
        Gr.write_part(f"desk_meter_{key}", [seg], _refs({"led": s}))


def _json(rel, data, indent=None):
    path = os.path.join(Gr.ASSETS, rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(data, fh, indent=indent)


def recording_desk():
    """四轨录音台主机：界面面板、部件、方块模型 + blockstate、物品、部件坐标。"""
    D.panel()                                                      # 操作界面（另一步精修，这里原样）
    k, tex = four_track()
    _sign(k)
    tex["sign"] = _sign_tex()
    tex = _refs({**tex, **k.tex})
    tex["particle"] = tex["deck"]
    reel = _reel_elements()
    Gr.write_part("desk_reel", reel.els, _refs(reel.tex), pivot=REELS[0])
    _meter_segments()
    for name in LAMP_U:
        for on in (True, False):
            Gr.write_part(f"host_lamp_{name}_{'on' if on else 'off'}", *_lamp(name, on))
    _sign_parts()
    parts = [({"playing": True}, "part/host_lamp_play_on"), ({"playing": False}, "part/host_lamp_play_off"),
             ({"rec": "recording"}, "part/host_lamp_rec_on"), ({"rec": "off|count_in|uploading"}, "part/host_lamp_rec_off"),
             ({}, "part/host_lamp_amber_off"),
             ({"playing": True}, "part/host_sign_play_on"), ({"rec": "recording"}, "part/host_sign_rec_on")]
    Gr.write_multiblock(DESK_ID, [(0, 0, 0)], k.els, tex, parts=parts, state_cells=4)
    other = [Gr._translate(e, tuple(REELS[1][i] - REELS[0][i] for i in range(3))) for e in reel.els]
    Gr.write_model(f"item/{DESK_ID}", k.els + reel.els + other, {**tex, **_refs(reel.tex)}, Gr.held())   # 物品不走 BER，卷盘轴直接放进去
    _json(os.path.join("riffcraft_parts", DESK_ID + ".json"),
          {"frame": "north-facing block coordinates in 1/16 block; the single cell spans x 0..16",
           "reel_pivots": [[round(v, 4) for v in p] for p in REELS], "meters": METERS}, indent=1)


# ------------------------------------------------------------------ 监听音箱
SX0, SX1, SZ0, SZ1, SH = 5.0, 11.5, 4.0, 12.0, 10.0
SCX = 8.25
FZ, RZ = 4.375, 11.625                       # 面板正面、后板外表面（凸起件落在碰撞箱 z 4–12 以内）
WOOFER = (3.625, 1.9375)                       # (中心 y, 折环中线半径)
TWEETER = (8.25, 1.0)
LED_AT = (6.0, 8.0)                         # 电源灯左下角（高音右边，观众看）
SPK_LED = D.SPK_LED


def _spk_front():
    """前障板（按位置：u = 16 − x，v = 10 − y）。"""
    s = S.Surf(128)
    Y = lambda y: _px(10 - y)
    X = lambda x: _px(16 - x)
    s.rect(0, 0, 128, 128, BAFFLE)
    s.panel(X(11.0), Y(9.75), X(5.5), Y(0.25), BAFFLE, 0, 0.2, 1.6, -1.6)
    cx, cy = X(SCX), Y(WOOFER[0])
    s.disc(cx, cy, 18.5, K.STEEL, -1.0, 0.1)                             # 冲压框
    s.disc(cx, cy, 16, SURROUND, -0.4, -0.6)
    s.disc(cx, cy, 13.5, CONE, -0.2, -1.0, dome=-0.55)                  # 锥盆：往里凹
    for r in (10, 7):
        for i in range(400):
            t = i * math.pi / 200
            s.px(int(cx + r * math.cos(t)), int(cy + r * math.sin(t)), CONE, -0.9 if math.sin(t + 0.8) < 0 else 0.9, -1.0)
    s.shade(cx - 14, cy - 15, cx + 14, cy - 11, 0.5)
    for a in (45, 135, 225, 315):
        _screw(s, cx + 19 * math.cos(math.radians(a)), cy + 19 * math.sin(math.radians(a)))
    cx, cy = X(SCX), Y(TWEETER[0])
    s.disc(cx, cy, 11, SILVER, 0, 0.1)                                  # 波导：铝环 + 往里收的喇叭口
    s.disc(cx, cy, 9, PLATE, 0.6, -0.8, dome=-0.8)
    s.disc(cx, cy, 5, K.HOLE, 0.4, -1.4)
    # 品牌铭牌
    top = Y(6.75)
    s.rect(X(SCX) - 18, top, X(SCX) + 18, top + 7, PLATE, 0, 0.4)
    s.drop(X(SCX) - 18, top, X(SCX) + 18, top + 7, 1, 0.6)
    s.text("TAPEWELL", X(SCX), top + 1, (232, 234, 238), z=0.5, smooth=220, f0=255)
    # 倒相孔
    s.rect(X(10.0), Y(1.25), X(6.5), Y(0.625), K.HOLE, -0.4, -2.0)
    s.shade(X(10.0), Y(1.25), X(6.5), Y(1.25) + 2, 1.5, 120)
    # 电源灯座、型号
    s.disc(X(LED_AT[0] + 0.25), Y(LED_AT[1] + 0.25), 3.4, K.CHROME, -0.4, 0.3)
    s.disc(X(LED_AT[0] + 0.25), Y(LED_AT[1] + 0.25), 2.2, K.HOLE, 0, -0.5)
    return s


def _spk_rear():
    """背面（u = x，v = 10 − y）：皮面 + 功放后板。"""
    s = S.Surf(128)
    Y = lambda y: _px(10 - y)
    s.rect(0, 0, 128, 128, VINYL)
    s.panel(_px(5.75), Y(9.375), _px(10.75), Y(0.625), PLATE, 0, 0.2, 1.6, -1.6)
    for x in (_px(5.75) + 3, _px(10.75) - 3):
        for y in (Y(9.375) + 3, Y(0.625) - 3):
            _screw(s, x, y)
    cx = _px(SCX)
    for n in range(4):
        x = cx - 11 + n * 6
        s.rect(x, Y(5.25), x + 4, Y(5.25) + 3, K.HOLE, 0, -0.8)
        s.rect(x + (2 if n % 2 else 0), Y(5.25), x + (4 if n % 2 else 2), Y(5.25) + 3, K.CHROME, 0.4, 0.2)
    s.text("BI-AMP", cx, Y(9.0) + 1, INK, z=0.1)
    s.rect(_px(6.25), Y(8.0), _px(10.25), Y(5.75), K.HOLE, 0, -1.6)       # 散热槽底
    s.text("LVL", _px(7.0), Y(4.25), INK_DIM, z=0.1)
    s.text("HF", _px(9.5), Y(4.25), INK_DIM, z=0.1)
    for x in (7.0, 9.5):
        for n in range(7):
            t = math.radians(-135 + 45 * n)
            s.set(int(_px(x) + 6 * math.sin(t)), int(Y(3.0) - 6 * math.cos(t)), INK, 130, 11, 0.1)
    s.text("IN", cx, Y(2.125), INK, z=0.1)
    s.text("+", _px(6.375), Y(1.625), (236, 90, 80), z=0.1)
    s.text("-", _px(10.125), Y(1.625), INK, z=0.1)
    return s


def _spk_kit():
    k = K.Kit(128, "parts")
    k.add("vinyl_edge", 8, 40, lambda s, x, y: [s.px(x + a, y + b, VINYL, 1.3 if a in (2, 3) else 0.5) for a in range(8) for b in range(40)])
    k.add("vinyl_top", 32, 32, lambda s, x, y: s.panel(x, y, x + 32, y + 32, VINYL, 0, 0.5, 1.6, -0.8))
    k.add("surround", 16, 5, lambda s, x, y: [s.px(x + a, y + b, SURROUND, (2.2, 1.2, 0, -0.8, -1.6)[b], slope=(0, (b - 2) * 0.35)) for a in range(16) for b in range(5)])
    k.add("guide", 10, 4, lambda s, x, y: [s.px(x + a, y + b, SILVER, (2.0, 0.8, -0.2, -1.2)[b], slope=(0, (b - 1.5) * 0.3)) for a in range(10) for b in range(4)])
    cap = S.Mat((74, 74, 82), 196, 11, 0, S.p_flat, 0.9)

    def dome(s, x, y):
        s.disc(x + 8, y + 8, 12, cap, -0.4, dome=0.9)
        s.disc(x + 5.5, y + 5.5, 1.8, cap, 2.6)
    k.add("cap", 16, 16, dome)
    silk = S.Mat((46, 44, 52), 130, 10, 0, S.p_weave, 0.7)

    def tdome(s, x, y):
        s.disc(x + 5, y + 5, 7.5, silk, 0, dome=0.9)
        s.disc(x + 3.5, y + 3.5, 1.4, silk, 3.0)
    k.add("tdome", 10, 10, tdome)
    k.add("plate", 8, 8, lambda s, x, y: s.panel(x, y, x + 8, y + 8, PLATE, 0, 0.8, 1.6, -0.8))
    k.add("fin", 32, 4, lambda s, x, y: [s.px(x + a, y + b, SILVER, -0.8 - 0.5 * b) for a in range(32) for b in range(4)])
    k.add("fin_top", 32, 4, lambda s, x, y: [s.px(x + a, y + b, SILVER, 0.6 if b else -0.2) for a in range(32) for b in range(4)])
    k.add("red", 8, 8, lambda s, x, y: s.disc(x + 4, y + 4, 6, RED_PL, 0.4, dome=0.5))
    return k


def _ring(k, cy, r, t, z0, z1, tex, name):
    """八边形环：上下左右四条直边 + 四条转 ±45° 的斜边（折环、波导）。"""
    half = round((r + t / 2) * math.tan(math.pi / 8) * 16) / 16
    f = {d: k[tex] for d in ("north",) + ("up", "down", "east", "west")}
    n = 0
    for sign in (1, -1):
        ya, yb = sorted((cy + sign * (r - t / 2), cy + sign * (r + t / 2)))
        for ang in (0, 45, -45):
            dz = 0.012 if ang else 0.0
            k.box(SCX - half, ya, z0 + dz + 0.001 * n, SCX + half, yb, z1, f, name, (ang, "z", (SCX, cy, z0)) if ang else None)
            n += 1
        xa, xb = sorted((SCX + sign * (r - t / 2), SCX + sign * (r + t / 2)))
        k.box(xa, cy - half, z0, xb, cy + half, z1, f, name)


def _speaker():
    k = _spk_kit()
    front, rear = _spk_front(), _spk_rear()

    def fuv(x0, y0, x1, y1):
        return ("front", [16 - x1, 10 - y1, 16 - x0, 10 - y0])

    def ruv(x0, y0, x1, y1):
        return ("rear", [x0, 10 - y1, x1, 10 - y0])
    # 箱体：两只错开的盒子收出四条竖棱的倒角，顶上再收一级
    a, b = SX0 + 0.375, SX1 - 0.375
    k.box(a, 0.25, FZ, b, 9.625, RZ, {"north": fuv(a, 0.25, b, 9.625), "south": ruv(a, 0.25, b, 9.625), "up": k["vinyl_top"], "down": k["vinyl_top"],
                                       "east": k["vinyl_edge"], "west": k["vinyl_edge"]}, "cabinet")
    side = ("wood", [0, 0, RZ - FZ - 0.75, 9.375])
    k.box(SX0, 0.25, FZ + 0.375, SX1, 9.625, RZ - 0.375, {"east": side, "west": side, "up": k["vinyl_top"], "down": k["vinyl_top"],
                                                          "north": k["vinyl_edge"], "south": k["vinyl_edge"]}, "cabinet_side")
    k.box(a + 0.012, 9.625, FZ + 0.375, b - 0.012, SH, RZ - 0.375, {**_f(k, "vinyl_edge", SIDES), "up": k["vinyl_top"]}, "cabinet_top")
    for x in (SX0 + 0.5, SX1 - 1.75):
        for z in (FZ + 0.5, RZ - 1.75):
            k.box(x, 0, z, x + 1.25, 0.25, z + 1.25, {**_f(k, "rubber_side", SIDES), "down": k["rubber"]}, "foot")
    # 低音：橡胶折环 + 防尘帽
    _ring(k, WOOFER[0], WOOFER[1], 0.375, 4.0, FZ, "surround", "surround")
    k.oct((SCX, WOOFER[0]), "z", 4.19, FZ, 0.6875, "cap", "surround", "dust_cap")
    # 高音：铝波导环 + 丝膜球顶
    _ring(k, TWEETER[0], TWEETER[1], 0.25, 4.125, FZ, "guide", "waveguide")
    k.oct((SCX, TWEETER[0]), "z", 4.15, FZ, 0.4375, "tdome", "surround", "tweeter")
    # 倒相孔唇边
    for x0, y0, x1, y1 in ((6.375, 1.25, 10.125, 1.4375), (6.375, 0.4375, 10.125, 0.625), (6.375, 0.625, 6.5, 1.25), (10.0, 0.625, 10.125, 1.25)):
        k.box(x0, y0, 4.1875, x1, y1, FZ, _f(k, "guide", ("north", "up", "down", "east", "west")), "port_lip")
    # 背面：散热片、接线柱、两只电平旋钮
    for n in range(5):
        y = 5.875 + n * 0.4375
        k.box(6.25, y, RZ, 10.25, y + 0.1875, 12.0, {"south": k["fin"], "up": k["fin_top"], "down": k["fin"], "east": k["fin"], "west": k["fin"]}, "heatsink")
    for x in (7.0, 9.5):
        k.star((x, 3.0), "z", RZ, 11.95, 0.4375, "dark_cap", "knurl", "level_knob")
        k.box(x - 0.0625, 3.0, 11.95, x + 0.0625, 3.45, 11.975, {"south": k["ink"]}, "level_pointer")
    for x, tex in ((7.125, "red"), (9.375, "dark_cap")):
        k.star((x, 1.375), "z", RZ, 11.9, 0.3125, tex, "chrome_v", "binding_post")
        k.box(x - 0.15625, 1.21875, 11.9, x + 0.15625, 1.53125, 12.0, {"south": k["chrome_nut"], **_f(k, "chrome_v", ("up", "down", "east", "west"))}, "binding_tip")
    wood = S.Surf(128)
    w, h = _px(RZ - FZ - 0.75), _px(9.375)
    wood.panel(0, 0, w, h, WALNUT, 0, 0, 1.6, -1.6)
    wood.rect(3, 3, w - 3, 4, WALNUT, -1.6, -0.4)                     # 嵌板线
    wood.rect(3, h - 4, w - 3, h - 3, WALNUT, 1.2, -0.2)
    for x in (6, w - 7):
        for y in (8, h - 9):
            _screw(wood, x, y)
    return k, {"front": front, "rear": rear, "wood": wood}


def _spk_led(on):
    from models.luthier import el
    a = K.led_atlas(SPK_LED, on)
    x, y = LED_AT
    g = 0.02 if on else 0.0
    e = el(x - g, y - g, 4.1875 - g, x + 0.5 + g, y + 0.5 + g, FZ, {d: a["lamp"] for d in ("north", "east", "west", "up", "down")}, "speaker_power")
    if on:
        e["neoforge_data"] = {"block_light": 15, "sky_light": 15}
    return [e], _refs({a.key: a.s})


def monitor_speaker():
    """监听音箱（普通方块）：模型、电源灯部件、blockstate、物品。"""
    k, tex = _speaker()
    refs = _refs({**tex, **k.tex})
    refs["particle"] = refs["front"]
    Gr.write_part("speaker_led_paired", *_spk_led(True))
    Gr.write_part("speaker_led_unpaired", *_spk_led(False))
    Gr.write_model(f"block/{SPEAKER_ID}", k.els, refs, Gr.held(0.38, 3.5))
    _json(os.path.join("models", "item", SPEAKER_ID + ".json"), {"parent": f"{Gr.MOD}:block/{SPEAKER_ID}"})
    mp = []
    for f in Gr.FACINGS:
        rot = {"y": Gr.FACING_Y[f]} if Gr.FACING_Y[f] else {}
        mp.append({"when": {"facing": f}, "apply": {"model": f"{Gr.MOD}:block/{SPEAKER_ID}"} | rot})
        for paired, part in ((True, "speaker_led_paired"), (False, "speaker_led_unpaired")):
            mp.append({"when": {"facing": f, "paired": str(paired).lower()}, "apply": {"model": f"{Gr.MOD}:part/{part}"} | rot})
    _json(os.path.join("blockstates", SPEAKER_ID + ".json"), {"multipart": mp}, indent=1)
