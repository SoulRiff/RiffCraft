#!/usr/bin/env python3
"""
精修版箱头、箱体、一体音箱（高增益箱头 + 4×12、厚重英式箱头、美式 2×12、英式 A 类 2×12）。
零件与皮面箱体来自 gen_gear_refined / gearkit；名字、旋钮位置、参数顺序仍是 gen_gear 里的那一份（界面共用）。
"""
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_gear as GG  # noqa: E402
import gen_gear_refined as RF  # noqa: E402
from models import gear as Gr, gearkit as K, surface as S  # noqa: E402
from models.luthier import side_faces  # noqa: E402

BLOCK = Gr.held(0.38, 3.2)
SIDES = ("north", "south", "east", "west")
MESH = S.Mat((92, 92, 100), 150, 255, 0, S.p_perf, 0.9)              # 冲孔铁网
PLY = S.Mat((118, 88, 58), 74, 9, 26, S.p_grain, 0.7)                # 箱子里面的胶合板
WHITE_INK = (240, 240, 240)


# ------------------------------------------------------------------ 面网纹样
def p_sparkle(x, y):
    """银色闪丝面网：斜纹编织，隔几格一根亮丝。"""
    k = (x + y) % 4
    if (x * 3 + y * 5) % 23 == 0:
        return 1.6, 0.2, 60
    return (0.5, 0.2, 8) if k < 2 else (-0.6, -0.2, -10)


def p_basket(x, y):
    """粗篮纹：4 像素一束，经纬交替压着走，束与束之间一道缝。"""
    over = ((x // 4) + (y // 4)) % 2
    a, b = (x % 4, y % 4) if over else (y % 4, x % 4)
    if b == 3:
        return -1.6, -0.5, -14
    return ((1.0, 0.4, 6), (0.4, 0.3, 4), (0, 0.1, 0), (-0.7, -0.2, -6))[a]


def p_tread(x, y):
    """菱纹钢板：错开排列、左右交替倾斜的凸条，凸条迎光一侧亮、背光一侧暗。"""
    cx, cy = x // 6, y // 4
    a, b = x % 6, y % 4
    if (cx + cy) % 2:
        a = 5 - a
    d = a - (1 + b)
    if b < 3 and d in (0, 1):
        return (1.6, 0.8, 14) if d == 0 else (0.5, 0.6, 6)
    if b < 3 and d == 2:
        return -1.3, -0.1, -8
    return 0, 0, 0


BLACK_CLOTH = S.Mat((38, 37, 42), 40, 8, 30, S.p_weave, 0.7)
SILVER_CLOTH = S.Mat((160, 164, 174), 96, 14, 20, p_sparkle, 0.8)
BASKET = S.Mat((188, 169, 131), 40, 9, 34, p_basket, 0.8)
TREAD = S.Mat((178, 182, 190), 206, 255, 0, p_tread, 0.45)
CREAM_PLATE = S.Mat((232, 226, 208), 188, 11, 0, S.p_flat, 0.8)
ORANGE = S.Mat(GG.ORANGE_TOLEX, 92, 9, 20, S.p_tolex, 0.45)
COPPER = S.Mat(GG.COPPER, 186, 234, 0, S.p_brush_h, 0.55)
BLACK_PANEL = S.Mat((26, 26, 30), 168, 11, 0, S.p_brush_h, 0.25)


def _diamond(s, x0, y0, x1, y1):
    """棕色菱格面网：细编织底 + 两组斜线，交叉处再亮一级。"""
    base = S.Mat(GG.DIAMOND_A, 42, 9, 30, S.p_weave, 0.55)
    line = S.Mat(GG.DIAMOND_B, 60, 9, 26, S.p_weave, 0.55)
    for y in range(y0, y1):
        for x in range(x0, x1):
            a, b = (x + y) % 14 < 2, (x - y) % 14 < 2
            s.px(x, y, line if a or b else base, 1.4 if a and b else 0.6 if a or b else 0, 0.1 if a or b else -0.3)


# ------------------------------------------------------------------ 共用画法
def _speakers(s, x0, y0, x1, y1, spk, k=1.0):
    """面网后面隐约的喇叭 + 外框投下的影子（面网已经画好）。"""
    for cx, cy, r in spk:
        for y in range(max(y0, int(cy - r) - 1), min(y1, int(cy + r) + 2)):
            for x in range(max(x0, int(cx - r) - 1), min(x1, int(cx + r) + 2)):
                d = math.hypot(x + 0.5 - cx, y + 0.5 - cy) / r
                if d < 1:
                    s.shade(x, y, x + 1, y + 1, k * (0.45 if d < 0.24 else 1.2 if d < 0.5 else 1.5 if d < 0.86 else -0.6), 180)
    for n, st in ((0, 1.6), (1, 1.1), (2, 0.6)):
        s.shade(x0, y0 + n, x1, y0 + n + 1, st, 150 + 30 * n)
        if n < 2:
            s.shade(x0 + n, y0 + 3, x0 + n + 1, y1, st * 0.7, 170 + 30 * n)
            s.shade(x1 - 1 - n, y0 + 3, x1 - n, y1, st * 0.5, 180 + 30 * n)


def _strip(s, x0, y0, x1, y1, mat):
    """一条圆背金属/塑料压条：上亮下暗。"""
    h = y1 - y0
    for y in range(y0, y1):
        s.rect(x0, y, x1, y + 1, mat, 1.8 - 3.2 * (y - y0) / max(1, h - 1), 0.4, slope=(0, ((y - y0) - (h - 1) / 2) * 0.2))


def _ticks(s, u, v, ink, r=6.6):
    """旋钮影子 + 七个刻度点（从七点钟到五点钟）。"""
    for a in range(-5, 6):
        for b in range(-4, 7):
            if (a + 0.5) ** 2 + (b - 0.5) ** 2 < 25:
                s.shade(u + a, v + b, u + a + 1, v + b + 1, 1.2, 180)
    for n in range(7):
        t = math.radians(-135 + 45 * n)
        s.set(int(math.floor(u + r * math.sin(t))), int(math.floor(v + 0.5 - r * math.cos(t))), ink, 120, 11, 0.1)


def _tube_mesh(s, x0, y0, x1, y1, tubes):
    """背面散热网：网孔后面几只发红的电子管（孔里弱自发光，网丝不发光）。tubes：[(中心 u, 半宽, 顶 v, 底 v)]"""
    s.rect(x0, y0, x1, y1, MESH)
    for cx, hw, v0, v1 in tubes:
        for y in range(v0, v1):
            for x in range(cx - hw, cx + hw):
                if S.p_perf(x, y)[0] > -1:                          # 网丝：旁边有光，暖一点
                    i = y * s.w + x
                    s.rgb[i] = S.mix(s.rgb[i], (255, 150, 70), 0.10)
                    continue
                t = 1 - math.hypot((x + 0.5 - cx) / hw, (y + 0.5 - (v0 + v1) / 2) / ((v1 - v0) / 2))
                if t > 0:
                    s.set(x, y, S.mix((62, 30, 22), (255, 158, 72), min(1, t * 1.5)), 60, 10, -1.0, int(40 + 150 * min(1, t * 1.5)))
    s.drop(x0, y0, x1, y1, 1, 0.8)


def _back_plate(s, w, h, labels):
    """皮框 + 黑色后板 + 四角螺丝 + 丝印。"""
    s.panel(4, 4, w - 4, h - 4, RF.PLATE, 0, 0.2, 1.0, -1.0)
    for t, u, v in labels:
        s.text(t, u, v, (206, 200, 186), z=0.1)
    for x in (8, w // 2, w - 9):
        for y in (6, h - 7):
            s.disc(x, y, 1.2, K.CHROME, 0.5)


def _write(bid, k, tex):
    tex = K.finish(k, tex)
    tex.setdefault("particle", tex["side"])
    Gr.write_model("block/" + bid, k.els, tex, BLOCK)
    GG._blockstate(bid)
    GG._item_parent(bid)
    return tex


def _knob_z(k, x, y, zp, r=0.52, tone="dark"):
    """面板旋钮：八边裙边 + 收窄的滚花身（十字叠，省元素）+ 白线。"""
    k.oct((x, y), "z", zp - 0.22, zp, r, "dark_top", "dark_side", "knob_part", first="knob")
    k.star((x, y), "z", zp - 0.72, zp - 0.22, r * 0.62, "dark_cap" if tone == "dark" else tone, "knurl" if tone == "dark" else "chrome_v", "knob_part")
    k.box(x - 0.06, y + 0.02, zp - 0.75, x + 0.06, y + r * 0.7, zp - 0.6, {d: k["ink"] for d in ("north", "up", "east", "west")}, "knob_part")


def _chicken(k, c, axis, a, base, bar, line):
    """鸡头旋钮：矮圆座 + 一条往前伸的尖把 + 把背上的白线。c：轴心；a：面板所在高度。base/bar = (顶, 侧) 贴图键。"""
    x, v = c
    r = 0.46
    if axis == "y":                                                 # 装在顶面上，把尖朝后（面板正上方）
        k.oct((x, v), "y", a, a + 0.3, r, *base, "knob_part", first="knob")
        k.box(x - 0.17, a + 0.3, v - 0.34, x + 0.17, a + 0.8, v + 0.62, {"up": k[bar[0]], **side_faces(k[bar[1]], SIDES)}, "knob_part")
        k.box(x - 0.05, a + 0.8, v - 0.05, x + 0.05, a + 0.83, v + 0.58, {d: k[line] for d in ("up",) + SIDES}, "knob_part")
    else:
        k.oct((x, v), "z", a - 0.26, a, r, *base, "knob_part", first="knob")
        k.box(x - 0.16, v - 0.34, a - 0.72, x + 0.16, v + 0.6, a - 0.26, {"north": k[bar[0]], **side_faces(k[bar[1]])}, "knob_part")
        k.box(x - 0.05, v - 0.05, a - 0.75, x + 0.05, v + 0.56, a - 0.72, {d: k[line] for d in ("north", "up", "down", "east", "west")}, "knob_part")


# ------------------------------------------------------------------ 箱头
def _head(bid, write_panel, tolex, front, panel_top, knob, back_labels, tubes, order, names, cap, ptr, ink, extra=None):
    """与英式箱头同外形、同插孔位置；front(贴图) 画正面，knob(kit, x, y, zp) 装旋钮。"""
    k = K.Kit()
    RF._guard(k)
    k.jack_face()
    y0, y1, zf, zb, zp = 0.25, 7.0, 4.5, 12.0, 4.8
    fr, bk, side, top = (S.Surf(128, ppu=8) for _ in range(4))
    RF._tolex_face(fr, 0, 0, 120, 56, mat=tolex)
    front(fr)
    for x in RF.HEAD_KNOB_X:
        _ticks(fr, int((15.5 - x) * 8), 44, ink)
    for x, w in ((14.5, 6), (13.5, 6), (1.75, 6), (2.75, 4), (3.5, 4)):
        u = int((15.5 - x) * 8)
        fr.drop(u - w // 2, 41, u + w // 2, 47, 1, 1.2)
    RF._tolex_face(bk, 0, 0, 120, 56, mat=tolex)
    _back_plate(bk, 120, 56, back_labels)
    _tube_mesh(bk, 14, 9, 106, 27, tubes)
    RF._tolex_face(side, 0, 0, 60, 56, mat=tolex)
    RF._tolex_face(top, 0, 0, 120, 60, mat=tolex)
    top.rect(30, 44, 90, 52, MESH)
    top.drop(30, 44, 90, 52, 1, 1.0)
    c = RF.Cab(k, y0, y1, zf, zb)
    c.shell(5.0, 11.75)
    c.corners(1.1, 0.55, low=2)
    c.box(1.25, 0.75, zp, 14.75, panel_top, 5.0, ("north", "up"), "panel")
    c.box(1.25, panel_top, 4.7, 14.75, panel_top + 0.25, 5.0, ("north", "up", "down"), "piping")
    c.box(1.25, 6.0, 4.72, 14.75, 6.25, 5.0, ("north", "up", "down"), "piping")
    if extra:
        extra(c)
    for x in RF.HEAD_KNOB_X:
        knob(k, x, 1.5, zp)
    led = RF.head_front(k, zp)
    RF.handle(k, y1, 8.5)
    RF.feet(k, y0, (5.5, 9.5))
    RF.head_back(k)
    tex = _write(bid, k, {"front": fr, "back": bk, "side": side, "top": top, led.key: led.s})
    write_panel(bid, tex["front"], (0, 0, 15, 7),
                [(15.5 - x, 5.5, 0.5, order[i], names[i], cap, ptr, ink) for i, x in enumerate(sorted(RF.HEAD_KNOB_X, reverse=True))])


def amp_head_recto(write_panel):
    """高增益箱头：黑网布 + 镀铬字，下半是菱纹钢板面板。"""
    def front(s):
        s.rect(8, 8, 112, 27, BLACK_CLOTH, 0, -0.4)
        _speakers(s, 8, 8, 112, 27, ())
        _strip(s, 6, 6, 114, 8, K.CHROME)
        _strip(s, 6, 26, 114, 28, K.CHROME)
        s.rect(6, 28, 114, 52, TREAD)
        s.shade(6, 28, 114, 29, 1.0, 190)
        s.shade(6, 51, 114, 52, 1.2)
        name = S.Mat((196, 199, 206), 200, 255, 0, S.p_brush_h, 0.4)   # 字和旋钮所在的地方是一块磨平的板
        s.panel(25, 29, 95, 38, name, 0.5, 0.4, 1.0, -1.4)
        RF._logo(s, GG.RECTO_BRAND, 60, 10, 2, GG.LOGO, S.mix(GG.LOGO, (92, 98, 116), 0.45))
        s.text(GG.RECTO_MODEL, 60, 30, GG.RECTO_INK, z=0.6)
    _head("amp_head_recto", write_panel, K.TOLEX, front, 3.5, _knob_z, (("SPEAKER", 66, 42), ("TUBE RECT", 28, 42), ("MAINS", 99, 42)),
          [(26, 6, 10, 27), (41, 6, 10, 27), (56, 6, 10, 27), (71, 6, 10, 27), (86, 4, 14, 27), (96, 4, 14, 27)],
          (0, 3, 2, 1, 4, 5), ("gain", "treble", "middle", "bass", "presence", "master"), (20, 20, 22), WHITE_INK, GG.RECTO_INK)


def amp_head_rockvault(write_panel):
    """厚重英式箱头：橙色皮面、粗篮纹面网、黑底橙字名牌、奶白面板、黑色鸡头旋钮。"""
    def front(s):
        s.rect(8, 8, 112, 27, BASKET, 0, -0.4)
        _speakers(s, 8, 8, 112, 27, ())
        _strip(s, 6, 6, 114, 8, RF.PIPING)
        _strip(s, 6, 26, 114, 28, RF.PIPING)
        s.rect(6, 28, 114, 52, CREAM_PLATE)
        s.rect(6, 28, 114, 29, CREAM_PLATE, 1.2)
        s.rect(6, 51, 114, 52, CREAM_PLATE, -1.6)
        s.panel(28, 11, 92, 24, S.Mat((22, 20, 20), 196, 11), 0.3, 0, 1.8, -1.0)
        s.drop(28, 11, 92, 24, 2, 1.4)
        s.text(GG.RV_BRAND, 60, 14, GG.RV_ORANGE, z=0.5, smooth=190)
        for u0, u1 in ((9, 27), (93, 111)):                         # 型号两侧各两道橙色细线
            for v in (32, 34):
                for u in range(u0, u1):
                    s.set(u, v, GG.RV_ORANGE, 150, 11, 0.1)
        s.text(GG.RV_MODEL, 60, 30, GG.RECTO_INK, z=0.1)

    def badge(c):
        c.box(4.0, 4.0, 4.75, 12.0, 5.625, 5.0, ("north", "up", "down", "east", "west"), "badge")

    def knob(k, x, y, zp):
        _chicken(k, (x, y), "z", zp, ("dark_top", "dark_side"), ("dark_cap", "dark_side"), "ink")
    _head("amp_head_rockvault", write_panel, ORANGE, front, 3.5, knob, (("SPEAKER", 66, 42), ("50W", 22, 42), ("MAINS", 99, 42)),
          [(30, 7, 9, 27), (50, 7, 9, 27), (72, 4, 14, 27), (84, 4, 14, 27), (96, 4, 14, 27)],
          (0, 1, 2, 3, 4, 5), ("gain", "bass", "middle", "treble", "reverb", "master"), (20, 20, 22), WHITE_INK, GG.RECTO_INK, badge)


# ------------------------------------------------------------------ 高增益 4×12
def cabinet_recto():
    """闭背 4×12：黑网布 + 镀铬字名牌 + 镀铬压条；外壳、提手、接线板与英式箱体同一套。"""
    def front(s):
        s.rect(8, 8, 112, 112, BLACK_CLOTH, 0, -0.4)
        _speakers(s, 8, 8, 112, 112, [(cx, cy, 23.5) for cx in (34.5, 85.5) for cy in (36.5, 85.5)], 0.9)
        for a in ((6, 6, 114, 8), (6, 112, 114, 114)):
            _strip(s, *a, K.CHROME)
        for x, t in ((6, 1.4), (7, -0.6), (112, 1.0), (113, -1.2)):
            s.rect(x, 8, x + 1, 112, K.CHROME, t, 0.4)
        RF._logo(s, GG.RECTO_BRAND, 60, 54, 2, GG.LOGO, S.mix(GG.LOGO, (92, 98, 116), 0.45))
    RF.cabinet("cabinet_recto_412", front, badge=False)
    GG._blockstate("cabinet_recto_412")
    GG._item_parent("cabinet_recto_412")


# ------------------------------------------------------------------ 一体音箱：开背，喇叭和电子管都是立体的
class Combo(RF.Cab):
    """宽 16 的开背箱：贴图按 u = 16 − x、v = 13 − y；顶面字头朝正面（u = 16 − x、v = 11.5 − z，转 180°）。"""

    def __init__(self, kit, xl):
        super().__init__(kit, 0.25, GG.CH, GG.CZ0, GG.CZ1)
        self.xl, self.xr = xl, GG.CW - xl

    def box(self, x0, y0, z0, x1, y1, z1, dirs, name, inner=()):
        H, zf, zb = GG.CH, self.zf, self.zb
        uv = {"north": ("front", [16 - x1, H - y1, 16 - x0, H - y0]), "south": ("back", [x0, H - y1, x1, H - y0]),
              "west": ("side", [z0 - zf, H - y1, z1 - zf, H - y0]), "east": ("side", [zb - z1, H - y1, zb - z0, H - y0]),
              "up": ("top", [16 - x1, zb - z1, 16 - x0, zb - z0], 180), "down": ("side", [0, 0, min(7, x1 - x0), min(7, z1 - z0)])}
        f = {d: uv[d] for d in dirs}
        f.update({d: self.k["ply"] for d in inner})
        self.k.box(x0, y0, z0, x1, y1, z1, f, name)

    def shell(self):
        a, b, lo, hi, zf, zb = self.xl, self.xr, self.y0, self.y1, self.zf, self.zb
        self.box(a, lo, 5.0, b, hi, 6.25, ("north", "up", "down", "east", "west"), "front", ("south",))
        self.box(a, hi - 0.75, 6.25, b, hi, zb, ("up", "east", "west", "south"), "shell", ("down",))
        self.box(a, lo, 6.25, b, lo + 0.75, zb, ("down", "east", "west", "south"), "shell", ("up",))
        self.box(a, lo + 0.75, 6.25, a + 0.75, hi - 0.75, zb, ("west", "south"), "shell", ("east",))
        self.box(b - 0.75, lo + 0.75, 6.25, b, hi - 0.75, zb, ("east", "south"), "shell", ("west",))
        for z0, z1, ins in ((4.75, 5.0, 0), (zf, 4.75, 0.2)):        # 正面外框两级收边，面网凹进去
            x0, y0, x1, y1, w = a + ins, lo + ins, b - ins, hi - ins, 0.75
            self.box(x0, hi - w, z0, x1, y1, z1, ("north", "east", "west", "up", "down"), "frame")
            self.box(x0, y0, z0, x1, lo + w, z1, ("north", "east", "west", "up", "down"), "frame")
            self.box(x0, lo + w, z0, a + w, hi - w, z1, ("north", "east", "west"), "frame")
            self.box(b - w, lo + w, z0, x1, hi - w, z1, ("north", "east", "west"), "frame")

    def inside(self, y_mid, tubes=4):
        """上后板（装底盘）、下后板；中间开口里两只喇叭（盆架 + 磁钢）和从底盘上倒挂下来的电子管。"""
        k, a, b = self.k, self.xl + 0.75, self.xr - 0.75
        self.box(a, y_mid, 10.6, b, self.y1 - 0.75, 11.0, ("south",), "back_panel", ("down", "north"))
        self.box(a, self.y0 + 0.75, 10.6, b, 2.75, 11.0, ("south",), "back_panel", ("up", "north"))
        for x in (4.6, 11.4):
            k.oct((x, 5.0), "z", 6.25, 7.5, 2.6, "basket", "dark_side", "speaker", back=True)
            k.oct((x, 5.0), "z", 7.5, 9.1, 1.45, "magnet", "chrome_v", "speaker", back=True)
        for n in range(tubes):
            x = 8 + (n - (tubes - 1) / 2) * 1.05 + (0 if abs(n - (tubes - 1) / 2) < 1 else math.copysign(0.4, n - 1.5))
            k.box(x - 0.3, y_mid - 1.5, 9.4, x + 0.3, y_mid, 10.0, {**side_faces(k["tube"], SIDES), "down": k["tube_tip"]}, "tube", glow=True)


def _combo_kit():
    k = K.Kit()
    RF._guard(k)
    k.jack_face()
    k.add("ply", 16, 16, lambda s, x, y: s.rect(x, y, x + 16, y + 16, PLY, -1.8, ao=150))
    dark = S.Mat((58, 58, 66), 120, 10, 0, S.p_flat, 0.9)

    def basket(s, x, y):                                            # 盆架背面：放射状开口，露出暗色纸盆
        for a in range(24):
            for b in range(24):
                dx, dy = a - 11.5, b - 11.5
                r, t = math.hypot(dx, dy), math.degrees(math.atan2(dy, dx)) % 60
                hole = 6 < r < 10.5 and 14 < t < 46
                s.px(x + a, y + b, K.HOLE if hole else dark, 0 if hole else 1.4 if r >= 10.5 else 0.4, -1 if hole else 0)
    k.add("basket", 24, 24, basket)

    def magnet(s, x, y):
        s.rect(x, y, x + 16, y + 16, S.Mat((104, 106, 114), 168, 255, 0, S.p_flat, 0.9), 0.3)
    k.add("magnet", 16, 16, magnet)

    def tube(s, x, y):                                              # 玻璃管：下面银色吸气剂，中间橙红灯丝
        for a in range(5):
            for b in range(12):
                hot = b in range(3, 9) and 1 <= a <= 3
                c = (255, 176, 92) if hot and a == 2 else (222, 104, 44) if hot else (120, 62, 40) if b < 10 else (150, 152, 160)
                s.px(x + a, y + b, K.GLASS)
                s.set(x + a, y + b, c, 236, 13, 0, 230 if hot and a == 2 else 170 if hot else 60 if b < 10 else 255)
    k.add("tube", 5, 12, tube)
    k.add("tube_tip", 5, 5, lambda s, x, y: s.rect(x, y, x + 5, y + 5, K.CHROME, 0.4))
    k.add("strap_dark", 40, 8, lambda s, x, y: [s.px(x + a, y + b, K.BLACK_PLASTIC, 1.6 if b in (0, 7) else 0.9 if a % 4 < 3 and b in (2, 5) else -0.2)
                                                for a in range(40) for b in range(8)])
    return k


def combo_twin(write_panel):
    """美式 2×12：黑色面板白字、镀铬压条、银色闪丝面网、镀铬护角、两侧镀铬后仰支架；开背看得到喇叭、混响弹簧盒和灯丝。"""
    k = _combo_kit()
    fr, bk, side, top = (S.Surf(128, ppu=8) for _ in range(4))
    RF._tolex_face(fr, 0, 0, 128, 104)
    fr.rect(8, 6, 120, 28, BLACK_PANEL)
    fr.rect(8, 6, 120, 7, BLACK_PANEL, 1.4)
    fr.text(GG.COMBO_MODEL, 9.4 * 8, 7, GG.WHITE, z=0.1)
    kv = int((GG.CH - 10.5) * 8)
    for u in GG.COMBO_KNOBS_U:
        _ticks(fr, int(u * 8), kv, GG.WHITE)
    for u in GG.COMBO_JACKS_U:
        fr.drop(int(u * 8) - 3, kv - 3, int(u * 8) + 3, kv + 3, 1, 1.0)
    fr.text("1", 12, 7, GG.WHITE, z=0.1)
    fr.text("2", 24, 7, GG.WHITE, z=0.1)
    _strip(fr, 8, 28, 120, 30, K.CHROME)
    fr.rect(8, 30, 120, 98, SILVER_CLOTH, 0, -0.4)
    _speakers(fr, 8, 30, 120, 98, [(36, 64, 28), (92, 64, 28)], 0.5)
    from models import pixfont as PF
    lw = PF.text_width(GG.COMBO_BRAND, 2)
    cx, v = 12 + lw / 2, 35
    for dx, dy in ((-1, -1), (0, -1), (1, -1), (-1, 0), (1, 0), (-1, 1), (0, 1), (1, 1)):
        fr.text(GG.COMBO_BRAND, cx + dx, v + dy, (20, 20, 24), scale=2, z=0.1, smooth=60)
    fr.text(GG.COMBO_BRAND, cx, v, GG.LOGO, scale=2, z=0.8, smooth=226, f0=255)
    RF._tolex_face(bk, 0, 0, 128, 104)
    bk.panel(8, 6, 120, 46, RF.PLATE, 0, 0, 1.0, -1.2)
    bk.rect(20, 10, 108, 22, MESH)
    bk.drop(20, 10, 108, 22, 1, 0.8)
    bk.text("SPEAKER", 34, 28, GG.WHITE, z=0.1)
    bk.text("REVERB", 92, 28, GG.WHITE, z=0.1)
    bk.panel(8, 82, 120, 96, RF.PLATE, 0, -0.4, 1.0, -1.2)
    for x in (11, 64, 116):
        for y in (8, 43, 84, 93):
            bk.disc(x, y, 1.2, K.CHROME, 0.5)
    RF._tolex_face(side, 0, 0, 56, 104)
    RF._tolex_face(top, 0, 0, 128, 56)
    c = Combo(k, 0.3)
    c.shell()
    c.inside(7.25)
    k.add("chrome_guard", 10, 10, lambda s, x, y: [s.px(x + a, y + b, K.CHROME, 1.6 if b == 0 or a == 0 else -1.4 if b == 9 or a == 9 else 0.2,
                                                        slope=((a - 4.5) * 0.09, (b - 4.5) * 0.09)) for a in range(10) for b in range(10)])
    c.corners(1.2, 0.6, low=2, high=2, tex="chrome_guard")
    c.box(1.05, 9.5, 4.8, 14.95, 12.25, 5.0, ("north", "down"), "panel")
    c.box(1.05, 9.25, 4.7, 14.95, 9.5, 5.0, ("north", "up", "down"), "piping")
    zp = 4.8
    for u in GG.COMBO_KNOBS_U:
        _knob_z(k, GG.CW - u, 10.5, zp, 0.5, "chrome_dome")
    RF.input_jacks(k, (13.0, 14.5), 10.5, zp)
    led = RF.pilot(k, 1.6, 10.5, zp)
    RF.handle(k, GG.CH, 8.0, "strap_dark")
    RF.feet(k, 0.25, (5.2, 9.6), xs=(1.5, 13.0))
    k.box(3.2, 1.0, 7.4, 12.8, 1.75, 10.0, {"up": k["steel"], **side_faces(k["steel"], SIDES)}, "reverb_tank")
    for x0, x1, xc in ((0.06, 0.3, 0.02), (15.7, 15.94, 15.74)):     # 后仰支架：一根镀铬长条 + 上端转轴
        k.box(x0, 1.2, 7.7, x1, 7.4, 8.3, {d: k["chrome_v"] for d in ("up", "down")} | {d: k["chrome_flat"] for d in SIDES}, "tilt_leg")
        k.box(xc, 6.6, 7.8, xc + 0.24, 7.0, 8.2, {d: k["chrome_dome"] for d in K.ALL6}, "tilt_leg")
    names = ("volume", "treble", "middle", "bass", "reverb", "master")
    order = (0, 3, 2, 1, 4, 5)
    tex = _write("amp_combo_twin", k, {"front": fr, "back": bk, "side": side, "top": top, led.key: led.s})
    write_panel("amp_combo_twin", tex["front"], (0, 0, GG.CW, 6.5),
                [(u, GG.CH - 10.5, 0.5, order[i], names[i], (18, 18, 20), GG.WHITE, GG.WHITE) for i, u in enumerate(GG.COMBO_KNOBS_U)])


def combo_ac(write_panel):
    """英式 A 类 2×12：黑皮、金色压条、棕色菱格面网、金边名牌；顶上铜色拉丝面板、奶白鸡头旋钮、散热网；开背。"""
    k = _combo_kit()
    gold = S.Mat(GG.GOLD, 200, 231, 0, S.p_flat, 0.8)
    fr, bk, side, top = (S.Surf(128, ppu=8) for _ in range(4))
    RF._tolex_face(fr, 0, 0, 128, 104)
    _strip(fr, 6, 14, 122, 17, gold)
    fr.drop(6, 14, 122, 17, 1, 1.0)
    RF._pipe(fr, 6, 20, 122, 98)
    _diamond(fr, 8, 22, 120, 96)
    _speakers(fr, 8, 22, 120, 96, [(36, 62, 29), (92, 62, 29)], 0.6)
    fr.panel(34, 27, 94, 47, S.Mat((26, 20, 18), 200, 11), 0.4, 0, 0, 0)
    for a, t in (((34, 27, 94, 28), 1.6), ((34, 46, 94, 47), -1.0), ((34, 28, 35, 46), 1.0), ((93, 28, 94, 46), -0.8)):
        fr.rect(*a, gold, t, 0.5)
    fr.drop(34, 27, 94, 47, 2, 1.4)
    fr.text(GG.AC_BRAND, 64, 30, GG.PIPING, scale=2, z=0.6, smooth=190)
    RF._tolex_face(bk, 0, 0, 128, 104)
    bk.panel(8, 6, 120, 46, RF.PLATE, 0, 0, 1.0, -1.2)
    for n in range(5):                                              # 上后板的散热缝
        bk.rect(24, 12 + n * 4, 104, 14 + n * 4, K.HOLE, 0, -1.2, ao=120)
        bk.rect(24, 14 + n * 4, 104, 15 + n * 4, RF.PLATE, 1.2)
    bk.text("30W CLASS A", 64, 35, GG.PIPING, z=0.1)
    bk.panel(8, 82, 120, 96, RF.PLATE, 0, -0.4, 1.0, -1.2)
    for x in (11, 116):
        for y in (8, 43, 84, 93):
            bk.disc(x, y, 1.2, K.CHROME, 0.5)
    RF._tolex_face(side, 0, 0, 56, 104)
    RF._tolex_face(top, 0, 0, 128, 56)
    v0, v1 = int(GG.AC_PANEL_V[0] * 8), int(GG.AC_PANEL_V[1] * 8)
    top.panel(8, v0, 120, v1, COPPER, 0, 1.0, 1.4, -1.8)
    top.drop(8, v0, 120, v1, 1, 1.0)
    top.text(GG.AC_MODEL, 9.4 * 8, 6, GG.AC_PRINT, z=0.1)
    kv = int(GG.AC_KNOB_V * 8)
    for u in GG.AC_KNOBS_U:
        for a in range(-4, 5):
            for b in range(-3, 6):
                if a * a + (b - 1) ** 2 < 20:
                    top.shade(int(u * 8) + a, kv + b, int(u * 8) + a + 1, kv + b + 1, 1.0, 190)
        for a, b in ((-6, 3), (-6, 0), (5, 0), (5, 3)):
            top.set(int(u * 8) + a, kv + b, GG.AC_PRINT, 120, 11, 0.1)
    for u in GG.AC_JACKS_U:
        top.drop(int(u * 8) - 3, kv - 3, int(u * 8) + 3, kv + 3, 1, 1.0)
    for a, b in ((14, 40), (88, 114)):                              # 面板前面两块散热网
        top.rect(a, 28, b, 48, MESH)
        top.drop(a, 28, b, 48, 1, 1.0)
    c = Combo(k, 0.1)
    c.shell()
    c.inside(7.25)
    c.corners(1.2, 0.6, low=2, high=2)
    c.box(0.85, 10.8, 4.62, 15.15, 11.25, 5.0, ("north", "up", "down"), "trim")
    c.box(4.25, 7.125, 4.7, 11.75, 9.625, 5.0, ("north", "up", "down", "east", "west"), "badge")
    cream = S.Mat((232, 222, 196), 172, 11, 4)
    k.add("cream_top", 12, 12, lambda s, x, y: s.rect(x, y, x + 12, y + 12, cream, 0.5))
    k.add("cream_side", 12, 6, lambda s, x, y: [s.px(x + a, y + b, cream, 0.6 if b == 0 else -0.5 if b < 3 else -1.3) for a in range(12) for b in range(6)])
    kz = GG.CZ1 - GG.AC_KNOB_V
    for u in GG.AC_KNOBS_U:
        _chicken(k, (GG.CW - u, kz), "y", GG.CH, ("cream_side", "cream_side"), ("cream_top", "cream_side"), "ink_dark")
    for u in GG.AC_JACKS_U:
        x = GG.CW - u
        k.star((x, kz), "y", GG.CH, GG.CH + 0.14, 0.4, "chrome_flat", "chrome_v", "jack_part")
        k.box(x - 0.27, GG.CH, kz - 0.27, x + 0.27, GG.CH + 0.45, kz + 0.27, {"up": k["jack_face"], **side_faces(k["chrome_v"], SIDES)}, "jack")
    led = K.led_atlas((255, 56, 40), True)
    k.star((1.55, kz), "y", GG.CH, GG.CH + 0.15, 0.42, "chrome_flat", "chrome_v", "jewel_ring")
    for a, b, e in ((0.29, 0.19, 0), (0.19, 0.29, 0.012)):
        k.box(1.55 - a, GG.CH + 0.1, kz - b, 1.55 + a, GG.CH + 0.42 - e, kz + b, {d: led["lamp"] for d in ("up",) + SIDES}, "jewel", glow=True)
    RF.handle(k, GG.CH, 6.4)
    RF.feet(k, 0.25, (5.2, 9.6), xs=(1.5, 13.0))
    names = ("volume", "treble", "bass", "middle", "cut", "master")
    order = (0, 3, 1, 2, 4, 5)
    tex = _write("amp_combo_ac", k, {"front": fr, "back": bk, "side": side, "top": top, led.key: led.s})
    write_panel("amp_combo_ac", tex["top"], (0, 0, GG.CW, 3.5),
                [(u, GG.AC_KNOB_V, 0.5, order[i], names[i], (232, 222, 196), GG.AC_INK, GG.AC_INK) for i, u in enumerate(GG.AC_KNOBS_U)])
