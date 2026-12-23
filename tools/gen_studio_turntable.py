"""
唱机精修版（致敬名 "SPINWELL SW-12" 直驱唱机）。入口 record_player()：顶替 gen_compact.record_player()，全部经 Gr 写盘。
尺寸、转轴、臂长、唱盘 / 唱片直径、部件名都沿用 gen_turntable（T.*）；坐标是朝北的单格坐标（底座顶面 y = 3.5），+x 是观众左手边。
圆的东西：唱盘 / 唱片 = 一张带圆形镂空的顶面 + 8 只长方体（转 0/±22.5/45°）只留两端面拼成的十六边形侧壁。
转动的仍只有轴和标签层；唱盘、唱片外形静止。
发光：全部在 deck_power_on 里（频闪灯、打在唱盘侧面的频闪点和台面的光、33 键灯、变速零位灯、唱针照明灯）。
"""
import math

import gen_turntable as T
from models import gear as Gr, gearkit as K, surface as S
from models.luthier import side_faces

PLAYER_ID = "record_player"
STATES = 2                                      # cell 属性取值个数（与 Java 一致）
DY = -T.CAB_TOP                                 # 整套坐标 → 单格坐标
DECK = T.DECK + DY                              # 台面 3.5
CX, CZ = T.PLATTER_CENTER[0], T.PLATTER_CENTER[2]
PX_, PZ_ = T.ARM_PIVOT[0], T.ARM_PIVOT[2]
ZF, ZB = T.PLINTH[2], T.PLINTH[3]               # 1.5 / 14
BODY_TOP = DECK - 0.35
COS16, SIN16 = math.cos(math.pi / 16), math.sin(math.pi / 16)
PR, RR = T.PLATTER_D / 2, T.RECORD_D / 2        # 5.75 / 5.25
TOP_R = PR - 0.15                               # 唱盘顶面（倒角以内）
LAMP = (15.3, 4.6)                              # 频闪灯
TARGET = (4.25, 2.625)                          # 唱针照明灯
KEY33, KEY45 = (13.25, 14.25, 1.8125, 2.4375), (11.75, 12.75, 1.75, 2.375)
START = (14.375, 15.625, 2.0, 3.375)
PITCH = (0.25, 1.25, 2.0, 6.5)
ADAPTER = (14.6, 12.6)
ORANGE, GREEN, AMBER = (255, 112, 44), (80, 240, 130), (255, 150, 40)
CARDINAL = ("north", "south", "east", "west")


# ------------------------------------------------------------------ 材质
def p_felt(x, y):
    """毛毡：斜向两像素一组的短纤维。"""
    k = (x * 2 + y * 3) % 7
    return (0.45, 0.06, 0) if k == 0 else (-0.35, -0.05, 0) if k == 4 else (0, 0, 0)


PLATE = S.Mat((174, 173, 176), 164, 255, 0, S.p_brush_h, 0.8)          # 拉丝铝台面
PLATE_EDGE = S.Mat((190, 192, 198), 206, 255, 0, S.p_flat, 0.9)
BODY = S.Mat((50, 50, 58), 128, 34, 0, S.p_hammer, 0.35)               # 压铸底座：石墨色细锤纹漆
BODY_LINE = S.Mat((66, 66, 76), 176, 40, 0, S.p_flat, 0.8)
ALU_RIM = S.Mat((176, 179, 187), 204, 255, 0, S.p_flat, 1.1)
FELT = S.Mat((36, 34, 40), 22, 4, 56, p_felt, 0.75)                    # 唱盘垫
VINYL = S.Mat((22, 21, 25), 205, 11, 0, S.p_flat, 1.0)
LABEL = S.Mat(T.LABEL, 112, 9, 30)
CREAM = S.Mat(T.STRIPE, 96, 9, 30)
GOLD = S.Mat(None, 222, 231, 0, colors=S.BRASS_RAMP)
RED = S.Mat((190, 44, 40), 170, 11)
WHITE = S.Mat((226, 224, 216), 170, 11)
CART = S.Mat((214, 168, 46), 188, 11)
INK = (44, 44, 50)
PALE = (214, 214, 208)


# ------------------------------------------------------------------ 小工具
def faces_all(ref, dirs=("north", "south", "east", "west", "up")):
    return {d: ref for d in dirs}


def patch(surf, key, w, h):
    """整张贴图左上角 w×h 单位。"""
    return (key, [0, 0, w, h])


def plane(k, cx, y, cz, r, ref, name):
    """水平单面（只有顶面）。转 180°：贴图的上边 = 远处（+z），从正面读字是正的。"""
    return k.box(cx - r, y, cz - r, cx + r, y, cz + r, {"up": (ref[0], ref[1], 180)}, name)


def ring(k, cx, cz, y0, y1, r, ref, name):
    """十六边形侧壁：8 只长方体转 0/±22.5/45°，只留两端的面。"""
    a, b = r * COS16, r * SIN16
    for ang in (0, 22.5, -22.5, 45):
        rot = (ang, "y", (cx, y0, cz)) if ang else None
        k.box(cx - a, y0, cz - b, cx + a, y1, cz + b, {"east": ref, "west": ref}, name, rot)
        k.box(cx - b, y0, cz - a, cx + b, y1, cz + a, {"north": ref, "south": ref}, name, rot)


def cylinder(k, cx, cz, y0, y1, r, side, top, name):
    """大一些的圆台：十六边形侧壁 + 一张圆顶面（不用 Kit.oct，四只叠面在顶上会露出斜缝）。"""
    ring(k, cx, cz, y0, y1, r, side, name)
    plane(k, cx, y1, cz, r, top, name)


def round_top(k, name, r, paint):
    """在零件图上画一块直径 2r 的圆顶面：paint(s, x, y, dx, dy, d)，单位是像素。"""
    n = int(round(r * 16))

    def draw(s, x, y):
        for j in range(n):
            for i in range(n):
                dx, dy = i + 0.5 - n / 2, j + 0.5 - n / 2
                d = math.hypot(dx, dy)
                if d <= n / 2:
                    paint(s, x + i, y + j, dx, dy, d)
    return k.add(name, n, n, draw)


def disc_surf(size_px, paint):
    """单独一张圆片贴图（左上角 size_px 见方）：paint(s, x, y, dx, dy, d)，半径外不画由 paint 判断。"""
    s = S.Surf(128, ppu=8)
    c = size_px / 2
    for y in range(size_px):
        for x in range(size_px):
            dx, dy = x + 0.5 - c, y + 0.5 - c
            paint(s, x, y, dx, dy, math.hypot(dx, dy))
    return s


def radial(dx, dy, d, k):
    return (dx / d * k, dy / d * k) if d else (0, 0)


# ------------------------------------------------------------------ 唱盘
def _strobe_strip(k, name, lit):
    """唱盘侧壁频闪带（18×5 像素）：上沿高光、两排凸点（错开）、下沿转暗。lit = 频闪灯照着的那段。"""
    def paint(s, x, y):
        for i in range(18):
            for j in range(5):
                tone = (1.6, 0.2, -0.2, 0.0, -1.5)[j]
                s.px(x + i, y + j, ALU_RIM, tone, plain=True, slope=(0, -0.5 if j == 0 else 0.5 if j == 4 else 0))
                dot = (j == 1 and i % 3 == 1) or (j == 3 and i % 3 == 0)
                if lit:
                    s.rgb[(y + j) * s.w + x + i] = S.mix(s.rgb[(y + j) * s.w + x + i], ORANGE, 0.45)
                    s.spec[(y + j) * s.w + x + i] = (204, 255, 0, 40)
                if dot:
                    if lit:
                        s.set(x + i, y + j, (255, 224, 170), 200, 11, 0.6, 225)
                    else:
                        s.px(x + i, y + j, K.BLACK_PLASTIC, -0.4, 0.6, plain=True)
    k.add(name, 18, 5, paint)


def platter_elements(full=True):
    """返回 (元素, 贴图)；坐标以唱盘中心、台面为原点。full=False：物品模型用的简化版。"""
    k = K.Kit(128, "pltr")
    _strobe_strip(k, "strobe", False)
    k.add("under", 18, 2, lambda s, x, y: s.rect(x, y, x + 18, y + 2, K.HOLE, 0.4))
    k.add("chamfer", 18, 2, lambda s, x, y: [s.px(x + i, y + j, ALU_RIM, 2.2 if j == 0 else 0.6, plain=True, slope=(0, -0.7))
                                             for i in range(18) for j in range(2)])
    r_px = TOP_R * 8

    def top(s, x, y, dx, dy, d):
        if d > r_px:
            return
        if d > r_px - 3.5:                                  # 铝圈：倒角
            s.px(x, y, ALU_RIM, 2.0 if d > r_px - 1.2 else 0.2 if d > r_px - 2.4 else -1.4, plain=True,
                 slope=radial(dx, dy, d, 0.6 if d > r_px - 1.5 else 0))
        elif d > 5:
            ridge = 34.5 < d <= 36 or 15.5 < d <= 16.5
            s.px(x, y, FELT, 1.3 if ridge else -1.2 if 36 < d <= 37 or d > r_px - 4.5 else 0, 0.5 if ridge else 0)
        else:
            s.px(x, y, ALU_RIM, 1.0 if d > 3.5 else -0.4, 0.8, slope=radial(dx, dy, d, 0.4))
    n = int(T.PLATTER_D * 8)
    s = disc_surf(n, top)
    c = n / 2
    s.text("SPINWELL", c, int(c - 28), (170, 168, 176), smooth=60, f0=9)
    s.text("SW-12", c, int(c + 23), (170, 168, 176), smooth=60, f0=9)
    for i in range(-2, 3):                                  # 垫子中间一道红色点缀
        s.set(int(c) + i * 3, int(c + 31), (196, 60, 52), 60, 9, 0.1)

    def ledge(s2, x, y, dx, dy, d):
        if TOP_R * 8 - 2 < d <= PR * 8 * (1 + COS16) / 2:
            s2.px(x, y, ALU_RIM, 1.0 if d > PR * 8 - 1.5 else -0.4, plain=True, slope=radial(dx, dy, d, 0.3))
    lg = disc_surf(n, ledge)

    if full:
        ring(k, 0, 0, 0, 0.2, PR - 0.3, k["under"], "platter")
    ring(k, 0, 0, 0.2, 0.825, PR, k["strobe"], "platter")
    ring(k, 0, 0, 0.825, T.PLATTER_H, TOP_R, k["chamfer"], "platter")
    plane(k, 0, 0.825, 0, PR, ("ledge", [0, 0, T.PLATTER_D, T.PLATTER_D]), "platter")
    plane(k, 0, T.PLATTER_H, 0, PR, ("mat", [0, 0, T.PLATTER_D, T.PLATTER_D]), "platter")
    return k.els, {**k.tex, "mat": s, "ledge": lg}


def spindle_elements():
    k = K.Kit(128, "spin")
    k.star((0, 0), "y", T.PLATTER_H, T.PLATTER_H + 0.55, 0.23, "chrome_nut", "chrome_v", "spindle")
    k.star((0, 0), "y", T.PLATTER_H + 0.55, T.PLATTER_H + 0.75, 0.13, "chrome_dome", "chrome_v", "spindle")
    return k.els, k.tex


# ------------------------------------------------------------------ 唱片与标签层
GAPS = (23, 31)                                             # 曲目间的宽光带


def _groove(d):
    """离中心 d 像素处：(色阶, 光滑度增减, 径向坡度)。三像素一组纹路：坡 → 坡 → 脊。"""
    if d > 40.6:
        return (1.8 if d <= 41.4 else 0.4), 20, 0.7         # 外缘加厚边
    if d > 39:
        return -0.2, 30, 0                                  # 引入段
    if any(g - 0.9 < d <= g + 0.9 for g in GAPS):
        return 0.9, 38, 0
    if d <= 17.5:
        return -0.3, 34, 0                                  # 标签外的无纹区
    m = int(d) % 3
    return ((-0.9, -62, -0.55), (0.0, -30, 0.55), (0.9, 16, 0.0))[m]


def disc_elements():
    k = K.Kit(128, "disc")
    k.add("edge", 18, 2, lambda s, x, y: [s.px(x + i, y + j, VINYL, 2.4 if j == 0 else 0.2, plain=True, slope=(0, -0.5 if j == 0 else 0.3))
                                          for i in range(18) for j in range(2)])

    def top(s, x, y, dx, dy, d):
        if d > RR * 8:
            return
        if d <= 14:
            if d <= 1.5:
                s.px(x, y, K.HOLE, -1)
            else:
                s.px(x, y, LABEL, -1.4 if d > 13 else 0, slope=radial(dx, dy, d, 0.12))
            return
        tone, ds, sl = _groove(d)
        ang = math.degrees(math.atan2(dy, dx))
        wedge = min(abs((ang - a + 180) % 360 - 180) for a in (-140, 40))      # 领结形反光
        if d > 17.5 and d <= 40.6:
            tone += 2.0 if wedge < 7 else 1.1 if wedge < 16 else 0.4 if wedge < 25 else 0
        s.px(x, y, VINYL, tone, ds=ds, slope=radial(dx, dy, d, sl))
    s = disc_surf(int(T.RECORD_D * 8), top)
    y0, y1 = T.PLATTER_H, T.PLATTER_H + T.RECORD_H
    ring(k, 0, 0, y0, y1, RR, k["edge"], "record")
    plane(k, 0, y1, 0, RR, ("vinyl", [0, 0, T.RECORD_D, T.RECORD_D]), "record")
    return k.els, {**k.tex, "vinyl": s}


def label_elements():
    lim = T.SPIN_LIMIT * 8

    def paint(s, x, y, dx, dy, d):
        if d > lim:
            return
        if d <= 14:
            if d <= 1.5:
                return                                      # 轴孔：露出下面
            if d > 13:
                s.px(x, y, GOLD, 0.4, slope=radial(dx, dy, d, 0.3))
            elif -10.5 <= dy <= -3.5 and abs(dx) <= 9.5:     # 米白印字条（只在上半边：不对称）
                s.px(x, y, CREAM, -0.6 if dy > -4.5 else 0)
            elif 8 < d <= 9 and dy > 0:
                s.px(x, y, LABEL, 1.6)
            else:
                s.px(x, y, LABEL, 0.8 if d > 12 else 0)
        elif d > 17.5:
            ang = math.degrees(math.atan2(dy, dx))
            if -95 <= ang <= -85:                            # 一道随唱片转的反光
                tone, ds, sl = _groove(d)
                s.px(x, y, VINYL, tone + (1.3 if -92 <= ang <= -88 else 0.7), ds=ds, slope=radial(dx, dy, d, sl))
    n = int(T.RECORD_D * 8)
    s = disc_surf(n, paint)
    c = n / 2
    s.text("RIFF", c, int(c) - 9, (60, 30, 30), smooth=96)
    s.text("33", c - 1, int(c) + 3, T.STRIPE, smooth=96)
    k = K.Kit(128, "labelkit")
    plane(k, 0, T.PLATTER_H + T.RECORD_H + 0.05, 0, RR, ("label", [0, 0, T.RECORD_D, T.RECORD_D]), "label")
    return k.els, {"label": s}


# ------------------------------------------------------------------ 唱臂
TUBE_Y = 2.32                                               # 臂管下沿（唱片顶面上约 1 单位）
ARM_PATH = [(0.0, 0.7), (0.0, -1.6), (-0.75, -3.41), (-0.75, -5.6), (-0.4, -6.445), (-0.4, -7.03)]   # S 形臂管折线 (x, z)


def _tube_textures(k):
    def side(s, x, y):
        for i in range(24):
            for j in range(3):
                s.px(x + i, y + j, K.CHROME, (2.4, 0.2, -1.8)[j], plain=True, slope=(0, (j - 1) * 0.7))
    k.add("tube_side", 24, 3, side)

    def top(s, x, y):
        for i in range(3):
            for j in range(24):
                s.px(x + i, y + j, K.CHROME, (-0.4, 2.6, 0.2)[i], plain=True, slope=((i - 1) * 0.7, 0))
    k.add("tube_top", 3, 24, top)


def arm_elements(full=True):
    """坐标以唱臂转轴、台面为原点；静止朝前 −z。针尖在 (0, ·, −ARM_LEN)。"""
    k = K.Kit(128, "arm")
    _tube_textures(k)
    k.add("shell_top", 8, 12, lambda s, x, y: [s.px(x + i, y + j, K.BLACK_PLASTIC, 1.8 if i == 0 or j == 0 else -0.6 if i == 7 else
                                                       (1.0 if j in (8, 10) and 2 <= i <= 5 else 0.2)) for i in range(8) for j in range(12)])
    k.add("cart", 8, 6, lambda s, x, y: s.panel(x, y, x + 8, y + 6, CART, 0, 0, 1.6, -1.6))
    k.add("cart_nose", 6, 6, lambda s, x, y: [s.px(x + i, y + j, WHITE if j == 2 else CART, 0.6 if j < 2 else -0.6) for i in range(6) for j in range(6)])

    def dial(s, x, y):                                      # 配重刻度盘：银面 + 几条刻线 + 零位红点
        for i in range(12):
            for j in range(12):
                d = math.hypot(i - 5.5, j - 5.5)
                s.px(x + i, y + j, K.CHROME, 1.4 if d > 4.4 else 0.2)
        for i, j in ((2, 3), (9, 3), (1, 6), (10, 6), (3, 9), (8, 9)):
            s.set(x + i, y + j, (40, 38, 46), 120)
        s.set(x + 5, y + 1, (210, 50, 40))
        s.set(x + 6, y + 1, (210, 50, 40))
    k.add("dial", 12, 12, dial)

    def dial_rim(s, x, y):
        for i in range(12):
            for j in range(3):
                s.px(x + i, y + j, K.CHROME if i % 3 else K.BLACK_PLASTIC, 1.6 - j)
    k.add("dial_rim", 12, 3, dial_rim)
    k.add("weight_side", 12, 10, lambda s, x, y: [s.px(x + a, y + b, K.KNURL if b in (6, 7, 8) else K.BLACK_PLASTIC, 1.6 if b == 1 else 0.6)
                                                  for a in range(12) for b in range(10)])
    # 万向节
    k.oct((0, 0), "y", 0.5, 1.0, 0.95, "chrome_nut", "chrome_v", "arm_gimbal")
    k.star((0, 0), "y", 1.0, 1.85, 0.34, "chrome_flat", "chrome_v", "arm_post")
    k.box(-0.75, 1.85, -0.3, 0.75, 2.08, 0.3, faces_all(k["dark_cap"]), "arm_gimbal")
    for sx in (-1, 1):
        a, b = sorted((sx * 0.45, sx * 0.72))
        k.box(a, 2.08, -0.28, b, 2.78, 0.28, {**faces_all(k["chrome_v"]), "up": k["chrome_nut"]}, "arm_gimbal")
        a, b = sorted((sx * 0.72, sx * 0.86))
        k.box(a, 2.4, -0.14, b, 2.68, 0.14, faces_all(k["brass_top"], Gr.ALL6), "arm_gimbal")
    # S 形臂管
    u = k["tube_side"]
    for n, ((x0, z0), (x1, z1)) in enumerate(zip(ARM_PATH, ARM_PATH[1:])):
        length = math.hypot(x1 - x0, z1 - z0)
        ang = 0 if x0 == x1 else (22.5 if x1 < x0 else -22.5)
        rot = (ang, "y", (x0, TUBE_Y, z0)) if ang else None
        e = 0.012 * (n % 2)                                 # 接头处错开一点，免得共面
        k.box(x0 - 0.18, TUBE_Y + e, z0 - length, x0 + 0.18, TUBE_Y + 0.36 - e, z0,
              {"up": k["tube_top"], "down": k["tube_top"], "east": u, "west": u, "north": k["chrome_nut"], "south": k["chrome_nut"]}, "arm_tube", rot)
    # 配重：刻度盘 + 配重体 + 尾栓
    k.oct((0, TUBE_Y + 0.18), "z", 0.72, 1.02, 0.74, "dial", "dial_rim", "counterweight_ring")
    k.oct((0, TUBE_Y + 0.18), "z", 1.02, 2.2, 0.68, "dark_cap", "weight_side", "counterweight", back=True)
    k.star((0, TUBE_Y + 0.18), "z", 2.2, 2.45, 0.28, "chrome_dome", "chrome_v", "counterweight_ring")
    # 唱头壳（绕接头转 −22.5°，针尖正好回到 (0, −8)）
    jx, jz = ARM_PATH[-1]
    tip = math.hypot(jx, -T.ARM_LEN - jz)                   # 接头到针尖
    rot = (-22.5, "y", (jx, TUBE_Y, jz))
    k.star((jx, TUBE_Y + 0.18), "z", jz - 0.12, jz + 0.22, 0.24, "chrome_nut", "chrome_v", "arm_collar")
    k.box(jx - 0.4, TUBE_Y - 0.04, jz - tip - 0.3, jx + 0.4, TUBE_Y + 0.24, jz - 0.1,
          {"up": k["shell_top"], "down": k["dark_top"], **side_faces(k["dark_side"], CARDINAL)}, "headshell", rot)
    k.box(jx - 0.72, TUBE_Y + 0.02, jz - tip + 0.2, jx - 0.4, TUBE_Y + 0.14, jz - tip + 0.34,
          faces_all(k["chrome_nut"], Gr.ALL6), "finger_lift", rot)
    k.box(jx - 0.3, 1.72, jz - tip - 0.18, jx + 0.3, TUBE_Y - 0.04, jz - tip + 0.55,
          {"north": k["cart_nose"], "south": k["cart"], "east": k["cart"], "west": k["cart"], "down": k["cart"]}, "cartridge", rot)
    k.box(jx - 0.08, T.PLATTER_H + T.RECORD_H + 0.05, jz - tip - 0.06, jx + 0.08, 1.72, jz - tip + 0.1,
          faces_all(k["chrome_nut"], CARDINAL), "stylus", rot)
    return k.els, k.tex


# ------------------------------------------------------------------ 底座贴图
def _q(x, z):
    """台面贴图像素：u = 16 − x，v = 后沿 − z（从正面看的俯视图，上 = 后）。"""
    return int(round((16 - x) * 8)), int(round((ZB - z) * 8))


def _rect_px(x0, x1, z0, z1):
    a, b = _q(x1, z1)
    c, d = _q(x0, z0)
    return a, b, c, d


def _round_shadow(s, x, z, r, steps=1.6, grow=2.5):
    u, v = _q(x, z)
    R = r * 8 + grow
    for j in range(int(v - R) - 1, int(v + R) + 3):
        for i in range(int(u - R) - 1, int(u + R) + 3):
            d = math.hypot(i + 0.5 - u, j - 0.5 - v)
            if d < R:
                s.shade(i, j, i + 1, j + 1, steps if d < R - 1.2 else steps * 0.45, 170)


def plate_surf():
    s = S.Surf(128, ppu=8)
    a, b, c, d = _rect_px(0.25, 15.75, 1.75, 13.75)
    for v in range(b, d):
        for u in range(a, c):
            s.px(u, v, PLATE, 0)
    for u in range(a, c):
        s.px(u, b, PLATE_EDGE, 1.8, slope=(0, -0.7), plain=True)
        s.px(u, d - 1, PLATE_EDGE, -0.6, slope=(0, 0.7), plain=True)
    for v in range(b, d):
        s.px(a, v, PLATE_EDGE, 1.0, slope=(-0.7, 0), plain=True)
        s.px(c - 1, v, PLATE_EDGE, -0.8, slope=(0.7, 0), plain=True)
    # 唱盘下的接触阴影 + 轴承圈
    _round_shadow(s, CX, CZ, PR, 1.5, 2.5)
    # 各个凸起件的影子
    _round_shadow(s, PX_, PZ_, 1.6)
    _round_shadow(s, ADAPTER[0], ADAPTER[1], 0.8)
    _round_shadow(s, 1.0, 12.625, 0.55)
    _round_shadow(s, LAMP[0], LAMP[1], 0.45)
    _round_shadow(s, TARGET[0], TARGET[1], 0.35)
    for x0, x1, z0, z1 in (START, KEY33, KEY45, (1.5, 2.0, 5.65, 6.15), (0.5, 1.0, 8.4, 9.0)):
        s.drop(*_rect_px(x0, x1, z0, z1), reach=2, steps=1.4)
    # 四角螺丝
    for x, z in ((0.85, 13.15), (15.15, 13.15), (15.15, 8.0), (0.85, 7.625)):
        u, v = _q(x, z)
        s.disc(u, v, 2.6, K.CHROME, 0.6, 0.5, edge=(0.9, -1.6))
        s.set(u - 1, v - 1, INK, 120)
        s.set(u, v, INK, 120)
    # 变速：凹槽、两边刻度、数字
    pu0, pv0, pu1, pv1 = _rect_px(*PITCH)
    s.panel(pu0, pv0 - 1, pu1, pv1 + 1, K.BLACK_PLASTIC, -0.8, -0.4, lo=1.6, hi=-1.6)
    for n in range(9):
        v = pv0 + 2 + round(n * (pv1 - pv0 - 5) / 8)
        for i in range(3 if n % 4 == 0 else 2):
            s.set(pu0 - 2 - i, v, INK, 120)
    for i in range(5):                                      # 零位：一条长线
        s.set(pu0 - 2 - i, (pv0 + pv1) // 2, (196, 60, 52), 120)
    # 45 适配器的凹座
    u, v = _q(*ADAPTER)
    s.disc(u, v, 8.2, K.STEEL, -1.8, -0.6, edge=(1.2, 0.6))
    # 抗滑刻度
    u, v = _q(1.0, 12.625)
    for n in range(7):
        a_ = math.radians(150 + n * 40)
        s.set(int(u + 7 * math.cos(a_)), int(v + 7 * math.sin(a_)), INK, 120)
    return s


def body_surfs():
    """底座四面（高 BODY_TOP − 0.5）：正面印品牌型号，背面印插口名，侧面一道扣手槽。"""
    h = int(round((BODY_TOP - 0.5) * 8))

    def base(w):
        s = S.Surf(128, ppu=8)
        for v in range(h):
            for u in range(w):
                t = 1.6 if v == 0 else -1.6 if v == h - 1 else -0.8 if v >= h - 3 else 0
                s.px(u, v, BODY, t, plain=v == 0 or v >= h - 3, slope=(0, -0.6 if v == 0 else 0.6 if v >= h - 3 else 0))
        return s
    front, back, side = base(128), base(128), base(100)
    for u in range(2, 126):                                             # 正面镀铬腰线
        front.px(u, 2, K.CHROME, 1.2, 0.6, plain=True, slope=(0, -0.3))
        front.px(u, 3, K.BLACK_PLASTIC, -0.8, -0.2, plain=True)
    front.text("SPINWELL", 71, 7, PALE, scale=2, z=0.5, smooth=210, f0=40)
    front.text("SW-12", 116, 8, (206, 170, 92), z=0.5, smooth=210, f0=40)
    for (x0, x1, _, _), t in ((KEY33, "33"), (KEY45, "45")):
        front.text(t, round((16 - (x0 + x1) / 2) * 8), 11, PALE, z=0.3)
    for x, t in ((4.375, "PHONO"), (6.75, "GND"), (12.5, "AC IN")):
        back.text(t, int(x * 8), 3, PALE, z=0.3)
    for x, t in ((3.75, "L"), (5.0, "R")):
        back.text(t, int(x * 8), h - 7, PALE, z=0.3)
    for u in range(22, 78):
        for v, t in ((7, -2.4), (8, -1.8), (9, -1.2), (10, 1.8)):
            side.px(u, v, BODY_LINE, t, -0.8 if v < 10 else 0.2, plain=True)
    return front, back, side, h / 8


# ------------------------------------------------------------------ 底座与台面零件
def deck_elements(item=False):
    k = K.Kit(128, "deck")
    plate = plate_surf()
    front, back, side, bh = body_surfs()
    k.add("edge_h", 16, 2, lambda s, x, y: [s.px(x + i, y + j, PLATE_EDGE, 1.6 - j * 2.2, plain=True, slope=(0, -0.6)) for i in range(16) for j in range(2)])
    k.add("ledge", 8, 8, lambda s, x, y: s.rect(x, y, x + 8, y + 8, BODY_LINE, 0.6))
    k.add("start_top", 10, 11, lambda s, x, y: (s.panel(x, y, x + 10, y + 11, K.ALU, 0, 0.8), [s.rect(x + 2, y + b, x + 8, y + b + 1, K.ALU, -1.2, -0.4, plain=True) for b in (3, 5, 7)]))
    for t in ("33", "45"):
        def cap(s, x, y, t=t):
            s.rect(x, y, x + 8, y + 5, K.ALU, 1.2)
            s.text(t, x + 4, y, (24, 24, 28), z=0.2)
        k.add("key" + t, 8, 5, cap)
    k.add("bezel", 12, 4, lambda s, x, y: s.panel(x, y, x + 12, y + 4, K.BLACK_PLASTIC, 0, 0.4))
    k.add("scale", 8, 4, lambda s, x, y: (s.rect(x, y, x + 8, y + 4, K.ALU, 1.6), s.rect(x, y + 1, x + 8, y + 2, K.BLACK_PLASTIC, -1)))
    def adapter(s, x, y, dx, dy, d):                        # 45 转适配器：外圈、三道凹槽、中心轴孔
        a = math.degrees(math.atan2(dy, dx)) % 120
        if d <= 1.6:
            s.px(x, y, K.HOLE, -0.5, -1)
        elif 2.8 < d <= 4.6 and 20 < a < 100:
            s.px(x, y, K.ALU, -1.4, -0.4)
        else:
            s.px(x, y, K.ALU, 2.2 if d > 5.2 else 1.0, slope=radial(dx, dy, d, 0.5 if d > 5.2 else 0))
    round_top(k, "adapter_top", 0.8, adapter)
    k.add("red", 6, 6, lambda s, x, y: s.panel(x, y, x + 6, y + 6, RED, 0, 0))
    k.add("white", 6, 6, lambda s, x, y: s.panel(x, y, x + 6, y + 6, WHITE, 0, -0.6))
    k.jack_face()

    # 减震脚：橡胶垫 + 镀铬调节环
    for fx in (1.5, 14.5):
        for fz in (3.0, 12.5):
            if not item:
                k.star((fx, fz), "y", 0, 0.3, 0.85, "rubber", "rubber_side", "foot")
                k.star((fx, fz), "y", 0.3, 0.5, 0.68, "chrome_flat", "chrome_v", "foot")
            else:
                k.star((fx, fz), "y", 0, 0.5, 0.8, "rubber", "rubber_side", "foot")

    # 三层台阶：机身 → 倒角 → 拉丝铝面板
    ew = 12.5
    k.box(0, 0.5, ZF, 16, BODY_TOP, ZB, {"north": ("front", [0, 0, 16, bh]), "south": ("back", [0, 0, 16, bh]),
                                          "east": ("flank", [0, 0, ew, bh]), "west": ("flank", [0, 0, ew, bh]),
                                          "up": k["ledge"], "down": k["hole"]}, "plinth")
    k.box(0.125, BODY_TOP, ZF + 0.125, 15.875, BODY_TOP + 0.15, ZB - 0.125, side_faces(k["edge_h"], CARDINAL) | {"up": k["ledge"]}, "plinth_bevel")
    k.box(0.25, BODY_TOP + 0.15, 1.75, 15.75, DECK, 13.75,
          {"up": ("top", [0.25, 0.25, 15.75, 12.25], 180), **side_faces(k["edge_h"], CARDINAL)}, "top_plate")

    def key(rect, hgt, top, rot=0, name="key"):
        x0, x1, z0, z1 = rect
        k.box(x0 - 0.0625, DECK, z0 - 0.0625, x1 + 0.0625, DECK + 0.1, z1 + 0.0625, faces_all(k["bezel"]), "key_bezel")
        u = k[top]
        k.box(x0, DECK + 0.1, z0, x1, DECK + hgt, z1, {"up": (u[0], u[1], 180), **side_faces(k["chrome_v"], CARDINAL)}, name)

    key(START, 0.45, "start_top", name="key_start")
    key(KEY33, 0.3, "key33", name="key_33")
    key(KEY45, 0.3, "key45", name="key_45")

    # 变速推子帽
    zc = (PITCH[2] + PITCH[3]) / 2
    k.box(0.3, DECK, zc - 0.35, 1.2, DECK + 0.25, zc + 0.35, {"up": k["dark_cap"], **side_faces(k["dark_side"], CARDINAL)}, "pitch_cap")
    k.box(0.4, DECK + 0.25, zc - 0.22, 1.1, DECK + 0.75, zc + 0.22, {"up": k["scale"], **side_faces(k["chrome_v"], CARDINAL)}, "pitch_cap")

    # 唱臂座：铝盘 + 黑色高度环
    k.add("strip_alu", 5, 2, lambda s, x, y: [s.px(x + i, y + j, K.CHROME, 0.8 - 2.0 * j, plain=True) for i in range(5) for j in range(2)])
    k.add("strip_dark", 4, 2, lambda s, x, y: [s.px(x + i, y + j, K.KNURL, 0.6 - j) for i in range(4) for j in range(2)])
    base_top = round_top(k, "base_top", 1.6, lambda s, x, y, dx, dy, d: s.px(x, y, K.ALU, 1.8 if d > 11.6 else -1.2 if 10.2 < d <= 11.6 else 0.8,
                                                                             slope=radial(dx, dy, d, 0.5 if d > 11.6 else 0)))
    height_top = round_top(k, "height_top", 1.2, lambda s, x, y, dx, dy, d: s.px(x, y, K.BLACK_PLASTIC if d <= 8.2 else K.CHROME, 0.4 if d <= 8.2 else 1.0,
                                                                                 slope=radial(dx, dy, d, 0.4 if d > 8.2 else 0)))
    cylinder(k, PX_, PZ_, DECK, DECK + 0.25, 1.6, k["strip_alu"], base_top, "arm_base")
    cylinder(k, PX_, PZ_, DECK + 0.25, DECK + 0.5, 1.2, k["strip_dark"], height_top, "arm_base")
    # 抬臂杆
    k.star((0.75, 8.7), "y", DECK, DECK + 0.7, 0.24, "chrome_nut", "chrome_v", "cue_post")
    k.box(0.65, DECK + 0.7, 7.7, 0.85, DECK + 0.9, 8.85, faces_all(k["chrome_v"], Gr.ALL6), "cue_lever")
    k.box(0.55, DECK + 0.64, 7.25, 0.95, DECK + 0.98, 7.7, faces_all(k["dark_cap"], Gr.ALL6), "cue_tip")
    # 抗滑旋钮
    k.oct((1.0, 12.625), "y", DECK, DECK + 0.65, 0.55, "dark_cap", "knurl", "antiskate")
    k.box(0.94, DECK + 0.64, 12.625, 1.06, DECK + 0.68, 13.1, faces_all(k["ink"]), "antiskate")
    # 臂架：立柱 + 托 + 两爪（臂管静止时正好躺在里面）
    rz = PZ_ - 4.6
    rx = PX_ - 0.75
    k.star((rx, rz), "y", DECK, DECK + 2.05, 0.18, "chrome_nut", "chrome_v", "arm_rest")
    k.box(rx - 0.38, DECK + 2.05, rz - 0.2, rx + 0.38, DECK + TUBE_Y - 0.015, rz + 0.2, faces_all(k["dark_cap"], Gr.ALL6), "arm_rest")
    for sx in (-1, 1):
        a, b = sorted((rx + sx * 0.22, rx + sx * 0.38))
        k.box(a, DECK + TUBE_Y - 0.015, rz - 0.19, b, DECK + TUBE_Y + 0.3, rz + 0.19, faces_all(k["dark_cap"]), "arm_rest")
    # 频闪灯：底圈 + 顶盖（灯罩在 deck_power 部件里）
    k.oct(LAMP, "y", DECK, DECK + 0.4, 0.5, "chrome_nut", "chrome_v", "lamp_collar")
    k.star(LAMP, "y", DECK + 0.95, DECK + 1.15, 0.4, "chrome_dome", "chrome_v", "lamp_cap")
    # 唱针照明灯：短柱 + 罩帽
    tx, tz = TARGET
    k.star((tx, tz), "y", DECK, DECK + 0.6, 0.26, "chrome_nut", "chrome_v", "target_light")
    k.oct((tx + 0.08, tz + 0.08), "y", DECK + 0.95, DECK + 1.12, 0.45, "chrome_dome", "chrome_v", "target_light")
    k.box(tx - 0.3, DECK + 0.6, tz - 0.3, tx - 0.12, DECK + 0.95, tz + 0.3, faces_all(k["chrome_v"], Gr.ALL6), "target_light")
    # 45 转适配器
    cylinder(k, ADAPTER[0], ADAPTER[1], DECK, DECK + 0.6, 0.8, k["strip_alu"], k["adapter_top"], "adapter")

    # 背面：防尘盖铰链座、唱头输出 RCA、接地柱、电源口
    for hx in (0.5, 14.0):
        k.box(hx, BODY_TOP - 0.7, ZB, hx + 1.5, BODY_TOP, ZB + 0.3, faces_all(k["dark_side"], Gr.ALL6), "hinge")
        k.box(hx + 0.4, BODY_TOP, ZB - 0.2, hx + 1.1, BODY_TOP + 0.55, ZB + 0.2, faces_all(k["chrome_v"], Gr.ALL6), "hinge")
    for x, col in ((3.75, "white"), (5.0, "red")):
        k.star((x, 1.95), "z", ZB, ZB + 0.25, 0.42, "chrome_flat", "chrome_v", "rca")
        k.box(x - 0.2, 1.75, ZB + 0.25, x + 0.2, 2.15, ZB + 0.55, {**side_faces(k[col]), "south": k["jack_face"]}, "rca")
    k.star((6.75, 1.95), "z", ZB, ZB + 0.3, 0.3, "brass_top", "brass_side", "ground_post")
    k.star((6.75, 1.95), "z", ZB + 0.3, ZB + 0.55, 0.18, "brass_top", "brass_side", "ground_post")
    k.box(11.75, 1.1, ZB, 13.25, 2.15, ZB + 0.15, {**side_faces(k["dark_side"]), "south": k["dark_top"]}, "power_inlet")
    k.box(12.05, 1.35, ZB + 0.15, 12.95, 1.9, ZB + 0.17, {"south": k["hole"]}, "power_inlet")
    return k.els, {**k.tex, "top": plate, "front": front, "back": back, "flank": side}


# ------------------------------------------------------------------ 灯（deck_power_on / off）
def _lamp_surf(on):
    """频闪灯灯罩（整张同一自发光值：亮 200、灭 255）。竖向玻璃棱。"""
    s = S.Surf(32, ppu=8)
    if on:
        mat = S.Mat(None, 214, 12, colors=[(150, 40, 14), (206, 62, 20), (240, 90, 30), (255, 118, 48), (255, 158, 80), (255, 204, 130), (255, 236, 190)])
    else:
        mat = S.Mat((74, 30, 22), 230, 12)
    for y in range(32):
        for x in range(32):
            i = x % 4
            s.px(x, y, mat, (2.2, 0.8, 0.0, -1.2)[i] if on else (1.8, 0.2, -0.4, -1.2)[i], emit=200 if on else 255)
    return s


def lamp_elements(on, plate):
    k = K.Kit(128, "lampkit")
    tex = {"lamp": _lamp_surf(on)}
    lens = ("lamp", [0, 0, 0.75, 0.625])
    for n, (a, b) in enumerate(((0.37, 0.22), (0.22, 0.37))):       # 灯罩：两只十字相叠
        k.box(LAMP[0] - a, DECK + 0.4, LAMP[1] - b, LAMP[0] + a, DECK + 0.95 - n * 0.012, LAMP[1] + b, faces_all(lens), "power_lamp")

    led = {c: K.led_atlas(c, on) for c in (ORANGE, GREEN, AMBER)}            # 指示灯：亮 / 灭各一套
    keys = {ORANGE: "led_o", GREEN: "led_g", AMBER: "led_a"}
    for c, a in led.items():
        tex[keys[c]] = a.s

    def bulb(c):
        return (keys[c], led[c]["lamp"][1])

    def add_led(x0, y0, z0, x1, y1, z1, c, name):
        k.box(x0, y0, z0, x1, y1, z1, faces_all(bulb(c), Gr.ALL6), name)

    # 33 灯亮、45 灯永远暗（唱盘按 33⅓ 转）
    dark = K.led_atlas(ORANGE, False)
    tex["led_d"] = dark.s
    for (x0, x1, _, _), ref, name in ((KEY33, bulb(ORANGE), "led_33"), (KEY45, ("led_d", dark["lamp"][1]), "led_45")):
        m = (x0 + x1) / 2
        k.box(m - 0.25, 2.62, ZF - 0.1, m + 0.25, 2.87, ZF, faces_all(ref, Gr.ALL6), name)
    zc = (PITCH[2] + PITCH[3]) / 2
    add_led(1.45, DECK, zc - 0.2, 1.8, DECK + 0.18, zc + 0.2, GREEN, "led_pitch")
    tx, tz = TARGET
    add_led(tx - 0.1, DECK + 0.72, tz - 0.05, tx + 0.3, DECK + 0.949, tz + 0.35, AMBER, "led_target")

    if on:
        # 频闪灯打在台面上的光、打在唱盘侧面上的频闪点
        # (半径比例, 染色, 明暗)：整片按满亮度画，所以越往外要暗一点、但保持橙色，夜里才像光慢慢散掉
        HALO = ((0.26, 1.0, 1.0), (0.40, 0.92, 0.97), (0.54, 0.84, 0.92), (0.68, 0.78, 0.86), (0.82, 0.74, 0.78))
        def halo(s, x, y, cx, cz, r, col, strength):
            u, v = _q(cx, cz)
            R = int(r * 8)
            for j in range(2 * R):
                for i in range(2 * R):
                    pu, pv = u - R + i, v - R + j
                    d = math.hypot(i + 0.5 - R, j + 0.5 - R)
                    if d >= R * HALO[-1][0] or not (0 <= pu < 128 and 0 <= pv < 128) or plate.rgb[pv * 128 + pu] is None:
                        continue
                    if math.hypot((16 - (pu + 0.5) / 8) - CX, (ZB - (pv + 0.5) / 8) - CZ) < PR:     # 唱盘底下不照
                        continue
                    if d >= R * 0.68 and (i + j) % 2:      # 最外一圈隔点画，露出下面的台面
                        continue
                    a, b = pv * 128 + pu, (y + j) * s.w + x + i
                    f, dim = next((strength * v, m) for t, v, m in HALO if d < R * t)
                    s.rgb[b] = S.mix((0, 0, 0), S.mix(plate.rgb[a], col, f), dim)
                    s.z[b], s.slope[b], s.ao[b] = plate.z[a], plate.slope[a], plate.ao[a]
                    s.spec[b] = (plate.spec[a][0], 12, 0, int(60 * f * dim))
        spill = K.Kit(128, "spill")
        spots = (("strobe_spill", LAMP, 1.6, ORANGE, 0.72), ("target_spill", (tx + 0.25, tz + 0.25), 1.0, AMBER, 0.6))
        for n, (name, (cx, cz), r, col, f) in enumerate(spots):
            R = int(r * 8)
            spill.add(name, 2 * R, 2 * R, lambda s, x, y: halo(s, x, y, cx, cz, r, col, f))
            u, v = _q(cx, cz)
            x1, z1 = 16 - (u - R) / 8, ZB - (v - R) / 8
            uv = spill[name]
            k.box(x1 - 2 * R / 8, DECK + 0.015 + 0.001 * n, z1 - 2 * R / 8, x1, DECK + 0.015 + 0.001 * n, z1, {"up": (uv[0], uv[1], 180)}, name)
        _strobe_strip(spill, "lit", True)
        a, b = PR * COS16 + 0.016, PR * SIN16
        k.box(CX + a, DECK + 0.2, CZ - b, CX + a, DECK + 0.825, CZ + b, {"east": spill["lit"]}, "strobe_rim", (22.5, "y", (CX, DECK, CZ)))
        tex["spill"] = spill.s
        for e in k.els:
            e["neoforge_data"] = {"block_light": 15, "sky_light": 15}
    tex.update(k.tex)
    return k.els, tex


# ------------------------------------------------------------------ 写盘
def _write(tex):
    return {k: S.write(v, Gr.TEX_DIR, f"{Gr.MOD}:item/gear/gen") for k, v in tex.items()}


def _trim(els, tex):
    """只写元素真正引用到的贴图。"""
    keys = {f["texture"][1:] for e in els for f in e["faces"].values()}
    return {k: v for k, v in tex.items() if k in keys}


def _part(name, els, tex):
    Gr.write_part(name, els, _write(_trim(els, tex)))


def _move(els, d):
    return [Gr._translate(e, d) for e in els]


def record_player():
    import gen_compact as GC                                 # 只借用物品模型 / 部件坐标的写法
    platter, ptex = platter_elements()
    _part("turntable_platter", platter, ptex)
    _part("turntable_spindle", *spindle_elements())
    _part("turntable_disc", *disc_elements())
    _part("turntable_label", *label_elements())
    arm, atex = arm_elements()
    _part("tonearm", arm, atex)

    els, tex = deck_elements()
    plate = tex["top"]
    for on in (True, False):
        _part(f"deck_power_{'on' if on else 'off'}", *lamp_elements(on, plate))
    lamps = [({"playing": True}, "part/deck_power_on"), ({"playing": False}, "part/deck_power_off")]
    Gr.write_multiblock(PLAYER_ID, GC.ONE, els, _write(_trim(els, tex)), parts=lamps, state_cells=STATES)

    # 物品：底座 + 唱盘 + 唱臂 + 灭着的灯（≤120 元素，唱盘、脚用简化版）
    base, btex = deck_elements(item=True)
    skip = ("key_bezel", "ground_post", "power_inlet", "rca", "cue_tip", "hinge")
    base = [e for e in base if e.get("name") not in skip]
    iplat, iptex = platter_elements(full=False)
    off, otex = lamp_elements(False, plate)
    off = [e for e in off if e.get("name") == "power_lamp"]
    iarm = [e for e in arm if e.get("name") not in ("finger_lift", "arm_collar")]
    els_i = (base + _move(iplat, (CX, DECK, CZ)) + _move(iarm, (PX_, DECK, PZ_)) + off)
    GC._item(PLAYER_ID, els_i, _write(_trim(els_i, {**btex, **iptex, **atex, **otex})))

    data = T.parts_data()
    data.update({"frame": "north-facing block coordinates in 1/16 block; the single cell spans y 0..16",
                 "platterCenter": [CX, DECK, CZ], "armPivot": [PX_, DECK, PZ_]})
    GC._parts_json(PLAYER_ID, data)
