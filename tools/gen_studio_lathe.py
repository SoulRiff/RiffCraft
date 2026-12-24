#!/usr/bin/env python3
"""
精修版唱片刻录机 "GROOVEWELL GL-70"（2 宽 × 1 高）：左格 19 英寸电子机架，右格刻纹车床。
尺寸、唱盘 / 漆盘直径、刻纹头行程、部件名、multipart 灯条件沿用 gen_lathe / gen_compact（界面面板仍是 gen_lathe.panel）。
坐标 = 整套坐标（朝北；主格 x 0…16 在观众左手边，格 1 x −16…0），台面板 y 0…1。
贴图 8 像素 / 单位；大面按位置从整张画布上取，小零件走 gearkit 的图集。入口：disc_burner()。
"""
import json
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_compact as C  # noqa: E402
import gen_lathe as L  # noqa: E402
import gen_turntable as T  # noqa: E402
from models import gear as Gr, gearkit as K, surface as S  # noqa: E402
from models.luthier import side_faces  # noqa: E402

DY = C.BURNER_DY
PC = (L.PLATTER_CENTER[0], L.PLATTER_CENTER[1] + DY, L.PLATTER_CENTER[2])     # (-7.5, 1.5, 7)
CX, CZ = PC[0], PC[2]
SIDES = ("north", "south", "east", "west")

# 机架：x 2…15、y 1…14、面板在 z 6.25；正面画布 u = (15 − x)·8，v = (14 − y)·8
RX0, RX1, RTOP = 2.0, 15.0, 14.0
ZF, ZB = 6.25, 14.25
LAMP_X = (10.5, 8.75, 7.0, 5.25)           # 观众从左到右：进度灯 0…3
LAMP_Y = (7.45, 8.55)
VU_X = ((13.75, 9.25), (7.75, 3.25))       # (左沿 x, 右沿 x)
VU_Y = (9.75, 12.375)
BEACON_C = (8.5, 10.25)

# ------------------------------------------------------------------ 材质
BED = S.Mat((100, 112, 108), 138, 10, 0, S.p_hammer, 0.55)            # 铸铁床身：灰绿锤纹漆
BED_EDGE = S.Mat((120, 132, 128), 176, 10, 0, S.p_flat, 0.8)          # 倒角：磨得亮一点
IRON = S.Mat((54, 58, 66), 116, 11, 0, S.p_hammer, 0.45)
CHASSIS = S.Mat((58, 60, 68), 118, 10, 0, S.p_hammer, 0.35)
SILVER = S.Mat((162, 165, 173), 182, 255, 0, S.p_brush_h, 0.65)       # 拉丝铝面板
BLACK_ANOD = S.Mat((32, 32, 39), 164, 22, 0, S.p_brush_h, 0.3)        # 黑色阳极氧化
BLUE_ANOD = S.Mat((42, 56, 80), 172, 34, 0, S.p_brush_h, 0.35)        # 深蓝阳极氧化
WALNUT = S.Mat((106, 66, 40), 168, 10, 8, S.p_rosewood, 0.55)         # 胡桃木皮
FELT = S.Mat((40, 37, 44), 22, 8, 48, S.p_weave, 0.45)
LACQUER = S.Mat((17, 16, 22), 246, 16, 0, S.p_flat, 0.9)
VU_FACE = S.Mat((236, 214, 154), 190, 10, 0, S.p_flat, 0.7)
RED_GEM = S.Mat((196, 34, 48), 246, 18)
SAPPHIRE = S.Mat((170, 40, 60), 250, 20)
INK = (232, 230, 220)
INK_DARK = (30, 28, 32)
AMBER = (240, 190, 90)


def _uv(key, x0, y0, x1, y1):
    """画布（128 像素、8 像素/单位）上的像素矩形 → 面贴图。"""
    return key, [x0 / 8, y0 / 8, x1 / 8, y1 / 8]


def _fr(x0, y0, x1, y1):
    """机架正面（north）按位置取正面画布。"""
    return _uv("front", (RX1 - x1) * 8, (RTOP - y1) * 8, (RX1 - x0) * 8, (RTOP - y0) * 8)


def _top(key, x0, z0, x1, z1, xr, zr):
    """顶面按位置取画布，转 180° 让字从正面读：u = (xr − x)·8，v = (zr − z)·8。"""
    t = _uv(key, (xr - x1) * 8, (zr - z1) * 8, (xr - x0) * 8, (zr - z0) * 8)
    return t[0], t[1], 180


def _screw(s, u, v, mat=None):
    s.disc(u, v, 2.2, mat or K.CHROME, 0.6, 0.5, dome=0.5)
    s.rect(u - 2, v, u + 2, v + 1, K.HOLE, 0.5, 0.1)


# ------------------------------------------------------------------ 零件图集
def _kit():
    k = K.Kit(256)
    k.jack_face()
    k.alu_knob()
    A = k
    A.add("bed_side", 16, 8, lambda s, x, y: s.panel(x, y, x + 16, y + 8, BED, 0, -0.4))
    A.add("bed_edge", 16, 4, lambda s, x, y: s.rect(x, y, x + 16, y + 4, BED_EDGE, 0.8))
    A.add("iron", 16, 16, lambda s, x, y: s.panel(x, y, x + 16, y + 16, IRON, 0, 0.3))
    A.add("chassis", 16, 16, lambda s, x, y: s.rect(x, y, x + 16, y + 16, CHASSIS, 0.2))
    A.add("post", 6, 104, lambda s, x, y: (s.panel(x, y, x + 6, y + 104, BLACK_ANOD, 0, 1.0),
                                           [_screw(s, x + 3, y + v) for v in range(5, 104, 19)],
                                           [s.rect(x + 2, y + v, x + 4, y + v + 4, K.HOLE) for v in range(13, 98, 19)]))
    A.add("silver_edge", 16, 4, lambda s, x, y: [s.px(x + a, y + b, SILVER, 1.6 if b == 0 else -0.8) for a in range(16) for b in range(4)])
    A.add("black_edge", 16, 4, lambda s, x, y: [s.px(x + a, y + b, BLACK_ANOD, 1.8 if b == 0 else 0) for a in range(16) for b in range(4)])
    # 丝杠：斜螺纹；导杆：一条圆柱高光
    A.add("thread", 112, 4, lambda s, x, y: [s.px(x + a, y + b, K.CHROME, (2.0, 1.0, -0.8, -2.4)[(a + b) % 4], (0.5, 0.2, -0.2, -0.5)[(a + b) % 4], plain=True)
                                             for a in range(112) for b in range(4)])
    A.add("rod", 112, 4, lambda s, x, y: [s.px(x + a, y + b, K.CHROME, (0.6, 2.6, -0.2, -1.8)[b], slope=(0, (b - 1.5) * 0.25)) for a in range(112) for b in range(4)])
    A.add("fin", 18, 18, lambda s, x, y: s.panel(x, y, x + 18, y + 18, K.ALU, 0, 1.2, 1.8, -1.4))
    A.add("fin_edge", 18, 3, lambda s, x, y: [s.px(x + a, y + b, K.ALU, (2.8, 0.6, -2.2)[b]) for a in range(18) for b in range(3)])
    A.add("hose", 8, 8, lambda s, x, y: s.rect(x, y, x + 8, y + 8, K.RIBBED, 1.0))
    A.add("cable", 8, 8, lambda s, x, y: s.rect(x, y, x + 8, y + 8, K.RUBBER, -0.6))
    A.add("cable_red", 8, 8, lambda s, x, y: s.rect(x, y, x + 8, y + 8, S.Mat((150, 36, 36), 110, 9), 0))
    A.add("gem", 8, 8, lambda s, x, y: (s.rect(x, y, x + 8, y + 8, RED_GEM, -0.4), s.rect(x + 1, y + 1, x + 3, y + 3, RED_GEM, 2.6)))
    A.add("sapphire", 4, 4, lambda s, x, y: (s.rect(x, y, x + 4, y + 4, SAPPHIRE, 0), s.px(x + 1, y + 1, SAPPHIRE, 2.8)))
    A.add("hot", 4, 4, lambda s, x, y: s.rect(x, y, x + 4, y + 4, S.Mat((255, 150, 80), 200, 10), 1.0, emit=200))
    A.add("glass_dark", 8, 16, lambda s, x, y: (s.rect(x, y, x + 8, y + 16, K.GLASS, 0),
                                                s.rect(x + 1, y, x + 3, y + 16, K.GLASS, 2.6),
                                                [s.px(x + a, y + b, S.Mat((34, 30, 36), 90, 8), (a * 3 + b) % 3 - 1) for a in range(3, 8) for b in range(9, 16)]))

    def dial(s, x, y):                                                  # 真空表：白表盘、刻度、红针
        s.disc(x + 7, y + 7, 7.4, K.CHROME, 1.0, 0.6, dome=0.4)
        s.disc(x + 7, y + 7, 5.6, S.Mat((236, 232, 220), 236, 11), 0, 0.2)
        for n in range(7):
            t = math.radians(-120 + 40 * n)
            s.set(int(x + 7 + 4.6 * math.sin(t)), int(y + 7 - 4.6 * math.cos(t)), (190, 40, 36) if n > 4 else INK_DARK)
        for n in range(5):
            s.set(x + 7 + int(n * 0.7), y + 7 - n, (200, 36, 30))
        s.rect(x + 6, y + 6, x + 8, y + 8, K.STEEL, -2)
    A.add("dial", 14, 14, dial)

    def brass_weight(s, x, y):
        s.disc(x + 7, y + 7, 9, K.BRASS_CAP, 0.4, dome=0.5)
        s.disc(x + 7, y + 7, 4, K.BRASS_CAP, -1.0, -0.3)
        s.disc(x + 7, y + 7, 2, K.CHROME, 1.4, dome=0.6)
    A.add("weight", 14, 14, brass_weight)

    def badge(s, x, y):
        s.panel(x, y, x + 14, y + 7, K.BRASS_CAP, 0, 0.6, 1.0, -1.0)
        s.text("GW", x + 7, y + 1, (40, 22, 14), z=0.1)
    A.add("badge", 14, 7, badge)
    return k


# ------------------------------------------------------------------ 机架画布
def _meter(s, u0, v0, w, h, live):
    """电平表：米黄表面（常亮一点暖光，工作时更亮）、黑刻度、红区、指针、玻璃反光。"""
    emit = 125 if live else 55
    for y in range(v0, v0 + h):
        for x in range(u0, u0 + w):
            d = math.hypot((x + 0.5 - u0 - w / 2) / (w * 0.62), (y + 0.5 - v0 - h) / (h * 1.15))   # 底部灯泡照上来
            s.px(x, y, VU_FACE, 0.9 if d < 0.5 else 0.2 if d < 0.8 else -0.7 if d < 1.05 else -1.4, 0,
                 emit=max(12, int(emit * (1.25 - 0.7 * d))))
    cx, cy, r = u0 + w / 2, v0 + h + 3, h * 0.92
    for i in range(-48, 49, 2):
        t = math.radians(i)
        red = i > 18
        x, y = int(cx + r * math.sin(t)), int(cy - r * math.cos(t))
        s.set(x, y, (188, 40, 30) if red else (52, 40, 30), 190, 10, 0.05, 255 if not live else 225)
        if i % 12 == 0:
            for n in (1.5, 3):
                s.set(int(cx + (r + n) * math.sin(t)), int(cy - (r + n) * math.cos(t)), (188, 40, 30) if red else (52, 40, 30), 190, 10, 0.05)
    s.text("VU", u0 + w - 8, v0 + h - 7, (90, 64, 40), z=0.05, smooth=190, emit=255)
    t = math.radians(14 if live else -40)
    for n in range(2, int(r) + 3):
        x, y = int(math.floor(cx + n * math.sin(t))), int(math.floor(cy - n * math.cos(t)))
        if v0 <= y < v0 + h and u0 <= x < u0 + w:
            s.set(x, y, (26, 16, 14), 170, 10, 0.3)
    s.rect(int(cx) - 4, v0 + h - 3, int(cx) + 4, v0 + h, K.BLACK_PLASTIC, 0.4, 0.4)
    for n in range(9):                                                  # 玻璃斜反光
        x, y = u0 + 3 + n, v0 + 9 - n
        if y >= v0:
            i = y * s.w + x
            s.rgb[i] = S.mix(s.rgb[i], (255, 255, 250), 0.45)


def _vu_rects():
    return [(int((RX1 - a) * 8), int((RTOP - VU_Y[1]) * 8), int((a - b) * 8), int((VU_Y[1] - VU_Y[0]) * 8)) for a, b in VU_X]


def _front():
    s = S.Surf(128, ppu=8)
    s.rect(0, 0, 128, 128, K.BLACK_PLASTIC, -2.0, -1.0)
    # U4 电平表单元：拉丝铝
    s.panel(6, 2, 98, 39, SILVER, 0, 0.3)
    s.panel(14, 2, 92, 11, K.BLACK_PLASTIC, 0.3, -0.6)                   # 黑底铭牌
    s.text("GROOVEWELL", 42, 4, INK, z=0.4)
    s.text("GL-70", 77, 4, AMBER, z=0.4)
    for u, v, w, h in _vu_rects():
        s.panel(u - 2, v - 2, u + w + 2, v + h + 2, K.BLACK_PLASTIC, 0.6, 0.4)
        s.drop(u - 2, v - 2, u + w + 2, v + h + 2, 1, 1.0)
        _meter(s, u, v, w, h, False)
    for u in (52,):
        for v in (15, 30):
            _screw(s, u, v)
    # U3 进度单元：黑色阳极
    s.panel(6, 40, 98, 57, BLACK_ANOD, 0, 0.2)
    s.text("CUT", 20, 46, AMBER, z=0.1)
    for u in range(29, 88):                                             # 进度轨：一条刻线串起四颗灯
        s.set(u, 48, (150, 146, 140), 150, 11, 0.1)
    s.rect(88, 45, 90, 52, K.CHROME, 0.6, 0.3)
    # U2 控制单元：深蓝阳极
    s.panel(6, 58, 98, 79, BLUE_ANOD, 0, 0.2)
    for cx in (13.0, 11.0, 9.0):                                        # 旋钮刻度圈 + 影子
        u, v = int((RX1 - cx) * 8), int((RTOP - 5.5) * 8)
        s.shade(u - 5, v - 3, u + 5, v + 7, 1.3, 180)
        for n in range(9):
            t = math.radians(-135 + 33.75 * n)
            s.set(int(math.floor(u + 8 * math.sin(t))), int(math.floor(v - 8 * math.cos(t))), INK, 150, 11, 0.1)
    for cx in (7.25, 6.0):
        u = int((RX1 - cx) * 8)
        s.disc(u, 68, 3.6, K.CHROME, 0.4, 0.6, edge=(1, -1.0))
        s.text("I", u, 59, INK, z=0.1)
        s.text("O", u, 73, INK, z=0.1)
    for u, v in ((82, 64), (91, 64), (82, 73), (91, 73)):              # 跳线插孔
        s.disc(u, v, 3.6, K.CHROME, 0.6, 0.6, dome=0.4)
        s.disc(u, v, 1.8, K.HOLE, 0, -0.6)
    # U1 刻纹功放：黑面板 + 散热槽
    s.panel(6, 80, 98, 103, BLACK_ANOD, 0, 0.5)
    s.text("CUTTER AMP", 43, 83, INK, z=0.1)
    for n in range(5):
        v = 91 + n * 2
        s.rect(18, v, 68, v + 1, K.HOLE, 0, -0.9)
        s.rect(18, v + 1, 68, v + 2, BLACK_ANOD, 2.2, 0.1)
    s.panel(75, 84, 89, 99, K.BLACK_PLASTIC, 0.4, -0.6)
    s.disc(72, 85, 1.6, RED_GEM, -1.0, 0.5)
    for v0 in (2, 40, 58, 80):                                          # 机架螺丝孔耳
        _screw(s, 10, v0 + 4)
        _screw(s, 94, v0 + 4)
    return s


def _vu_live():
    s = S.Surf(128, ppu=8)
    for u, v, w, h in _vu_rects():
        _meter(s, u, v, w, h, True)
    return s


def _rear():
    """机架背面：u = (x − 2)·8（从背后看的左手边 = x 小）。风扇、电源座、卡侬座、铭牌。"""
    s = S.Surf(128, ppu=8)
    s.panel(0, 0, 104, 104, CHASSIS, 0, 0.2)
    s.disc(30, 30, 22, K.BLACK_PLASTIC, -1.4, -0.6, edge=(2, 1.4))      # 风扇：黑洞 + 扇叶 + 镀铬护网
    for a in range(5):
        for n in range(5, 19):
            t = a * 1.2566 + n * 0.07
            s.disc(30 + n * math.cos(t), 30 + n * math.sin(t), 2.2 + n * 0.06, K.BLACK_PLASTIC, 0.6, -0.4)
    for r in (8, 13, 18):
        for n in range(int(r * 9)):
            t = n / (r * 9) * 2 * math.pi
            s.px(int(30 + r * math.cos(t)), int(30 + r * math.sin(t)), K.CHROME, 0.4, 0.5, plain=True)
    for n in range(-20, 21):
        s.px(30 + n, 30, K.CHROME, 0.2, 0.6, plain=True)
        s.px(30, 30 + n, K.CHROME, 0.2, 0.6, plain=True)
    s.disc(30, 30, 4, K.CHROME, 0.4, 0.8, dome=0.6)
    for u, v in ((9, 9), (51, 9), (9, 51), (51, 51)):
        _screw(s, u, v)
    for n in range(8):                                                  # 右上散热缝
        s.rect(62, 10 + n * 5, 96, 12 + n * 5, K.HOLE, 0, -1.0)
        s.rect(62, 12 + n * 5, 96, 13 + n * 5, CHASSIS, 2.0, 0.2)
    s.panel(10, 60, 94, 98, BLACK_ANOD, 0.3, 0)
    s.text("LINE IN", 36, 63, INK, z=0.4)
    s.text("MAINS", 77, 63, INK, z=0.4)
    for u in (22, 36, 50):                                              # 卡侬座
        s.disc(u, 79, 6, K.CHROME, 0.4, 0.6, dome=0.3)
        s.disc(u, 79, 4, K.HOLE, 0, 0)
        for a, b in ((-2, -1), (1, -1), (-1, 2)):
            s.rect(u + a, 79 + b, u + a + 1, 80 + b, K.BRASS, 1.4, 0.3)
    s.panel(69, 72, 85, 87, K.BLACK_PLASTIC, 0.6, 0.2)                  # 电源座
    for a, b in ((73, 76), (80, 76), (76, 81)):
        s.rect(a, b, a + 2, b + 3, K.BRASS, 1.0, 0)
    s.text("GL-70", 36, 90, AMBER, z=0.4)
    for u, v in ((13, 63), (90, 63), (13, 94), (90, 94)):
        _screw(s, u, v)
    return s


def _rside():
    """机架侧板：百叶 + 螺丝（60 × 104 像素）。"""
    s = S.Surf(128, ppu=8)
    s.panel(0, 0, 64, 104, CHASSIS, 0, 0.3)
    for n in range(9):
        v = 16 + n * 6
        s.rect(12, v, 48, v + 2, K.HOLE, 0, -1.0)
        s.rect(12, v + 2, 48, v + 3, CHASSIS, 2.4, 0.4)
        s.rect(12, v - 1, 48, v, CHASSIS, -1.2, -0.2)
    s.panel(14, 76, 46, 92, BLACK_ANOD, 0.3, 0.4)                       # 嵌入式提手
    s.rect(18, 81, 42, 87, K.HOLE, 0, -1.0)
    s.rect(18, 81, 42, 83, K.CHROME, 0, 0.4)
    for u in (4, 56):
        for v in (4, 34, 68, 99):
            _screw(s, u, v)
    return s


def _rtop():
    """机架顶盖（13 × 8.5 单位）。"""
    s = S.Surf(128, ppu=8)
    s.panel(0, 0, 104, 68, BLACK_ANOD, 0, 0.6)
    for side in (8, 68):
        for n in range(7):
            v = 14 + n * 6
            s.rect(side, v, side + 28, v + 2, K.HOLE, 0, -1.0)
            s.rect(side, v + 2, side + 28, v + 3, BLACK_ANOD, 2.6, 0.2)
    for u, v in ((4, 4), (99, 4), (4, 63), (99, 63)):
        _screw(s, u, v)
    return s


# ------------------------------------------------------------------ 台面、床身画布
def _deck_top(main):
    s = S.Surf(128, ppu=8)
    s.panel(0, 0, 128, 120, IRON, 0, -0.4)
    if main:                                                            # 机架前面的毛毡垫 + 备用工具
        s.rect(8, 74, 120, 114, FELT, 0, -0.3)
        s.drop(8, 74, 120, 114, 1, -0.8)
        # 唱针盒：胡桃木盒里三根备用针
        s.panel(14, 84, 46, 106, WALNUT, 1.0, 0.6)
        s.rect(17, 87, 43, 103, FELT, 1.0, 0.4)
        for u in (21, 29, 37):
            s.rect(u, 90, u + 2, 99, K.BRASS, 1.4, 1.0)
            s.rect(u, 99, u + 2, 101, SAPPHIRE, 0.6, 1.0)
        # 刻片记录单 + 铅笔
        paper = S.Mat((230, 224, 206), 40, 8, 40, S.p_flat, 0.7)
        s.panel(58, 80, 96, 110, paper, 0.6, 0.2, 0.6, -1.2)
        s.text("SIDE A", 77, 83, INK_DARK, z=0.7)
        for v in (92, 96, 100, 104):
            s.rect(62, v, 92 - (v % 8), v + 1, paper, -2.4, 0.6)
        s.rect(101, 82, 104, 104, S.Mat((226, 170, 40), 150, 10), 0, 1.2)
        s.rect(101, 104, 104, 108, K.STEEL, -1, 1.0)
    for u, v in ((5, 5), (122, 5), (5, 114), (122, 114)):
        _screw(s, u, v)
    return s


def _deck_front(main):
    """台面板前沿（16 × 1 单位）：胡桃木皮，右格嵌黄铜铭牌。"""
    s = S.Surf(128, ppu=8)
    s.rect(0, 0, 128, 8, WALNUT, 0.2)
    s.rect(0, 0, 128, 1, WALNUT, 2.2, 0.4)
    s.rect(0, 7, 128, 8, WALNUT, -2.0, -0.4)
    if not main:
        s.panel(24, 0, 104, 8, K.BRASS_CAP, 0.5, 0.6)
        s.text("GROOVEWELL", 64, 2, (40, 24, 16), z=0.3)
    return s


def _bed_top():
    """床身顶面（15.5 × 12.5 单位）：u = (−0.25 − x)·8，v = (13.25 − z)·8。倒角一圈 + 角上螺丝 + 刻字。"""
    s = S.Surf(128, ppu=8)
    s.panel(0, 0, 124, 100, BED, 0, 0.2, 2.0, -1.8)
    u, v = int((-0.25 - CX) * 8), int((13.25 - CZ) * 8)
    s.disc(u, v, 55, BED, -1.6, -0.6, edge=(2, 0.8))                    # 唱盘下面的沉台
    for a, b in ((6, 6), (117, 6), (6, 93), (117, 93)):
        _screw(s, a, b, K.STEEL)
    return s


# ------------------------------------------------------------------ 静态几何
def _box(k, x0, y0, z0, x1, y1, z1, faces, name, rot=None):
    return k.box(x0, y0, z0, x1, y1, z1, faces, name, rot)


def _all(t, faces=("north", "south", "east", "west", "up", "down")):
    return {f: t for f in faces}


def _rack(k):
    five = SIDES + ("up",)
    edge = side_faces(k["black_edge"], ("east", "west", "up", "down"))
    _box(k, RX0 + 0.25, 1.0, 6.75, RX1 - 0.25, RTOP - 0.25, ZB,
         {"north": k["hole"], "south": _uv("rear", 2, 2, 102, 102), "east": _uv("rside", 2, 2, 62, 102),
          "west": _uv("rside", 2, 2, 62, 102)}, "chassis")
    for x0 in (RX0, RX1 - 0.75):                                        # 两根机架立柱
        _box(k, x0, 1.0, 6.0, x0 + 0.75, RTOP - 0.25, 6.75, {"north": k["post"], **side_faces(k["black_edge"], ("east", "west", "up"))}, "post")
    for name, y0, y1, e in (("unit_vu", 9.125, 13.75, "silver_edge"), ("unit_lamps", 6.875, 9.0, "black_edge"),
                            ("unit_ctl", 4.125, 6.75, "black_edge"), ("unit_amp", 1.125, 4.0, "black_edge")):
        _box(k, 2.75, y0, ZF, 14.25, y1, 6.75, {"north": _fr(2.75, y0, 14.25, y1), **side_faces(k[e], ("up", "down"))}, name)
    _box(k, RX0, RTOP - 0.25, 6.0, RX1, RTOP, ZB + 0.25,
         {"up": ("rtop", [0, 0, 13, 8.5], 180), **side_faces(k["black_edge"], SIDES + ("down",))}, "rack_top")
    # 电平表上下的压框
    for a, b in VU_X:
        for y0 in (VU_Y[0] - 0.375, VU_Y[1]):
            _box(k, b - 0.25, y0, 5.875, a + 0.25, y0 + 0.375, ZF, {"north": k["chrome_v"], **side_faces(k["chrome_flat"])}, "vu_lip")
    # 提手：两脚 + 一根镀铬把
    for y0, y1 in ((9.75, 13.0), (1.625, 3.5)):
        for x in (3.25, 13.75):
            _box(k, x - 0.19, y0, 5.25, x + 0.19, y1, 5.6, {"north": k["chrome_v"], "south": k["chrome_flat"], **side_faces(k["chrome_flat"])}, "handle")
            for y in (y0, y1 - 0.375):
                _box(k, x - 0.14, y + 0.012, 5.6, x + 0.14, y + 0.36, ZF, side_faces(k["chrome_nut"]), "handle_leg")
    # 进度灯座
    for cx in LAMP_X:
        _box(k, cx - 0.75, LAMP_Y[0] - 0.2, 6.0, cx + 0.75, LAMP_Y[1] + 0.2, ZF, {"north": k["chrome_dome"], **side_faces(k["chrome_flat"])}, "bezel")
    # 三只铝旋钮
    for n, cx in enumerate((13.0, 11.0, 9.0)):
        k.star((cx, 5.5), "z", 5.4, ZF, 0.55, "alu_cap", "alu_side", "knob_part", first="knob")
        ang = (22.5, -22.5, 0)[n]
        _box(k, cx - 0.07, 5.5, 5.37, cx + 0.07, 6.08, 5.45, _all(k["ink_dark"], ("north", "up", "east", "west")), "pointer",
             (ang, "z", (cx, 5.5, 5.4)) if ang else None)
    # 两只拨动开关
    for cx, ang in ((7.25, 22.5), (6.0, -22.5)):
        _box(k, cx - 0.16, 5.34, 5.35, cx + 0.16, 5.66, ZF, _all(k["chrome_v"], ("north", "east", "west", "up", "down")), "toggle", (ang, "x", (cx, 5.5, ZF)))
    # 电源翘板开关
    _box(k, 4.25, 2.0, 5.9, 5.25, 3.25, ZF, {"north": k["dark_top"], **side_faces(k["dark_side"])}, "rocker", (22.5, "x", (4.75, 2.6, ZF)))
    # 跳线：左上插孔 → 右下插孔的一根红线
    (xa, ya), (xb, yb) = [(RX1 - u / 8, RTOP - v / 8) for u, v in ((82, 64), (91, 73))]
    for x, y in ((xa, ya), (xb, yb)):
        _box(k, x - 0.22, y - 0.22, 5.6, x + 0.22, y + 0.22, ZF, _all(k["chrome_v"], ("north", "east", "west", "up", "down")), "plug")
    mid = (ya + yb) / 2
    for x0, y0, x1, y1, d in ((xa - 0.11, mid - 0.11, xa + 0.11, ya, 0), (xb + 0.11, mid - 0.11, xa - 0.11, mid + 0.11, 0.013),
                              (xb - 0.11, yb, xb + 0.11, mid + 0.11, 0)):
        _box(k, x0, y0, 5.35 + d, x1, y1, 5.6 - d, _all(k["cable_red"]), "patch_cable")
    # 背面：护网凸圈、电缆插头和下垂的线
    for x0, x1, y0, y1 in ((3.0, 8.5, 12.75, 13.0), (3.0, 8.5, 7.5, 7.75), (3.0, 3.25, 7.75, 12.75), (8.25, 8.5, 7.75, 12.75)):
        _box(k, x0, y0, ZB, x1, y1, ZB + 0.2, _all(k["chrome_flat"], ("south", "east", "west", "up", "down")), "rear_guard")
    for u, col in ((22, "cable"), (50, "cable_red"), (77, "cable")):
        x, y = RX0 + u / 8, RTOP - 79 / 8
        _box(k, x - 0.45, y - 0.45, ZB, x + 0.45, y + 0.45, ZB + 0.55, _all(k["dark_top"], ("south", "east", "west", "up", "down")), "rear_plug")
        _box(k, x - 0.19, 1.0, ZB + 0.55, x + 0.19, y + 0.19, ZB + 0.95, _all(k[col], ("north", "south", "east", "west", "up")), "rear_cable")
    # 刻录灯的镀铬座
    k.oct(BEACON_C, "y", RTOP, RTOP + 0.5, 1.45, "chrome_dome", "chrome_v", "beacon_base")


def _lathe(k):
    x = CX
    # 床身：下层厚铸件 + 上层倒角
    _box(k, -15.75, 1.0, 0.75, -0.25, 1.375, 13.25, side_faces(k["bed_side"], SIDES) | {"up": k["bed_edge"]}, "bed")
    _box(k, -15.5, 1.375, 1.0, -0.5, 1.5, 13.0, side_faces(k["bed_edge"], SIDES) | {"up": _top("bed_top", -15.5, 1.0, -0.5, 13.0, -0.25, 13.25)}, "bed_top")
    # 后面的丝杠座
    _box(k, -15.5, 1.0, 13.375, -0.25, 1.75, 15.5, side_faces(k["iron"], SIDES + ("up",)), "rail")
    for x0, x1 in ((-15.5, -14.625), (-0.875, -0.25)):
        _box(k, x0, 1.75, 13.5, x1, 3.875, 15.4, side_faces(k["iron"], SIDES + ("up",)), "rail_end")
    _box(k, -14.625, 2.125, 13.625, -0.875, 2.625, 14.125, _all(k["thread"], ("north", "south", "up", "down")), "lead_screw")
    _box(k, -14.625, 3.0, 14.625, -0.875, 3.5, 15.125, _all(k["rod"], ("north", "south", "up", "down")), "guide_rod")
    # 丝杠手轮（右端）+ 手柄
    k.oct((2.5, 13.875), "x", -15.875, -15.5, 1.3, "chrome_dome", "chrome_v", "handwheel")
    _box(k, -15.98, 2.2, 13.575, -15.875, 2.8, 14.175, _all(k["dark_top"], ("west", "north", "south", "up", "down")), "wheel_hub")
    _box(k, -15.99, 3.1, 13.65, -15.875, 3.55, 14.1, _all(k["brass_top"], ("west", "north", "south", "up", "down")), "wheel_grip")
    # 左前角：真空表
    k.star((-1.6, 2.1), "y", 1.5, 2.2, 0.78, "dial", "chrome_v", "gauge", first="gauge")
    # 右前角：控制盒 + 深度旋钮 + 红蓝两键
    _box(k, -15.25, 1.5, 1.25, -13.25, 2.25, 3.5, {"up": k["iron"], **side_faces(k["iron"], SIDES)}, "pod")
    k.star((-14.25, 2.75), "y", 2.25, 2.95, 0.48, "alu_cap", "alu_side", "knob_part")
    _box(k, -14.32, 2.95, 2.75, -14.18, 2.98, 3.2, _all(k["ink_dark"], ("up",)), "pointer")
    _box(k, -15.0, 2.25, 1.5, -14.4, 2.5, 2.0, side_faces(k["gem"], SIDES + ("up",)), "button")
    _box(k, -14.1, 2.25, 1.5, -13.5, 2.5, 2.0, side_faces(k["chrome_nut"], SIDES + ("up",)), "button")
    # 右后角：吸屑瓶（深色玻璃 + 镀铬盖）+ 管子接到丝杠座
    k.star((-14.3, 11.6), "y", 1.5, 4.0, 0.88, "chrome_flat", "glass_dark", "chip_jar")
    k.star((-14.3, 11.6), "y", 4.0, 4.45, 0.62, "chrome_dome", "chrome_v", "jar_lid")
    _box(k, -14.5, 4.45, 11.4, -14.1, 5.0, 11.8, _all(k["hose"], ("north", "south", "east", "west", "up")), "jar_hose")
    _box(k, -14.5, 5.0, 11.4, -14.1, 5.4, 14.6, _all(k["hose"]), "jar_hose")
    _box(k, -14.5, 3.875, 14.2, -14.1, 5.0, 14.6, _all(k["hose"], SIDES), "jar_hose")
    # 左后角：黄铜唱片压盘
    k.star((-1.6, 12.0), "y", 1.5, 2.3, 0.72, "weight", "brass_side", "weight")


def set_elements(k):
    els0 = len(k.els)
    for x0, main in ((0.0, True), (-16.0, False)):
        x1 = x0 + 16
        key = "deck0" if main else "deck1"
        faces = {"up": _top(key, x0, 0.5, x1, 15.5, x1, 15.5), "north": ("edge0" if main else "edge1", [0, 0, 16, 1]),
                 "south": ("edge0", [0, 0, 16, 1]), "down": k["iron"]}
        faces["east" if main else "west"] = ("edge0", [0, 0, 15, 1])
        _box(k, x0, 0.0, 0.5, x1, 1.0, 15.5, faces, "deck")
    _rack(k)
    _lathe(k)
    return k.els[els0:]


# ------------------------------------------------------------------ 唱盘、漆盘、反光层
def _platter_top():
    """唱盘顶面（13 单位 = 104 像素）：真空吸盘（三圈孔 + 槽）+ 镀铬外圈。"""
    s = S.Surf(128, ppu=8)
    c = 52
    d = L.PLATTER_D
    alu = S.Mat((112, 116, 124), 188, 255, 0, S.p_flat, 0.75)
    for y in range(104):
        for x in range(104):
            if not T._inside(d, x // 4, y // 4):
                continue
            dx, dy = x + 0.5 - c, y + 0.5 - c
            r = math.hypot(dx, dy) or 1
            if r > 47:
                s.px(x, y, K.CHROME, 2.0 if r < 49 else 0.4, 0.3, slope=(dx / r * 0.35, dy / r * 0.35))
            elif r > 45.5:
                s.px(x, y, K.HOLE, 0, -0.8)
            else:
                s.px(x, y, alu, 0.5 if int(r) % 4 == 0 else 0, 0)
    for r, n in ((42, 40), (32, 30), (22, 20), (12, 10)):               # 吸气孔
        for i in range(n):
            t = 2 * math.pi * i / n
            x, y = int(c + r * math.cos(t)), int(c + r * math.sin(t))
            s.rect(x - 1, y - 1, x + 1, y + 1, K.HOLE, 0, -1.0)
            s.px(x, y + 1, K.CHROME, 1.0, 0)
    return s


def _platter_side():
    """唱盘侧面：镀铬 + 频闪点。"""
    s = S.Surf(128, ppu=8)
    for x in range(128):
        for y, t in enumerate((2.6, 1.0, 0.2, -0.4, -1.0, 1.4, -0.8, -2.2)):
            s.px(x, y, K.CHROME, t)
        if x % 4 < 2:
            s.rect(x, 3, x + 1, 5, K.HOLE, 0.5, -0.4)
    return s


def _disc_top():
    """漆盘顶面（11.5 单位 = 92 像素）：镜面黑漆；外圈是刻好的沟槽带（一圈亮一圈暗 + 径向坡度，光影下有丝光）。"""
    s = S.Surf(128, ppu=8)
    c, d = 46, L.DISC_D
    groove = S.Mat((30, 29, 40), 206, 20, 0, S.p_flat, 1.3)
    for y in range(92):
        for x in range(92):
            if not T._inside(d, x // 4, y // 4):
                continue
            dx, dy = x + 0.5 - c, y + 0.5 - c
            r = math.hypot(dx, dy) or 1
            a = math.degrees(math.atan2(dy, dx))
            sheen = max(0.0, 1 - abs((a + 130 + 90) % 180 - 90) / 34)          # 对角两片反光
            if 30 <= r < 43 and int(r) not in (36, 37):
                k = int(r) % 2
                s.px(x, y, groove, (1.0 if k else -0.8) + sheen * 3.2, 0.1 * k, slope=((dx / r) * (0.45 if k else -0.45), (dy / r) * (0.45 if k else -0.45)))
            else:
                s.px(x, y, LACQUER, sheen * 2.4 + (0.6 if 43 <= r < 44 else 0), 0)
    for y in range(92):                                                 # 铝芯外露的一圈
        for x in range(92):
            if T._inside(d, x // 4, y // 4) and any(not (0 <= x + a < 92 and 0 <= y + b < 92 and T._inside(d, (x + a) // 4, (y + b) // 4))
                                                    for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                s.px(x, y, K.ALU, 1.6, -0.2)
    return s


def _spin_top():
    """转的那一层（外面透明）：中心镀铬压片 + 两道不对称反光，离台阶外沿至少半格。"""
    s = S.Surf(128, ppu=8)
    c = 46
    hub = L.LABEL_R * 8
    lim = (L.DISC_D / 2 - 0.55) * 8
    glint = S.Mat((84, 88, 120), 250, 20, 0, S.p_flat, 1.2)
    for y in range(92):
        for x in range(92):
            dx, dy = x + 0.5 - c, y + 0.5 - c
            r = math.hypot(dx, dy)
            if r <= hub:
                s.px(x, y, K.CHROME, 2.2 if r > hub - 1.5 else -0.4 if r > hub - 3 else 0.6, 0.3, slope=(dx / hub * 0.3, dy / hub * 0.3))
                if -10 <= dx <= -6 and abs(dy) <= 1.5:
                    s.px(x, y, K.HOLE, 1.0, 0.2)
                continue
            if r > lim or r < hub + 3:
                continue
            a = math.degrees(math.atan2(dy, dx))
            for centre, width, gain in ((-62, 7, 1.0), (128, 4, 0.55)):
                off = abs((a - centre + 180) % 360 - 180)
                t = (1 - off / width) * gain
                if off <= width and t > 0.12:
                    s.px(x, y, glint, -2.4 + 3.6 * t, 0)
                    break
    return s


def _rows(k, d, y0, y1, top, side, name):
    """台阶圆柱（同唱机的 0.5 格台阶）：顶面按位置取样。"""
    r = d / 2
    for z0, z1, x0, x1 in T.circle_rows(d):
        faces = {"up": (top, [x0 + r, z0 + r, x1 + r, z1 + r])}
        for f, w in (("north", x1 - x0), ("south", x1 - x0), ("east", z1 - z0), ("west", z1 - z0)):
            faces[f] = (side, [0, 0, min(16, w), y1 - y0])
        k.box(x0, y0, z0, x1, y1, z1, faces, name)


def _parts():
    k = _kit()
    _rows(k, L.PLATTER_D, 0, L.PLATTER_H, "ptop", "pside", "platter")
    Gr.write_part("lathe_platter", k.els, K.finish(_Only(), {"ptop": _platter_top(), "pside": _platter_side()}))
    k = _kit()
    _rows(k, L.DISC_D, L.PLATTER_H, L.PLATTER_H + L.DISC_H, "dtop", "rim", "lacquer")
    k.star((0, 0), "y", L.PLATTER_H + L.DISC_H, L.PLATTER_H + L.DISC_H + 0.55, 0.28, "chrome_dome", "chrome_v", "spindle")
    Gr.write_part("lathe_disc", k.els, K.finish(k, {"dtop": _disc_top(), "rim": _flat(K.ALU, 0.8)}))
    r, y = L.DISC_D / 2, L.PLATTER_H + L.DISC_H + 0.05
    k = _kit()
    k.box(-r, y, -r, r, y, r, {"up": ("spin", [0, 0, L.DISC_D, L.DISC_D])}, "spin")
    Gr.write_part("lathe_spin", k.els, K.finish(_Only(), {"spin": _spin_top()}))
    k = _kit()
    head = _head(k)
    Gr.write_part("lathe_head", head, K.finish(k, {}))


class _Only:
    """K.finish 只写给定的画布、不带图集。"""
    tex = {}


def _flat(mat, tone=0.0):
    s = S.Surf(128, ppu=8)
    s.rect(0, 0, 128, 128, mat, tone)
    return s


# ------------------------------------------------------------------ 刻纹头（坐标以针尖为原点）
def _head(k):
    n0 = len(k.els)
    rz = 14.0 - CZ                                                      # 丝杠座相对针尖的 z
    iron = side_faces(k["iron"], SIDES + ("up", "down"))
    # 滑座骑在丝杠和导杆上
    k.box(-1.25, -0.5, rz - 0.55, 1.25, 1.5, rz + 1.375, iron, "carriage")
    k.box(-1.0, 1.5, rz - 0.3, 1.0, 1.75, rz + 1.1, side_faces(k["chrome_flat"], SIDES + ("up",)), "carriage_cap")
    k.star((0, rz + 0.4), "y", 1.75, 2.4, 0.42, "brass_top", "brass_side", "feed_knob")
    # 悬臂：铸件梁 + 上面一根镀铬调高杆
    k.box(-0.55, 1.45, 0.9, 0.55, 2.15, rz - 0.55, {"up": k["bed_edge"], **side_faces(k["bed_side"], ("east", "west", "down", "north"))}, "arm")
    k.box(-0.16, 2.15, 1.0, 0.16, 2.45, rz - 0.55, side_faces(k["chrome_v"], ("east", "west", "up", "north")), "arm_rod")
    # 刻纹头：黑色本体 + 三片散热鳍 + 镀铬顶
    k.box(-0.9, 0.5, -0.9, 0.9, 1.375, 0.9, {"north": k["badge"], **side_faces(k["dark_side"], ("south", "east", "west")), "up": k["dark_top"], "down": k["dark_top"]}, "cutter")
    k.box(-0.55, 1.375, -0.55, 0.55, 2.75, 0.9, side_faces(k["dark_side"], SIDES), "cutter_core")
    for y in (1.55, 1.95, 2.35):
        k.box(-1.05, y, -1.05, 1.05, y + 0.2, 0.85, {"up": k["fin"], "down": k["fin"], **side_faces(k["fin_edge"], SIDES)}, "fin")
    k.box(-0.7, 2.75, -0.7, 0.7, 3.05, 0.7, side_faces(k["chrome_flat"], SIDES + ("up",)), "cutter_cap")
    k.box(-0.14, 3.05, -0.14, 0.14, 3.35, 0.14, side_faces(k["brass_top"], SIDES + ("up",)), "terminal")
    k.box(-0.09, 3.2, 0.14, 0.09, 3.38, 3.2, _all(k["cable_red"], ("east", "west", "up", "down", "south")), "lead")
    k.box(-0.09, 2.45, 3.02, 0.09, 3.2, 3.2, side_faces(k["cable_red"], SIDES), "lead")
    # 针杆 + 蓝宝石刻针 + 发热的针尖
    k.box(-0.3, 0.3, -0.3, 0.3, 0.55, 0.3, side_faces(k["chrome_v"], SIDES + ("down",)), "stylus_chuck")
    k.box(-0.13, 0.1, -0.13, 0.13, 0.3, 0.13, side_faces(k["sapphire"], SIDES + ("down",)), "stylus")
    k.box(-0.08, 0.0, -0.08, 0.08, 0.1, 0.08, _all(k["hot"], SIDES + ("down",)), "stylus_tip", glow=True)
    # 吸屑管：嘴对着针尖，往后接到滑座
    k.box(0.22, 0.08, -0.16, 0.95, 0.36, 0.14, _all(k["chrome_v"], ("north", "south", "up", "down", "west")), "nozzle")
    k.box(0.95, 0.08, -0.19, 1.35, 3.0, 0.17, side_faces(k["hose"], SIDES + ("down",)), "suction")
    k.box(0.96, 2.62, 0.17, 1.34, 3.0, rz - 0.3, _all(k["hose"], ("east", "west", "up", "down")), "suction")
    k.box(0.96, 1.4, rz - 0.9, 1.34, 2.62, rz - 0.55, side_faces(k["hose"], SIDES), "suction")
    # 显微镜：支架 + 斜镜筒 + 黄铜目镜
    org = (-1.35, 0.55, -0.45)
    tilt = (22.5, "z", org)
    k.box(-1.75, 1.0, -0.2, -0.9, 1.25, 0.15, side_faces(k["chrome_flat"], SIDES + ("up", "down")), "scope_bracket")
    k.box(-1.6, 0.55, -0.7, -1.1, 0.95, -0.2, side_faces(k["chrome_v"], SIDES + ("down", "up")), "objective", tilt)
    k.box(-1.71, 0.95, -0.81, -0.99, 3.4, -0.09, side_faces(k["dark_side"], SIDES + ("up",)), "scope_tube", tilt)
    k.box(-1.78, 2.6, -0.88, -0.92, 2.95, -0.02, side_faces(k["brass_side"], SIDES + ("up", "down")), "scope_ring", tilt)
    k.box(-1.6, 3.4, -0.7, -1.1, 3.9, -0.2, side_faces(k["brass_side"], SIDES), "eyepiece", tilt)
    k.box(-1.82, 3.9, -0.92, -0.88, 4.35, 0.02, {"up": k["brass_top"], "down": k["brass_top"], **side_faces(k["brass_side"], SIDES)}, "eyecup", tilt)
    k.box(-1.57, 4.35, -0.67, -1.13, 4.37, -0.23, {"up": k["hole"]}, "lens", tilt)
    return k.els[n0:]


# ------------------------------------------------------------------ 灯（multipart）
def _lamp_surf(rgb, on):
    """亮：整张自发光 200、中心发白；灭：深色半透明塑料质感 + 一点高光，不发光。16 × 16 像素铺满灯面。"""
    s = S.Surf(16, ppu=8)
    if on:
        hot = S.mix(rgb, (255, 250, 232), 0.4)
        cols = [S.mix(rgb, (0, 0, 0), 0.35), S.mix(rgb, (0, 0, 0), 0.15), rgb, S.mix(rgb, hot, 0.3), S.mix(rgb, hot, 0.6), hot, (255, 236, 190)]
        mat = S.Mat(None, 214, 11, colors=cols)
    else:
        mat = S.Mat(S.mix(rgb, (22, 16, 22), 0.68), 238, 14)
    for y in range(16):
        for x in range(16):
            d = math.hypot(x - 7.5, y - 7.5)
            t = (2.0 if d < 2.5 else 0.6 if d < 5 else -0.4 if d < 7.5 else -1.4) if on else (1.6 if (x - 4) ** 2 + (y - 4) ** 2 < 5 else 0.2 if d < 6 else -0.9)
            s.px(x, y, mat, t, 0.3 if d < 6 else 0, emit=200 if on else 255)
    return s


def _lamp_parts():
    bx, bz = BEACON_C
    vu = _vu_live()
    for on in (True, False):
        state = "on" if on else "off"
        lamp = K.finish(_Only(), {"lamp": _lamp_surf(L.CUT_ON, on)})
        k = K.Kit()
        face = ("lamp", [0, 0, 16, 16])
        e = 0.0 if on else 0.02
        # 信标灯罩：两级收顶 + 顶帽
        for hw, hd, y0, y1 in ((1.0, 0.75, 0.5, 1.45), (0.75, 1.0, 0.5, 1.42), (0.6, 0.6, 1.45, 1.8), (0.32, 0.32, 1.8, 2.0)):
            k.box(bx - hw + e, RTOP + y0, bz - hd + e, bx + hw - e, RTOP + y1 - e, bz + hd - e, {f: face for f in SIDES + ("up",)}, "cut_lamp", glow=on)
        tex = dict(lamp)
        if on:                                                          # 工作时电平表提亮、指针摆起
            tex.update(K.finish(_Only(), {"vu": vu}))
            for u, v, w, h in _vu_rects():
                x1, y1 = RX1 - u / 8, RTOP - v / 8
                k.box(x1 - w / 8, y1 - h / 8, ZF - 0.03, x1, y1, ZF - 0.015, {"north": _uv("vu", u, v, u + w, v + h)}, "vu_glow", glow=True)
        Gr.write_part(f"burner_active_{state}", k.els, tex)
        for n, cx in enumerate(LAMP_X):
            tex = K.finish(_Only(), {"lamp": _lamp_surf((226, 122, 20) if on else L.PROG_ON, on)})
            k = K.Kit()
            g = 0.05 if on else 0.0
            k.box(cx - 0.5 - g, LAMP_Y[0] - g, 5.75 - g, cx + 0.5 + g, LAMP_Y[1] + g, 6.0, {f: face for f in SIDES[:1] + ("east", "west", "up", "down")},
                  f"progress_{n}", glow=on)
            Gr.write_part(f"burner_progress_{n}_{state}", k.els, tex)


# ------------------------------------------------------------------ 物品模型（带上唱盘、漆盘、刻纹头；≤120 元素）
ITEM_SKIP = {"handle_leg", "rear_guard", "rear_plug", "patch_cable", "plug", "pointer", "jar_hose", "button", "wheel_hub", "wheel_grip"}
ITEM_HEAD = {"carriage", "arm", "cutter", "cutter_core", "fin", "cutter_cap", "scope_tube", "eyepiece", "eyecup", "stylus_chuck", "suction"}


def _item_extras(k):
    """物品里的唱盘和漆盘用三只盒子拼八角（省元素），刻纹头停在行程中间。"""
    n0 = len(k.els)
    for d, y0, y1, key, side in ((L.PLATTER_D, 1.5, 2.5, "ptop", "pside"), (L.DISC_D, 2.5, 2.75, "dtop", "rim")):
        r = d / 2
        for n, (hw, hd) in enumerate(((r, r * 0.45), (r * 0.45, r), (r * 0.78, r * 0.78))):
            faces = {"up": (key, [r - hw, r - hd, r + hw, r + hd])}
            faces.update({f: (side, [0, 0, min(16, 2 * (hw if f in ("north", "south") else hd)), y1 - y0]) for f in SIDES})
            k.box(CX - hw, y0, CZ - hd, CX + hw, y1 - 0.013 * n, CZ + hd, faces, "item_disc")
    for cx in LAMP_X:                                                   # 灭着的进度灯和信标灯罩
        k.box(cx - 0.5, LAMP_Y[0], 5.75, cx + 0.5, LAMP_Y[1], 6.0, {f: ("lamp_prog", [0, 0, 16, 16]) for f in ("north", "east", "west", "up", "down")}, "item_lamp")
    bx, bz = BEACON_C
    for hw, y0, y1 in ((0.85, 0.5, 1.45), (0.55, 1.45, 1.95)):
        k.box(bx - hw, RTOP + y0, bz - hw, bx + hw, RTOP + y1, bz + hw, {f: ("lamp_cut", [0, 0, 16, 16]) for f in SIDES + ("up",)}, "item_lamp")
    tip = tuple((a + b) / 2 for a, b in zip(C._shift(L.HEAD_FROM), C._shift(L.HEAD_TO)))
    head = _head(k)
    del k.els[len(k.els) - len(head):]
    k.els += [Gr._translate(e, tip) for e in head if e.get("name") in ITEM_HEAD]
    return k.els[n0:]


# ------------------------------------------------------------------ 入口
def disc_burner():
    _parts()
    _lamp_parts()
    k = _kit()
    els = [e for e in set_elements(k)]
    item = [e for e in els if e.get("name") not in ITEM_SKIP] + _item_extras(k)
    tex = K.finish(k, {"front": _front(), "rear": _rear(), "rside": _rside(), "rtop": _rtop(), "bed_top": _bed_top(),
                       "deck0": _deck_top(True), "deck1": _deck_top(False), "edge0": _deck_front(True), "edge1": _deck_front(False),
                       "ptop": _platter_top(), "pside": _platter_side(), "dtop": _disc_top(), "rim": _flat(K.ALU, 0.8),
                       "lamp_prog": _lamp_surf(L.PROG_ON, False), "lamp_cut": _lamp_surf(L.CUT_ON, False)})
    tex["particle"] = tex["deck0"]
    used = {f["texture"][1:] for e in els for f in e["faces"].values()} | {"particle"}
    block_tex = {key: v for key, v in tex.items() if key in used}
    lamps = [(w, m.replace("lathe_", "burner_")) for w, m in L.lamp_conditions()]
    Gr.write_multiblock(C.BURNER_ID, C.TWO_WIDE, els, block_tex, parts=lamps, state_cells=C.BURNER_STATES)
    used = {f["texture"][1:] for e in item for f in e["faces"].values()} | {"particle"}
    C._item(C.BURNER_ID, item, {key: v for key, v in tex.items() if key in used}, C.ITEM_DISPLAY_WIDE, shift=8)
    L.panel()                                   # 界面面板照旧
    data = L.parts_data()
    data.update({"frame": "north-facing block coordinates in 1/16 block; main cell (left) x 0..16, the right cell x -16..0, "
                          "the deck top at y 1",
                 "platterCenter": list(PC), "headFrom": list(C._shift(L.HEAD_FROM)), "headTo": list(C._shift(L.HEAD_TO))})
    C._parts_json(C.BURNER_ID, data)
    return len(els), len(item)


if __name__ == "__main__":
    print(disc_burner())
