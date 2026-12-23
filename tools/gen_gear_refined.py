#!/usr/bin/env python3
"""
设备精修（试点）：效果器两种外壳、英式箱头与 4×12 箱体、无线接收器。由 gen_gear.main() 调用，顶替同 id 的旧生成函数。
操作界面（panels/*.txt）仍用同一张顶面 / 正面贴图，旋钮位置与模型一致。
"""
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import gear as Gr, gearkit as K, surface as S  # noqa: E402
from models.luthier import _sub, side_faces  # noqa: E402

X0, X1, Z0, Z1, H = 4.0, 12.0, 1.5, 14.5, 3.0          # 效果器外形包络（与旧模型一致）
W, D = X1 - X0, Z1 - Z0

# ------------------------------------------------------------------ 效果器：外壳布局是数据
# shell：每层 (x0, z0, x1, z1, y0, y1)，第一层带丝印面（名字 enclosure）；同一张顶面贴图按位置贴到每一层
LAYOUTS = {
    # 压铸盒：四角收圆（两只盒子错开），顶板再收一圈
    "cast_box": dict(shell=[(4.25, 1.75, 11.75, 14.25, 2.75, 3.0), (4.0, 2.0, 12.0, 14.0, 0.5, 2.75), (4.5, 1.5, 11.5, 14.5, 0.5, 2.75)],
                     knobs=[(10.375, 12.375), (8.0, 12.375), (5.625, 12.375)], top=3.0, led=(8.0, 10.25), text=(5.15, 6.05, 7.55), switch=("stomp", 8.0, 3.75)),
    # 两段式：后面高的控制台，前面逐级放低的踏板座 + 金属框橡胶垫
    "two_tier": dict(shell=[(4.0, 7.75, 12.0, 14.5, 0.5, 3.0), (4.0, 7.25, 12.0, 7.75, 0.5, 2.5), (4.0, 2.0, 12.0, 7.25, 0.5, 2.0), (4.5, 1.5, 11.5, 2.0, 0.5, 1.75)],
                     knobs=[(10.375, 12.5), (8.0, 12.5), (5.625, 12.5)], top=3.0, led=(8.0, 10.7), text=(4.6, None, 5.55), switch=("pad", 5.0, 2.5, 11.0, 6.75, 2.0)),
}
LAYOUTS.update({
    # 圆润的压铸盒：顶面两级收边
    "soft_box": dict(shell=[(4.5, 2.0, 11.5, 14.0, 2.875, 3.125), (4.25, 1.75, 11.75, 14.25, 2.5, 2.875), (4.0, 2.25, 12.0, 13.75, 0.5, 2.5), (4.5, 1.5, 11.5, 14.5, 0.5, 2.5)],
                     knobs=LAYOUTS["cast_box"]["knobs"], top=3.125, led=(8.0, 10.25), text=(5.15, 6.05, 7.55), switch=("stomp", 8.0, 3.75)),
    # 折边铁盒：从后往前三级放低的斜面，踏钉在最低一级
    "wedge": dict(shell=[(4.0, 9.75, 12.0, 14.25, 0.5, 3.0), (4.0, 6.25, 12.0, 9.75, 0.5, 2.75), (4.0, 1.75, 12.0, 6.25, 0.5, 2.5), (4.25, 1.5, 11.75, 1.75, 0.5, 2.25), (4.25, 14.25, 11.75, 14.5, 0.5, 2.75)],
                  knobs=LAYOUTS["cast_box"]["knobs"], top=3.0, led=(8.0, 10.5), text=(5.0, 5.85, 7.3), switch=("stomp", 8.0, 3.75), stomp_y=2.5, art_v=72),
    # 大铁盒：外翻的底边 + 直立的机身，三只大旋钮
    "flange": dict(shell=[(4.25, 1.75, 11.75, 14.25, 1.0, 3.0), (4.0, 1.5, 12.0, 14.5, 0.5, 1.0)],
                   knobs=[(10.375, 12.25), (8.0, 12.25), (5.625, 12.25)], top=3.0, led=(8.0, 10.0), text=(5.2, 6.1, 7.55), switch=("stomp", 8.0, 3.75)),
    # 后面高的控制台 + 前面低的踏钉台
    "console": dict(shell=[(4.0, 7.75, 12.0, 14.5, 0.5, 3.0), (4.0, 7.25, 12.0, 7.75, 0.5, 2.625), (4.0, 2.0, 12.0, 7.25, 0.5, 2.25), (4.5, 1.5, 11.5, 2.0, 0.5, 2.0)],
                    knobs=LAYOUTS["two_tier"]["knobs"], top=3.0, led=(8.0, 10.7), text=(4.6, None, 5.55), switch=("stomp", 8.0, 3.75), stomp_y=2.25, art_v=67),
    # 小型踏板：后半是控制区，前半整块铰链踏板压在开关上，上面铺橡胶垫，前沿一颗手拧螺丝
    "treadle": dict(shell=[(4.0, 7.5, 12.0, 14.5, 0.5, 3.0), (4.0, 1.75, 12.0, 7.5, 0.5, 1.75), (4.25, 1.5, 11.75, 1.75, 0.5, 1.5)],
                    knobs=LAYOUTS["two_tier"]["knobs"], top=3.0, led=(8.0, 10.45), text=(4.8, None, 5.75), switch=("treadle",)),
})
LAYOUTS["tuner"] = {**LAYOUTS["treadle"], "knobs": [], "screen": (5.25, 11.25, 10.75, 13.875)}
_LED_RED, _LED_BLUE, _LED_GREEN = (255, 60, 44), (70, 150, 255), (70, 232, 110)
# paint：漆的光滑度、表面纹样、纹样深浅、f0（255 = 裸金属）；knob：旋钮样式
REFINED = {
    "pedal_echolane_dl": dict(layout="cast_box", paint=dict(smooth=188, pattern=S.p_hammer, contrast=0.38), led=_LED_RED, art="echo"),
    "pedal_verdant_od": dict(layout="two_tier", paint=dict(smooth=226, pattern=S.p_flat), led=_LED_RED, art="stripe"),
    "pedal_ember_ds": dict(layout="treadle", paint=dict(smooth=214, pattern=S.p_hammer, contrast=0.25), led=_LED_RED, art="frame"),
    "pedal_halo_rv": dict(layout="soft_box", paint=dict(smooth=232, pattern=S.p_pearl, contrast=0.5, f0=26), led=_LED_BLUE, art="halo", knob="alu"),
    "pedal_squeeze_cp": dict(layout="cast_box", paint=dict(smooth=230, pattern=S.p_flat), led=_LED_RED, art="squeeze"),
    "pedal_shimmer_ch": dict(layout="soft_box", paint=dict(smooth=224, pattern=S.p_pearl, contrast=0.4, f0=20), led=_LED_BLUE, art="waves"),
    "pedal_orbit_ph": dict(layout="cast_box", paint=dict(smooth=176, pattern=S.p_hammer, contrast=0.3), led=_LED_RED, art="orbit", title="brand"),
    "pedal_funkline_aw": dict(layout="console", paint=dict(smooth=220, pattern=S.p_flat), led=_LED_GREEN, art="filter", knob="alu"),
    "pedal_gnawer_ds": dict(layout="wedge", paint=dict(smooth=92, pattern=S.p_hammer, contrast=0.5), led=_LED_RED, art="teeth"),
    "pedal_grizzly_fz": dict(layout="flange", paint=dict(smooth=182, pattern=S.p_brush_h, contrast=0.3, f0=255), led=_LED_RED, art="claws", knob="big"),
    "pedal_quietus_ng": dict(layout="cast_box", paint=dict(smooth=116, pattern=S.p_flat), led=_LED_GREEN, art="gate"),
    "pedal_truenote_tu": dict(layout="tuner", paint=dict(smooth=150, pattern=S.p_hammer, contrast=0.35), led=_LED_GREEN, art="ruler"),
}


def _art(name, w, v, lay):
    """丝印小图案：产出 (u, v, 浓淡 0–1)。u 相对顶面左边，v 是图案中线。图案讲的是这只效果器在做什么。"""
    m = w // 2
    if name == "echo":                                              # 回声：一条条变短、变稀的竖线，向两边散开
        for k, h in enumerate((7, 6, 4, 3, 2, 1)):
            for side in (-1, 1):
                for b in range(h):
                    yield m + side * (3 + k * 5) - (1 if side < 0 else 0), v - h // 2 + b, 1 if k < 4 else 0.55
    elif name == "stripe":                                          # 控制台前沿一道丝印线
        for u in range(5, w - 5):
            yield u, 52, 1
    elif name == "halo":                                            # 混响：中间一个光环，一圈圈往外散、越来越淡
        for k, (rx, ry) in enumerate(((7, 2.6), (13, 3.6), (19, 4.6), (25, 5.4))):
            for i in range(240):
                a = i * math.pi / 120
                if k == 0 or abs(math.cos(a)) > 0.62 + 0.06 * k:
                    yield int(math.floor(m + rx * math.cos(a))), int(math.floor(v + 0.5 + ry * math.sin(a))), (1, 0.85, 0.6, 0.4)[k]
    elif name == "squeeze":                                         # 压缩：两边的箭头往中间挤一道波
        for k in range(3):
            for b in range(-3, 4):
                for side in (-1, 1):
                    yield m + side * (28 - k * 6 - (3 - abs(b))) - (1 if side < 0 else 0), v + b, (0.5, 0.75, 1)[k]
        for i, h in enumerate((1, 2, 3, 3, 2, 1)):
            for b in range(-h, h + 1):
                yield m - 6 + i * 2 + (1 if i > 2 else 0), v + b, 1
    elif name == "waves":                                           # 合唱：同一条波的两份，错开一点
        for u in range(5, w - 5):
            for k, off in enumerate((0, 5)):
                y = v + 0.5 + 2.6 * math.sin((u + off) * math.pi / 9)
                yield u, int(math.floor(y)), (1, 0.45)[k]
    elif name == "orbit":                                           # 相位：行星 + 斜着的轨道，轨道上一颗小星
        for a in range(-3, 4):
            for b in range(-3, 4):
                if a * a + b * b <= 11:
                    yield m + a, v + b, 1
        for i in range(300):
            a = i * math.pi / 150
            x, y = 19 * math.cos(a), 2.4 * math.sin(a)
            x, y = x, y - x * 0.13
            if not (math.sin(a) < 0 and abs(x) < 6):
                yield int(round(m + x)), int(round(v + y)), 0.9
        for a, b in ((0, 0), (1, 0), (0, 1), (1, 1)):
            yield m + 21 + a, v - 5 + b, 1
    elif name == "filter":                                          # 自动哇音：滤波器的共振峰随力度扫过去，三个峰由淡到浓
        for k, c in enumerate((-14, 0, 14)):
            for u in range(5, w - 5):
                d = (u - m - c) / 3.4
                y = v + 3 - 6.5 / (1 + d * d)
                if k == 2 or abs(d) < 3:
                    yield u, int(round(y)), (0.35, 0.6, 1)[k]
    elif name == "teeth":                                           # 失真：上下两排咬合的尖牙
        for u in range(6, w - 6):
            k = abs((u - 6) % 8 - 4)
            for b in range(0, 4 - k + 1 if k < 4 else 0):
                yield u, v - 4 + b, 1
            k = abs((u - 2) % 8 - 4)
            for b in range(0, 4 - k + 1 if k < 4 else 0):
                yield u, v + 4 - b, 1
    elif name == "claws":                                           # 法兹：四道爪痕，中间粗两头尖
        for k in range(4):
            for i in range(11):
                wd = 1 if i in (0, 1, 9, 10) else 2 if i in (2, 8) else 3
                for a in range(wd):
                    yield m - 21 + k * 12 + 7 - i * 7 // 10 + a - wd // 2, v - 5 + i, 1
    elif name == "gate":                                            # 降噪：左边吵闹的波形，过了闸门变成一条直线
        for i, h in enumerate((2, 4, 1, 3, 4, 2, 3, 1, 4, 2)):
            for b in range(-h, h + 1):
                yield 7 + i * 2, v + b, 0.75
        for b in range(-5, 6):
            yield m - 3, v + b, 1
            yield m - 2, v + b, 1
        for u in range(m + 2, w - 7):
            yield u, v, 1
    elif name == "frame":                                           # 控制区一圈细框，框在标题处断开
        for u in range(3, w - 3):
            yield u, 3, 0.8
        for y in range(3, 28):
            yield 3, y, 0.8
            yield w - 4, y, 0.8
    elif name == "ruler":                                           # 调音表：窗口下面一排刻度，正中一条最长
        x0, z0, x1, _ = lay["screen"]
        for k in (-6, -5, -4, -3, 3, 4, 5, 6):                        # 正中让给指示灯
            for b in range(4 if k in (-3, 3) else 2):
                yield m + k * 4, int((Z1 - z0) * 8) + 3 + b, 1


def _screen(led, on, w, h):
    """调音表显示窗：黑玻璃，一排音准格（中间绿、两边红），中间的格子亮着，下面是音名。"""
    dim = lambda c: S.mix((12, 15, 17), c, 0.24)
    red, green = (255, 84, 56), (96, 250, 140)

    def paint(s, x, y):
        s.rect(x, y, x + w, y + h, K.GLASS, -0.8, 0)
        for k in range(-5, 6):
            c = green if abs(k) < 1 else red
            lit = on and k == 0
            hh = 6 if k == 0 else 4
            for a in range(2):
                for b in range(hh):
                    s.set(x + w // 2 - 1 + k * 4 + a, y + 2 + (6 - hh) // 2 + b, c if lit else dim(c), 240, 13, None, 236 if lit else (40 if on else 255))
        if on:
            s.text("E", x + w // 2, y + 11, green, smooth=240, f0=13, emit=236)
            for a in (-9, 8):                                       # 两边小三角：对准了
                for b in range(3):
                    s.set(x + w // 2 + a, y + 13 + b - 1, green, 240, 13, None, 200)
    led.add("screen", w, h, paint)


def _paint_top(p, r, lay):
    """顶面：u = X1 − x，v = Z1 − z。"""
    s = S.Surf(128, ppu=8)
    f0 = r["paint"].get("f0", 12)
    mat = S.Mat(p["color"], r["paint"]["smooth"], f0, 0, r["paint"]["pattern"], r["paint"].get("contrast", 0.9))
    edge = S.Mat(p["color"], r["paint"]["smooth"] + 8, f0, 0, S.p_flat, 0.9)
    w, d = int(W * 8), int(D * 8)
    for v in range(d):
        for u in range(w):
            s.px(u, v, mat, 0)
    for x0, z0, x1, z1, _, _ in lay["shell"]:                       # 每层边沿：上左亮、下右暗，法线外倒
        a, b, c, e = (int(round(q * 8)) for q in (X1 - x1, Z1 - z1, X1 - x0, Z1 - z0))
        for u in range(a, c):
            s.px(u, b, edge, 1.3, slope=(0, -0.6), plain=True)
            s.px(u, e - 1, edge, -0.9, slope=(0, 0.6), plain=True)
        for v in range(b, e):
            s.px(a, v, edge, 0.9, slope=(-0.6, 0), plain=True)
            s.px(c - 1, v, edge, -0.9, slope=(0.6, 0), plain=True)
    ink = tuple(p["ink"])
    q = lambda x, z: ((X1 - x) * 8, (Z1 - z) * 8)
    if "screen" in lay:
        x0, z0, x1, z1 = lay["screen"]
        s.drop(int((X1 - x1) * 8) - 2, int((Z1 - z1) * 8) - 2, int((X1 - x0) * 8) + 2, int((Z1 - z0) * 8) + 2, 2, 1.5)
    for x, z in lay["knobs"]:                                       # 旋钮：影子 + 一圈刻度
        u, v = q(x, z)
        for a in range(-9, 10):
            for b in range(-9, 10):
                e = ((a + 0.5) ** 2 + (b - 0.7) ** 2) ** 0.5
                if e < 8.2:
                    s.shade(int(u) + a, int(v) + b, int(u) + a + 1, int(v) + b + 1, 1.6 if e < 7.2 else 0.7, 180)
        for a, b in ((-8, 5), (-9, 0), (-7, -6), (0, -9), (6, -6), (8, 0), (7, 5)):
            s.set(int(u) + a, int(v) + b, ink, 150, 11, 0.1)
    t1, t2, t3 = lay["text"]
    if t2 is None:
        K.put_text(s, p["brand"] + " " + p["model"], W / 2, t1, ink)
    elif r.get("title") == "brand":                                 # 大字是牌子，型号在上面小字
        K.put_text(s, p["model"], W / 2, t1, ink)
        K.put_text(s, p["brand"], W / 2, t2, ink, scale=2)
    else:
        K.put_text(s, p["brand"], W / 2, t1, ink)
        K.put_text(s, p["model"], W / 2, t2, ink, scale=2)
    K.put_text(s, p["sub"], W / 2, t3, ink)
    done = {}
    for u, v, k in _art(r["art"], w, lay.get("art_v", 72), lay):
        if 1 <= u < w - 1 and k > done.get((u, v), 0):
            done[(u, v)] = k
    for (u, v), k in done.items():
        s.set(u, v, ink if k >= 1 else S.mix(p["color"], ink, k), 150, 11, 0.1)
    for u0, sg in ((2, 1), (w - 6, 1)):                             # 输入 / 输出箭头（观众看：右进左出）
        v = int((Z1 - 10.5) * 8)
        for a, b in ((0, 0), (1, -1), (1, 0), (1, 1), (2, -2), (2, -1), (2, 0), (2, 1), (2, 2)):   # 实心三角：信号从右往左走
            s.set(u0 + a, v + b, ink, 150, 11, 0.1)
    if lay["switch"][0] == "stomp":
        u, v = q(*lay["switch"][1:])
        for a in range(-13, 14):
            for b in range(-13, 14):
                e = ((a + 0.5) ** 2 + (b - 0.8) ** 2) ** 0.5
                if e < 11.4:
                    s.shade(int(u) + a, int(v) + b, int(u) + a + 1, int(v) + b + 1, 1.5 if e < 10.2 else 0.7, 180)
    lu, lv = q(*lay["led"])
    s.drop(int(lu) - 3, int(lv) - 3, int(lu) + 3, int(lv) + 3, 1, 1.4)
    return s, mat


def pedal(p):
    r = REFINED[p["id"]]
    lay = LAYOUTS[r["layout"]]
    top, mat = _paint_top(p, r, lay)
    side = S.Surf(128, ppu=8)
    hh = 20
    for v in range(hh):                                             # 侧面：上沿高光、下沿转暗，法线跟着圆边
        for u in range(int(D * 8)):
            t = 1.2 if v == 0 else 0.4 if v == 1 else -1.4 if v == hh - 1 else -0.7 if v >= hh - 4 else 0
            side.px(u, v, mat, t, plain=v < 2 or v >= hh - 2, slope=(0, -0.5 if v == 0 else 0.45 if v >= hh - 2 else 0))
    models = {}
    for on in (False, True):
        k = K.Kit()
        k.jack_face()
        lx, lz = lay["led"]
        led = K.led_atlas(r["led"], on, (top, int((X1 - lx) * 8) - 8, int((Z1 - lz) * 8) - 6, 16, 12), 64 if "screen" in lay else 32)
        kn = r.get("knob")
        if kn == "alu":
            k.alu_knob()
        for n, (x0, z0, x1, z1, y0, y1) in enumerate(lay["shell"]):
            hgt = y1 - y0
            sv = 0 if y1 > 2.4 else 3.0 - y1
            k.box(x0, y0, z0, x1, y1, z1, {
                "up": ("top", [(X1 - x1) * 1, Z1 - z1, X1 - x0, Z1 - z0], 180),
                "north": ("side", [0, 0, x1 - x0, hgt]), "south": ("side", [0, 0, x1 - x0, hgt]),
                "east": ("side", [0, 0, z1 - z0, hgt]), "west": ("side", [0, 0, z1 - z0, hgt]), "down": k["steel"]},
                  "enclosure" if n == 0 else "shell")
        for x in (4.75, 9.75):                                      # 四只橡胶脚
            for z in (2.25, 12.25):
                k.box(x, 0, z, x + 1.5, 0.5, z + 1.5, {**side_faces(k["rubber_side"], ("north", "south", "east", "west")), "down": k["rubber"]}, "rubber_base")
        for x, z in lay["knobs"]:
            k.knob_y(x, z, lay["top"], **({"cap": "alu_cap", "body": "alu_side", "ptr": "ink_dark"} if kn == "alu" else {"r": 0.96, "h": 1.25, "top": 0.8} if kn == "big" else {}))
        if "screen" in lay:                                         # 显示窗：黑塑料框 + 凹下去一点的玻璃
            x0, z0, x1, z1 = lay["screen"]
            _screen(led, on, int((x1 - x0) * 8), int((z1 - z0) * 8))
            for a, b, c, d in ((x0 - 0.25, z0 - 0.25, x1 + 0.25, z0), (x0 - 0.25, z1, x1 + 0.25, z1 + 0.25), (x0 - 0.25, z0, x0, z1), (x1, z0, x1 + 0.25, z1)):
                k.box(a, 3.0, b, c, 3.3, d, {"up": k["dark_cap"], **side_faces(k["dark_side"], ("north", "south", "east", "west"))}, "bezel")
            k.box(x0, 3.0, z0, x1, 3.12, z1, {"up": (*led["screen"], 180)}, "led", glow=on)
        # 指示灯：镀铬灯圈 + 灯珠；周围一圈漆面反光
        y = lay["top"]
        k.box(lx - 1, y, lz - 0.75, lx + 1, y + 0.02, lz + 0.75, {"up": (*led["halo"], 180)}, "led", glow=on)
        k.star((lx, lz), "y", y, y + 0.2, 0.36, "chrome_flat", "chrome_v", "led_ring")
        for n, (a, b) in enumerate(((0.25, 0.16), (0.16, 0.25))):   # 灯珠：两只十字相叠，看着是圆的
            k.box(lx - a, y + 0.2, lz - b, lx + a, y + 0.46 - n * 0.012, lz + b, {d: led["lamp"] for d in ("up", "north", "south", "east", "west")}, "led", glow=on)
        # 插孔（位置同旧模型：z 10–11、y 1–2.5）与背面电源口
        k.side_jack(X1, 1.75, 10.5, 1)
        k.side_jack(X0, 1.75, 10.5, -1)
        k.box(7.25, 1.0, Z1, 8.75, 2.25, Z1 + 0.2, {"south": k["dark_top"], **side_faces(k["dark_side"])}, "dc_jack")
        k.box(7.625, 1.25, Z1 + 0.2, 8.375, 2.0, Z1 + 0.24, {"south": k["jack_face"]}, "dc_jack")
        sw = lay["switch"]
        if sw[0] == "treadle":
            hgt = lambda x0, x1, z0, z1, h: {"up": ("top", [X1 - x1, Z1 - z1, X1 - x0, Z1 - z0], 180), **{d_: ("side", [0, 0, x1 - x0, h]) for d_ in ("north", "south")},
                                              **{d_: ("side", [0, 0, z1 - z0, h]) for d_ in ("east", "west")}, "down": k["dark_top"]}
            k.box(4.0, 1.95, 1.875, 12.0, 3.375, 7.25, hgt(4.0, 12.0, 1.875, 7.25, 1.425), "treadle")
            k.box(4.25, 1.95, 1.5, 11.75, 3.125, 1.875, hgt(4.25, 11.75, 1.5, 1.875, 1.175), "treadle")
            k.box(4.5, 1.6, 2.0, 11.5, 1.95, 7.5, side_faces(k["hole"], ("north", "south", "east", "west")), "treadle_gap")
            pw, pd = 54, 32

            def pad(s, x, yy):                                      # 橡胶垫：四边光边，横棱，中间一块平的压着牌子名
                for i in range(pw):
                    for j in range(pd):
                        rim = i in (0, pw - 1) or j in (0, pd - 1)
                        flat = 11 <= j <= 20
                        s.px(x + i, yy + j, K.RUBBER if flat or rim else K.RIBBED, 0.6 if rim or j in (11, 20) else 0, plain=rim or flat)
                s.text(p["brand"], x + pw / 2, yy + 13, (122, 116, 116), smooth=110, f0=9, z=0.8)
            k.add("pad", pw, pd, pad)
            k.box(4.625, 3.375, 3.0, 11.375, 3.65, 7.0, {"up": (*k["pad"], 180), **side_faces(k["rubber_side"], ("north", "south", "east", "west"))}, "treadle_rubber")
            k.oct((8.0, 2.45), "y", 3.375, 3.6, 0.42, "chrome_flat", "chrome_v", "thumbscrew")
            k.box(7.68, 3.6, 2.4, 8.32, 3.615, 2.5, {"up": k["hole"]}, "thumbscrew")
            rect = (0, Z1 - 7.5, W, D)
        elif sw[0] == "stomp":
            k.footswitch(sw[1], sw[2], lay.get("stomp_y", y))
            rect = (X1 - sw[1] - 1, Z1 - sw[2] - 1, X1 - sw[1] + 1, Z1 - sw[2] + 1)
        else:
            _, a, b, c, d, py = sw
            pw, pd = int((c - a) * 8), int((d - b) * 8)
            k.add("pad", pw, pd, lambda s, x, yy: [s.px(x + i, yy + j, K.RIBBED, 0.6 if i in (0, pw - 1) else 0, plain=i in (0, pw - 1)) for i in range(pw) for j in range(pd)])
            k.add("frame", pw + 6, 6, lambda s, x, yy: s.panel(x, yy, x + pw + 6, yy + 6, K.CHROME, 0, -0.6, 0.6, -1.4))
            fr = {d_: k["frame"] for d_ in ("up", "north", "south", "east", "west")}
            k.box(a - 0.375, py, b - 0.375, c + 0.375, py + 0.2, d + 0.375, fr, "pad_frame")
            k.box(a, py + 0.2, b, c, py + 0.5, d, {"up": (k.key, k["pad"][1], 180), **side_faces(k["rubber_side"], ("north", "south", "east", "west"))}, "pad")
            rect = (X1 - c, Z1 - d, X1 - a, Z1 - b)
        tex = K.finish(k, {"top": top, "side": side, led.key: led.s})
        tex["particle"] = tex["top"]
        models[on] = (k.els, tex)
    return models, lay, rect


def write_pedal(p, write_panel, display):
    """写 item/<id>、item/<id>_on 与界面面板。"""
    models, lay, rect = pedal(p)
    pid = p["id"]
    Gr.write_model(f"item/{pid}_on", *models[True], {"display": display})
    Gr.write_model(f"item/{pid}", *models[False], {
        "display": display, "overrides": [{"predicate": {f"{Gr.MOD}:on": 1}, "model": f"{Gr.MOD}:item/{pid}_on"}]})
    knobs = [(X1 - x, Z1 - z, 0.8, i, None, p["cap"], (245, 245, 245), p["ink"]) for i, (x, z) in enumerate(lay["knobs"])]
    lx, lz = lay["led"]
    scr = None
    if "screen" in lay:
        x0, z0, x1, z1 = lay["screen"]
        scr = (X1 - x1, Z1 - z1, X1 - x0, Z1 - z0)
    write_panel(pid, models[False][1]["top"], (0, 0, W, D), knobs, switch=rect, led=(X1 - lx - 0.25, Z1 - lz - 0.25, X1 - lx + 0.25, Z1 - lz + 0.25), screen=scr)


# ------------------------------------------------------------------ 皮面箱体（箱头、音箱共用）
def pos_uv(d, b, zf, zb):
    """按位置取 uv（单位格 → 贴图 128 像素 = 16 单位）：正面、背面、顶、侧各一张整图，箱体拆成多少块纹理都连得上。"""
    x0, y0, z0, x1, y1, z1 = b
    return {"north": [15.5 - x1, 15.5 - y1, 15.5 - x0, 15.5 - y0], "south": [x0 - 0.5, 15.5 - y1, x1 - 0.5, 15.5 - y0],
            "west": [z0 - zf, 15.5 - y1, z1 - zf, 15.5 - y0], "east": [zb - z1, 15.5 - y1, zb - z0, 15.5 - y0],
            "up": [x0 - 0.5, z0 - zf, x1 - 0.5, z1 - zf], "down": [x0 - 0.5, zb - z1, x1 - 0.5, zb - z0]}[d]


class Cab:
    """皮面箱体：主箱 + 正面两层收边的外框（面网因此凹进 0.5）+ 背面外框。top = 箱顶 y（贴图 v = 0 处）。"""
    KEY = {"north": "front", "south": "back", "east": "side", "west": "side", "up": "top", "down": "top"}

    def __init__(self, kit, y0, y1, zf, zb, w=0.75):
        self.k, self.y0, self.y1, self.zf, self.zb, self.w = kit, y0, y1, zf, zb, w
        self.xl, self.xr = 0.5, 15.5

    def box(self, x0, y0, z0, x1, y1, z1, dirs, name):
        dy = 15.5 - self.y1
        f = {d: (self.KEY[d], pos_uv(d, (x0, y0 + dy, z0, x1, y1 + dy, z1), self.zf, self.zb)) for d in dirs}
        self.k.box(x0, y0, z0, x1, y1, z1, f, name)

    def shell(self, main_z0, main_z1, back_w=0.5):
        y0, y1, w = self.y0, self.y1, self.w
        self.box(0.5, y0, main_z0, 15.5, y1, main_z1, ("north", "south", "east", "west", "up", "down"), "front")
        mid = (self.zf + main_z0) / 2
        rings = [(mid, main_z0, 0, w), (self.zf, mid, 0.25, w), (main_z1, self.zb, 0.25, back_w)]
        for z0, z1, ins, ww in rings:                               # 外沿退一级 = 圆边；内沿对齐
            f = "south" if z0 >= main_z1 else "north"
            a, b, c, d = 0.5 + ins, y0 + ins, 15.5 - ins, y1 - ins
            ia, ib, ic, id_ = 0.5 + ww, y0 + min(ww, 0.5), 15.5 - ww, y1 - ww
            self.box(a, id_, z0, c, d, z1, (f, "east", "west", "up", "down"), "frame")
            self.box(a, b, z0, c, ib, z1, (f, "east", "west", "up", "down"), "frame")
            self.box(a, ib, z0, ia, id_, z1, (f, "east", "west"), "frame")
            self.box(ic, ib, z0, c, id_, z1, (f, "east", "west"), "frame")

    def corners(self, s=1.25, t=0.75, p=0.09, low=3, high=3, tex="guard"):
        """护角：每角三条短臂抱住三条棱（比整块方盒轻得多），只比皮面高出一点。low、high = 下面、上面四角的臂数（少一条省元素）。"""
        k = self.k
        lo, hi = (self.xl - p, self.y0 - p, self.zf - p), (self.xr + p, self.y1 + p, self.zb + p)
        for ix in (0, 1):
            for iy in (0, 1):
                for iz in (0, 1):
                    for n, dim in enumerate(((s, t, t), (t, s, t), (t, t, s))[:high if iy else low]):
                        e = n * 0.012                               # 三臂错开一点点，免得同面闪烁
                        a, b = [], []
                        for ax, i in enumerate((ix, iy, iz)):
                            if i == 0:
                                a.append(lo[ax] + e)
                                b.append(lo[ax] + dim[ax])
                            else:
                                a.append(hi[ax] - dim[ax])
                                b.append(hi[ax] - e)
                        k.box(*a, *b, {d: k[tex] for d in K.ALL6}, "corner")


def _tolex_face(s, x0, y0, x1, y1, mat=K.TOLEX):
    """一面皮：颗粒 + 上棱受光、下沿转暗，靠边的法线往外倒。"""
    for y in range(y0, y1):
        for x in range(x0, x1):
            t, sx, sy = 0.0, 0.0, 0.0
            if y - y0 < 2:
                t, sy = (1.0 if y == y0 else 0.5), -0.5
            elif y1 - y <= 3:
                t, sy = -0.7, 0.4
            if x - x0 < 2:
                t, sx = max(t, 0.5), -0.5
            elif x1 - x <= 2:
                t, sx = min(t, 0) - 0.4, 0.5
            s.px(x, y, mat, t, slope=(sx, sy))


def _guard(k):
    mat = S.Mat((62, 61, 68), 150, 11, 0, S.p_flat, 0.9)
    k.add("guard", 10, 10, lambda s, x, y: [s.px(x + a, y + b, mat, 1.6 if b == 0 else 0.8 if a == 0 else -1.2 if b == 9 or a == 9 else 0,
                                                 slope=((a - 4.5) * 0.09, (b - 4.5) * 0.09)) for a in range(10) for b in range(10)])


CREAM, GOLD = (232, 224, 200), (206, 168, 86)
AMP_BRAND = "Crownwell"
WEAVE = S.Mat((78, 71, 64), 34, 9, 34, S.p_weave, 0.85)             # 黑褐编织面网
PIPING = S.Mat(CREAM, 168, 11, 0, S.p_flat, 0.8)
PANEL = S.Mat(GOLD, 186, 231, 0, S.p_brush_h, 0.55)                 # 拉丝金面板
LEATHER = S.Mat((82, 58, 46), 126, 10, 12, S.p_flat, 1.0)            # 皮提手：棕黑，和皮面分得开
PLATE = S.Mat((44, 42, 48), 150, 11)


def _cloth(s, x0, y0, x1, y1, speakers=()):
    """面网：编织 + 外框投下的影子；喇叭处布后面是空的：一圈亮的盆架边、暗下去的纸盆、中间防尘帽，都只差一两级。"""
    for y in range(y0, y1):
        for x in range(x0, x1):
            s.px(x, y, WEAVE, 0, -0.4)
    for cx, cy, r in speakers:
        for y in range(int(cy - r) - 1, int(cy + r) + 2):
            for x in range(int(cx - r) - 1, int(cx + r) + 2):
                d = ((x + 0.5 - cx) ** 2 + (y + 0.5 - cy) ** 2) ** 0.5 / r
                if d < 0.24:
                    s.shade(x, y, x + 1, y + 1, 0.55, 225)
                elif d < 0.86:
                    s.shade(x, y, x + 1, y + 1, 1.7 if d > 0.5 else 1.35, 170)
                elif d < 1.0:
                    s.shade(x, y, x + 1, y + 1, -0.75)
    for n, st in ((0, 1.6), (1, 1.1), (2, 0.6)):                    # 上沿、左沿的影子（光从左上来）
        s.shade(x0, y0 + n, x1, y0 + n + 1, st, 150 + 30 * n)
        if n < 2:
            s.shade(x0 + n, y0 + 3, x0 + n + 1, y1, st * 0.7, 170 + 30 * n)
            s.shade(x1 - 1 - n, y0 + 3, x1 - n, y1, st * 0.5, 180 + 30 * n)


def _pipe(s, x0, y0, x1, y1):
    """白色滚边：两像素宽的圆条，外亮内暗。"""
    for y in range(y0, y1):
        for x in range(x0, x1):
            m = min(x - x0, y - y0, x1 - 1 - x, y1 - 1 - y)
            if m < 2:
                s.px(x, y, PIPING, 0 if m == 0 else -1.0, 0.4)


def _logo(s, text, cx, y, scale, rgb, lo):
    """面网上的品牌字：下、右一像素暗影，字面上缘亮。"""
    s.text(text, cx + 1, y + 1, (26, 22, 24), scale=scale, z=-0.2, smooth=40)
    s.text(text, cx, y, lo, scale=scale, z=0.5, smooth=196)
    from models import pixfont as PF
    w = PF.text_width(text, scale)
    for dx, dy in PF.pixels(text, 1):
        for a in range(scale):
            s.set(int(round(cx - w / 2)) + dx * scale + a, int(y) + dy * scale, rgb, 210, 11, 0.7)


HEAD_KNOB_X = (4.5, 6.0, 7.5, 9.0, 10.5, 12.0)


def input_jacks(k, xs, y, zp):
    """正面输入插孔（最大的 x 是线插的位置）。"""
    for x in xs:
        k.star((x, y), "z", zp - 0.12, zp, 0.34 if x > 14 else 0.38, "chrome_flat", "chrome_v", "jack_part")
        k.box(x - 0.25, y - 0.25, 4.5, x + 0.25, y + 0.25, zp, {"north": k["jack_face"], **side_faces(k["chrome_v"])}, "jack")


def pilot(k, x, y, zp, rgb=(255, 56, 40)):
    """电源灯：镀铬圈 + 红宝石。返回灯的贴图。"""
    led = K.led_atlas(rgb, True)
    k.star((x, y), "z", zp - 0.15, zp, 0.42, "chrome_flat", "chrome_v", "jewel_ring")
    for a, b, e in ((0.29, 0.19, 0), (0.19, 0.29, 0.012)):
        k.box(x - a, y - b, zp - 0.4 + e, x + a, y + b, zp - 0.1, {d: led["lamp"] for d in ("north", "east", "west", "up", "down")}, "jewel", glow=True)
    return led


def head_front(k, zp):
    """箱头面板上的固定五金：输入插孔、电源灯、电源与待机钮子开关。"""
    input_jacks(k, (13.5, 14.5), 1.5, zp)
    led = pilot(k, 1.75, 1.5, zp)
    for x in (2.75, 3.5):
        k.box(x - 0.24, 1.26, zp - 0.1, x + 0.24, 1.74, zp, {"north": k["chrome_flat"], **side_faces(k["chrome_v"])}, "toggle_part")
        k.box(x - 0.09, 1.42, zp - 0.6, x + 0.09, 1.6, zp - 0.05, {"north": k["chrome_dome"], **side_faces(k["chrome_v"])}, "toggle", (-22.5, "x", (x, 1.5, zp)))
    return led


def handle(k, y1, zc, strap="strap"):
    """皮提手：两只镀铬端座，中间的带子离开箱面。"""
    if strap == "strap":
        k.add("strap", 40, 8, lambda s, x, y: [s.px(x + a, y + b, LEATHER, 1.2 if b in (0, 7) else 0.3 if a % 4 < 3 and b in (2, 5) else 0) for a in range(40) for b in range(8)])
    st = {**side_faces(k[strap], ("up", "down", "north", "south")), "east": k["dark_side"], "west": k["dark_side"]}
    k.box(5.6, y1 + 0.28, zc - 0.4, 10.4, y1 + 0.5, zc + 0.4, st, "handle")
    for a, b in ((5.0, 6.0), (10.0, 11.0)):
        k.box(a, y1, zc - 0.55, b, y1 + 0.38, zc + 0.55, {**side_faces(k["chrome_v"], ("north", "south", "east", "west")), "up": k["chrome_flat"]}, "handle_cap")


def feet(k, y0, zs, xs=(2, 12.5)):
    """橡胶脚。"""
    for x in xs:
        for z in zs:
            k.box(x, 0, z, x + 1.5, y0, z + 1.5, {**side_faces(k["rubber_side"], ("north", "south", "east", "west")), "down": k["rubber"]}, "foot")


def head_back(k):
    """箱头背面：音箱输出（线插 x = 8、y = 3）、电源座。"""
    for x in (8.0, 9.5):
        k.star((x, 3.0), "z", 11.75, 11.9, 0.42, "chrome_flat", "chrome_v", "jack_part")
        k.box(x - 0.28, 2.72, 11.75, x + 0.28, 3.28, 12.05, {"south": k["jack_face"], **side_faces(k["chrome_v"])}, "jack_part")
    k.box(12.0, 2.4, 11.75, 13.8, 3.6, 11.95, {"south": k["dark_top"], **side_faces(k["dark_side"])}, "mains")
    k.box(12.4, 2.7, 11.95, 13.4, 3.3, 11.98, {"south": k["hole"]}, "mains")


def amp_head(write_panel):
    """英式箱头：凹进去的面网与金面板、圆旋钮、拨动开关、红宝石灯、皮提手、顶部与背面散热网、背面插孔。"""
    k = K.Kit()
    _guard(k)
    k.jack_face()
    y0, y1, zf, zb = 0.25, 7.0, 4.5, 12.0
    # ---- 正面图 15×7 单位（界面共用）
    fr = S.Surf(128, ppu=8)
    _tolex_face(fr, 0, 0, 120, 56)
    _pipe(fr, 6, 6, 114, 36)
    _cloth(fr, 8, 8, 112, 34)
    for y in range(36, 52):
        for x in range(6, 114):
            fr.px(x, y, PANEL, 0.9 if y == 36 else -1.2 if y == 51 else 0.6 if y < 40 else 0)
    _logo(fr, AMP_BRAND, 60, 9, 2, CREAM, S.mix(CREAM, (120, 100, 90), 0.25))
    fr.text("CROWN LEAD 100", 60, 26, GOLD, z=0.2, smooth=190, f0=11)
    ink = (52, 34, 24)
    for x in HEAD_KNOB_X:                                           # 刻度点 + 旋钮影子
        u = int((15.5 - x) * 8)
        for a in range(-5, 6):
            for b in range(-4, 7):
                if (a + 0.5) ** 2 + (b - 0.5) ** 2 < 25:
                    fr.shade(u + a, 44 + b, u + a + 1, 45 + b, 1.2, 180)
        for a, b in ((-6, 3), (-6, -1), (-4, -5), (-1, -7), (0, -7), (3, -5), (5, -1), (5, 3)):
            fr.set(u + a, 44 + b, ink, 120, 11, 0.1)
    for x, w in ((14.5, 6), (13.5, 6), (1.5, 6), (2.75, 4), (3.75, 4)):
        u = int((15.5 - x) * 8)
        fr.drop(u - w // 2, 41, u + w // 2, 47, 1, 1.2)
    for u in (8, 111):                                              # 面板螺丝
        fr.set(u, 38, ink, 120, 11, 0)
    # ---- 背面：皮框 + 后板 + 散热网 + 插孔字
    bk = S.Surf(128, ppu=8)
    _tolex_face(bk, 0, 0, 120, 56)
    bk.panel(4, 4, 116, 52, PLATE, 0, 0.2, 1.0, -1.0)
    mesh = S.Mat((92, 92, 100), 150, 255, 0, S.p_perf, 0.9)
    bk.rect(14, 8, 106, 26, mesh)
    bk.drop(14, 8, 106, 26, 1, 0.8)
    for x in (8, 60, 111):
        for y in (6, 49):
            bk.disc(x, y, 1.2, K.CHROME, 0.5)
    bk.text("SPEAKER", 66, 42, (206, 200, 186), z=0.1)
    bk.text("100W", 22, 42, (206, 200, 186), z=0.1)
    bk.text("MAINS", 99, 42, (206, 200, 186), z=0.1)
    side, top = S.Surf(128, ppu=8), S.Surf(128, ppu=8)
    _tolex_face(side, 0, 0, 60, 56)
    _tolex_face(top, 0, 0, 120, 60)
    top.rect(30, 44, 90, 52, mesh)                                  # 顶部后沿的散热网（管子上方）
    top.drop(30, 44, 90, 52, 1, 1.0)
    c = Cab(k, y0, y1, zf, zb)
    c.shell(5.0, 11.75)
    c.corners(1.1, 0.55, low=2)
    # 金面板比面网高一层；滚边再高一点（都直接取正面图上同一位置）
    c.box(1.25, 0.75, 4.8, 14.75, 2.5, 5.0, ("north", "up"), "panel")
    c.box(1.25, 2.5, 4.72, 14.75, 2.75, 5.0, ("north", "up", "down"), "piping")
    c.box(1.25, 6.0, 4.72, 14.75, 6.25, 5.0, ("north", "up", "down"), "piping")
    zp = 4.8
    for x in HEAD_KNOB_X:
        k.oct((x, 1.5), "z", zp - 0.2, zp, 0.5, "dark_top", "dark_side", "knob_part", first="knob")
        k.oct((x, 1.5), "z", zp - 0.6, zp - 0.2, 0.36, "brass_top", "brass_side", "knob_part")
        k.box(x - 0.06, 1.55, zp - 0.63, x + 0.06, 1.86, zp - 0.5, {"north": k["ink_dark"], "up": k["ink_dark"], "east": k["ink_dark"], "west": k["ink_dark"]}, "knob_part")
    led = head_front(k, zp)
    handle(k, y1, 8.5)
    feet(k, y0, (5.5, 9.5))
    head_back(k)
    tex = K.finish(k, {"front": fr, "back": bk, "side": side, "top": top, led.key: led.s})
    tex["particle"] = tex["side"]
    Gr.write_model("block/amp_head_brit", k.els, tex, Gr.held(0.38, 3.2))
    order, names = (4, 1, 2, 3, 5, 0), ("presence", "bass", "middle", "treble", "master", "gain")
    write_panel("amp_head_brit", tex["front"], (0, 0, 15, 7),
                [(15.5 - x, 5.5, 0.5, order[i], names[i], GOLD, (30, 26, 18), (30, 26, 18)) for i, x in enumerate(sorted(HEAD_KNOB_X, reverse=True))])


def _crown_cloth(fr):
    """英式箱体的正面：滚边 + 面网里四只喇叭 + 中间的名牌。"""
    _pipe(fr, 6, 6, 114, 114)
    r = 23.5
    _cloth(fr, 8, 8, 112, 112, [(cx, cy, r) for cx in (34.5, 85.5) for cy in (34.5, 85.5)])
    fr.panel(38, 56, 82, 65, PLATE, 0.2, 0, 1.6, -1.2)
    fr.drop(38, 56, 82, 65, 2, 1.6)
    fr.text(AMP_BRAND, 60, 57, CREAM, z=0.5, smooth=190)


def cabinet(bid="cabinet_brit_412", front=_crown_cloth, badge=True):
    """4×12（默认英式）：凹进去的编织面网透出四只喇叭、滚边、收窄的护角、侧面凹槽提手、橡胶脚、带螺丝与接线板的后板。"""
    k = K.Kit()
    _guard(k)
    k.jack_face()
    fr, bk, side, top = (S.Surf(128, ppu=8) for _ in range(4))
    _tolex_face(fr, 0, 0, 120, 120)
    front(fr)
    _tolex_face(bk, 0, 0, 120, 120)
    ply = S.Mat((34, 33, 37), 70, 3, 20, S.p_tolex, 0.3)
    for y in range(4, 116):
        for x in range(4, 116):
            bk.px(x, y, ply, 0.8 if y == 4 else -1 if y == 115 else 0, -0.3)
    bk.shade(4, 5, 116, 7, 1.0, 180)
    for a in (8, 34, 60, 86, 111):                                  # 后板一圈螺丝
        for b in (9, 111):
            for u, v in ((a, b), (b, a)):
                bk.drop(u - 1, v - 1, u + 1, v + 1, 1, 1.0)
                bk.disc(u, v, 1.3, K.CHROME, 0.4)
    bk.panel(38, 48, 82, 72, PLATE, 0.3, -0.6, 1.8, -1.0)            # 接线板（线插在正中：x = 8、y = 8）
    bk.drop(38, 48, 82, 72, 2, 1.4)
    bk.text("INPUT", 60, 50, CREAM, z=0.4)
    _tolex_face(side, 0, 0, 94, 120)
    side.drop(34, 48, 62, 66, 2, 1.4)
    _tolex_face(top, 0, 0, 120, 94)
    c = Cab(k, 0.5, 15.5, 2.5, 14.25)
    c.shell(3.0, 14.0)
    c.corners(1.35, 0.65)
    for x0, y0, x1, y1 in ((1.25, 14.5, 14.75, 14.75), (1.25, 1.25, 14.75, 1.5), (1.25, 1.5, 1.5, 14.5), (14.5, 1.5, 14.75, 14.5)):
        c.box(x0, y0, 2.8, x1, y1, 3.0, ("north", "up", "down", "east", "west"), "piping")
    if badge:
        c.box(5.25, 7.375, 2.85, 10.75, 8.5, 3.0, ("north", "up", "down", "east", "west"), "badge")
    # 侧面提手：黑塑料槽框 + 深槽 + 横杆
    for x0, x1, out in ((0.2, 0.5, "west"), (15.5, 15.8, "east")):
        a = lambda y0, z0, y1, z1, t, h, nm: k.box(*((x0 + h, y0, z0, x1, y1, z1) if out == "west" else (x0, y0, z0, x1 - h, y1, z1)),
                                                 {**side_faces(k["dark_side"], ("north", "south", "up", "down")), out: k[t]}, nm)
        a(9.25, 6.75, 9.5, 10.25, "dark_cap", 0.1, "side_handle")
        a(7.25, 6.75, 7.5, 10.25, "dark_top", 0.1, "side_handle")
        a(7.5, 6.75, 9.25, 7.0, "dark_top", 0.1, "side_handle")
        a(7.5, 10.0, 9.25, 10.25, "dark_top", 0.1, "side_handle")
        a(7.5, 7.0, 9.25, 10.0, "hole", 0.28, "side_handle")
        a(8.55, 7.0, 9.0, 10.0, "chrome_v", 0.02, "side_handle")
    for x in (2, 12.5):
        for z in (3.5, 11.5):
            k.box(x, 0, z, x + 1.5, 0.5, z + 1.5, {**side_faces(k["rubber_side"], ("north", "south", "east", "west")), "down": k["rubber"]}, "foot")
    c.box(5.25, 6.5, 14.0, 10.75, 9.5, 14.12, ("south", "up", "down", "east", "west"), "jack_plate")
    for x in (8.0,):
        k.star((x, 8.0), "z", 14.12, 14.28, 0.55, "chrome_flat", "chrome_v", "jack_part")
        k.box(x - 0.36, 7.64, 14.12, x + 0.36, 8.36, 14.42, {"south": k["jack_face"], **side_faces(k["chrome_v"])}, "jack_part")
    tex = K.finish(k, {"front": fr, "back": bk, "side": side, "top": top})
    tex["particle"] = tex["side"]
    Gr.write_model("block/" + bid, k.els, tex, Gr.held(0.38, 3.2))


# ------------------------------------------------------------------ 无线接收器
def receiver():
    """小型接收器：粉末喷涂的铁壳（两侧散热缝）、凹进去的显示窗（信号格，自发光）、拉丝前面板、状态灯、插孔、转轴天线、橡胶脚。"""
    k = K.Kit()
    k.jack_face()
    X0_, X1_, Z0_, Z1_, Y0, Y1 = 5.0, 11.0, 5.0, 10.0, 0.25, 3.0
    shell = S.Mat((62, 63, 72), 104, 10, 6, S.p_hammer, 0.55)         # 粉末喷涂：浅橘皮纹、哑
    face = S.Mat((116, 119, 128), 178, 255, 0, S.p_brush_h, 0.5)
    pale = (222, 224, 228)
    lcd_off, lcd_on = (16, 40, 34), (96, 244, 170)

    top = S.Surf(64, ppu=8)                                         # 顶 6×5：u = 11 − x，v = 10 − z
    top.panel(0, 0, 48, 40, shell, 0, 0.3, 1.1, -1.0)
    for n in range(4):                                              # 后半边一排散热缝
        y = 5 + n * 3
        top.rect(18, y, 43, y + 1, K.HOLE, 0, -1.2, ao=120)
        top.rect(18, y + 1, 43, y + 2, shell, 1.2, plain=True)
    top.drop(3, 7, 13, 17, 2, 1.4)                                  # 天线座下的影子
    top.text("RIFF", 24, 21, pale, scale=2, z=0.12, smooth=140)
    front = S.Surf(64, ppu=8)                                       # 正面 6×2.75：u = 11 − x，v = 3 − y
    front.panel(0, 0, 48, 22, face, 0, 0, 1.6, -1.6)
    front.drop(3, 5, 17, 17, 1, 1.0)                                # 显示窗
    front.drop(20, 8, 28, 16, 2, 1.4)                               # 插孔
    front.drop(33, 5, 39, 11, 1, 1.2)                               # 指示灯
    for u, v in ((2, 2), (45, 2), (2, 19), (45, 19)):
        front.set(u, v, (44, 46, 56), 90, 11, -0.4)
    for u, v in ((43, 7), (43, 9), (43, 11), (43, 13)):             # 右侧喇叭状刻线
        front.rect(u - 1, v, u + 3, v + 1, K.HOLE, 0, -0.8, ao=140)
    front.rect(33, 14, 40, 15, S.Mat((44, 46, 56), 90, 11), 0)
    side = S.Surf(64, ppu=8)
    side.panel(0, 0, 40, 22, shell, 0, 0, 1.2, -1.2)
    for n in range(5):
        side.rect(10 + n * 4, 6, 12 + n * 4, 15, K.HOLE, 0, -1.2, ao=120)
        side.rect(12 + n * 4, 6, 13 + n * 4, 15, shell, 1.2, plain=True)
    back = S.Surf(64, ppu=8)
    back.panel(0, 0, 48, 22, shell, 0, 0, 1.2, -1.2)
    back.text("DC", 12, 3, pale, z=0.1)
    back.drop(8, 11, 16, 18, 1, 1.2)
    back.rect(24, 6, 42, 16, S.Mat((168, 170, 176), 120, 11), 0)    # 铭牌贴纸
    for v, w in ((8, 14), (10, 10), (12, 12), (14, 7)):
        for u in range(26, 26 + w):
            back.set(u, v, (70, 72, 82), 120, 11, 0.05)

    led = K.led_atlas((64, 232, 110), True)

    def lcd(s, x, y):                                               # 14×12：外圈黑框，里面信号格
        for a in range(14):
            for b in range(12):
                rim = a in (0, 13) or b in (0, 11)
                s.px(x + a, y + b, K.GLASS if rim else S.Mat(lcd_off, 246, 13), 0.4 if rim and b == 0 else 0, emit=255 if rim else 60)
        for n in range(4):
            for a in (0, 1):
                for b in range(2 + n * 2):
                    s.set(x + 2 + n * 3 + a, y + 9 - b, lcd_on, 240, 13, None, 240)
    led.add("lcd", 14, 12, lcd)

    # 第一块是机身：顶面字头朝正面
    k.box(X0_, Y0, Z0_, X1_, 2.75, Z1_, {"up": ("top", [0, 0, 12, 10], 180), "north": ("front", [0, 0.5, 12, 5.5]), "south": ("back", [0, 0.5, 12, 5.5]),
                                       "east": ("side", [0, 0.5, 10, 5.5]), "west": ("side", [0, 0.5, 10, 5.5]), "down": k["rubber"]}, "body")
    k.box(5.25, 2.75, 5.0, 10.75, Y1, 9.75, {"up": ("top", [0.5, 0.5, 11.5, 10], 180), "north": ("front", [0.5, 0, 11.5, 0.5]), "south": ("back", [0.5, 0, 11.5, 0.5]),
                                            "east": ("side", [0, 0, 10, 0.5]), "west": ("side", [0, 0, 10, 0.5])}, "lid")
    fr = lambda x0, y0, x1, y1: ("front", [(11 - x1) * 2, (3 - y1) * 2, (11 - x0) * 2, (3 - y0) * 2])
    for x0, x1 in ((4.9, 5.25), (10.75, 11.1)):                     # 前面板两端的护耳，比面板高出一点
        k.box(x0, 0.35, 4.7, x1, 2.65, 5.4, {**{d: ("side", [1, 1.5, 2, 4]) for d in ("east", "west", "up", "down", "south")}, "north": ("side", [1, 1, 2, 5])}, "ear")
    # 显示窗：凸出的框 + 凹下去的屏
    k.box(8.875, 0.875, 4.85, 10.625, 2.375, 5.0, {"north": led["lcd"], **side_faces(k["dark_side"])}, "display", glow=True)
    k.box(8.8, 2.375, 4.72, 10.7, 2.5, 5.0, {"north": k["dark_side"], **side_faces(k["dark_top"])}, "bezel")
    k.box(8.8, 0.75, 4.72, 10.7, 0.875, 5.0, {"north": k["dark_side"], **side_faces(k["dark_top"])}, "bezel")
    # 状态灯
    k.star((6.5, 2.0), "z", 4.85, 5.0, 0.36, "chrome_flat", "chrome_v", "led_ring")
    for a, b, e in ((0.29, 0.19, 0), (0.19, 0.29, 0.012)):
        k.box(6.5 - a, 2 - b, 4.65 + e, 6.5 + a, 2 + b, 4.85, {d: led["lamp"] for d in ("north", "east", "west", "up", "down")}, "led", glow=True)
    # 插孔（线插 x = 8、y = 1.5）
    k.star((8.0, 1.5), "z", 4.8, 5.0, 0.55, "chrome_flat", "chrome_v", "jack_part")
    k.box(7.625, 1.125, 4.55, 8.375, 1.875, 4.95, {"north": k["jack_face"], **side_faces(k["chrome_v"])}, "jack")
    # 天线：八边底座 → 转轴 → 两节收细的橡胶杆 → 圆头
    k.oct((10.0, 8.5), "y", Y1, Y1 + 0.3, 0.6, "chrome_flat", "chrome_v", "antenna_base")
    k.box(9.62, Y1 + 0.3, 8.3, 10.38, Y1 + 0.95, 8.7, {**side_faces(k["chrome_v"], ("north", "south", "east", "west")), "up": k["chrome_flat"]}, "antenna_base")
    mast = S.Mat((56, 55, 63), 96, 10, 4, S.p_flat, 0.9)
    k.add("mast", 6, 34, lambda s, x, y: [s.px(x + a, y + b, mast, (0, 1, 0.6, 0, -0.6, -1)[a],
                                                slope=((a - 2.5) * 0.18, 0)) for a in range(6) for b in range(34)])
    m = side_faces(k["mast"], ("north", "south", "east", "west"))
    k.box(9.68, Y1 + 0.55, 8.18, 10.32, 5.6, 8.82, {**m, "up": k["rubber"], "down": k["rubber"]}, "antenna")
    k.box(9.76, 5.6, 8.26, 10.24, 7.7, 8.74, {**m, "up": k["rubber"]}, "antenna")
    k.box(9.7, 7.55, 8.2, 10.3, 8.0, 8.8, {**side_faces(k["dark_side"], ("north", "south", "east", "west")), "up": k["dark_cap"], "down": k["dark_top"]}, "antenna_tip")
    for x in (5.4, 9.6):
        for z in (5.4, 8.6):
            k.box(x, 0, z, x + 1, Y0, z + 1, {**side_faces(k["rubber_side"], ("north", "south", "east", "west")), "down": k["rubber"]}, "foot")
    k.box(5.95, 0.72, 10.0, 7.05, 1.62, 10.12, {"south": k["dark_top"], **side_faces(k["dark_side"])}, "dc_jack")
    k.box(6.2, 0.87, 10.12, 6.8, 1.47, 10.16, {"south": k["jack_face"]}, "dc_jack")
    tex = K.finish(k, {"top": top, "front": front, "side": side, "back": back, led.key: led.s})
    tex["particle"] = tex["side"]
    Gr.write_model("block/wireless_receiver", k.els, tex, Gr.held())
