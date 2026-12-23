#!/usr/bin/env python3
"""
精修版小件：三种效果器板、线材、拨片、背带图标、唱片光影贴图。
入口：pedalboards() cables() picks() straps() disc_maps()；全部经 models.gear（Gr）写盘。
"""
import json
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import gear as Gr, gearkit as K, surface as S, pixfont as PF  # noqa: E402

BLOCK = {"parent": "minecraft:block/block"}
ALL6 = K.ALL6


def _json(rel, data):
    path = os.path.join(Gr.ASSETS, rel + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=1)


def _save(surf, rel):
    """固定文件名的贴图（拨片、背带）：_n/_s 先写，本体最后。"""
    c, n, s = surf.images()
    base = os.path.join(Gr.ASSETS, "textures", rel)
    os.makedirs(os.path.dirname(base), exist_ok=True)
    n.save(base + "_n.png")
    s.save(base + "_s.png")
    c.save(base + ".png")


def _sub(ref, u0, u1, total):
    """条形贴图按长度方向裁一段（u0、u1、total 同一单位）。"""
    key, (a, b, c, d) = ref
    w = (c - a) / total
    return key, [a + u0 * w, b, a + u1 * w, d]


def _subv(ref, v0, v1, total):
    key, (a, b, c, d) = ref
    h = (d - b) / total
    return key, [a, b + v0 * h, c, b + v1 * h]


def _rot(ref, r):
    return ref[0], ref[1], r


# ================================================================== 效果器板
ANOD = S.Mat((156, 160, 170), 178, 255, 0, S.p_brush_h, 0.95)        # 阳极氧化铝（拉丝）
ANOD_DARK = S.Mat((70, 72, 82), 140, 255, 0, S.p_brush_h, 0.9)       # 挤型槽底
POLY = S.Mat((36, 35, 41), 150, 11, 0, S.p_hammer, 0.9)              # 护角：细纹注塑


def p_loop(x, y):
    """魔术贴绒面：错位的小绒圈，一点亮、一点影。周期 4，跨格连续。"""
    a, b = (x + 2 * ((y // 2) % 2)) % 4, y % 2
    if (a, b) == (1, 0):
        return 0.6, 0.3, 6
    if (a, b) == (2, 1):
        return -0.7, -0.3, -6
    return 0, 0, 0


LOOP = S.Mat((34, 33, 39), 34, 6, 52, p_loop, 0.9)
TAPE = S.Mat((48, 47, 55), 70, 8, 30, S.p_webbing, 0.8)              # 包边织带
PSU = S.Mat((30, 31, 38), 168, 11, 0, S.p_flat, 0.9)
WHITE = (232, 234, 238)
INK = (24, 24, 30)


def _board_kit():
    k = K.Kit(256, "board")

    def deck(s, x, y):
        W, D = 128, 96
        for a in range(W):
            for b in range(D):
                if b < 4 or b >= D - 4:                             # 前后包边
                    s.px(x + a, y + b, TAPE, 0.6 if b in (0, D - 4) else -0.4 if b in (3, D - 1) else 0, 0.3)
                else:
                    s.px(x + a, y + b, LOOP)
        stitch = S.Mat((112, 108, 118), 60, 8, 30)
        for a in range(W):
            if a % 6 < 3:                                           # 包边缝线 + 中缝两道线
                for b in (5, D - 6, D // 2 - 3, D // 2 + 2):
                    s.px(x + a, y + b, stitch, -0.6, 0.4, plain=True)
            for b, t in ((D // 2 - 1, -2.4), (D // 2, -1.4)):
                s.px(x + a, y + b, LOOP, t, -0.9, plain=True)
        for b in range(4, D - 4):                                   # 格子接缝：两块绒面对拼
            s.px(x, y + b, LOOP, -2.4, -0.9, plain=True)
            s.px(x + W - 1, y + b, LOOP, 0.5, 0.0, plain=True)
    k.add("deck", 128, 96, deck)

    def strip(name, w, h, mat, rows):
        k.add(name, w, h, lambda s, x, y: [s.px(x + a, y + b, mat, rows[b][0], rows[b][1]) for a in range(w) for b in range(h)])
    # 挤型：下翼缘（5px）、槽底（6px）、上翼缘（6px）、顶面（4/8px，带一道槽）
    strip("lip_low", 128, 5, ANOD, [(2.0, 0.4), (0.6, 0.2), (-1.6, -0.6), (0.2, 0.2), (-1.0, 0)])
    strip("web", 128, 6, ANOD_DARK, [(-2.2, -0.8), (-1.0, -0.3), (0.2, 0.2), (1.2, 0.4), (-1.4, -0.4), (-0.6, -0.2)])
    strip("lip_up", 128, 6, ANOD, [(2.6, 0.2), (0.8, 0.3), (0, 0.3), (-1.8, -0.7), (0.8, 0.2), (-0.8, -0.2)])
    strip("top4", 128, 4, ANOD, [(2.2, 0), (-1.8, -0.8), (0.8, 0.2), (0.2, 0)])
    strip("top8", 128, 8, ANOD, [(2.0, 0), (0.6, 0.2), (-2.0, -0.8), (0.8, 0.2), (0.4, 0.2), (-2.0, -0.8), (0.8, 0.2), (-0.6, 0)])
    strip("back_up", 128, 6, ANOD, [(2.6, 0.2), (0.6, 0.3), (-1.8, -0.7), (0.8, 0.2), (0.2, 0.2), (-1.0, 0)])
    k.add("alu_end", 12, 20, lambda s, x, y: s.panel(x, y, x + 12, y + 20, ANOD, 0, 0.4))

    def belly(s, x, y):                                             # 底面（基本看不到）：半密度
        s.panel(x, y, x + 64, y + 52, PSU, 0, -0.4)
        for j in range(5):
            s.rect(x + 17, y + 12 + j * 6, x + 47, y + 14 + j * 6, K.HOLE, 0, -0.8)
        for a, b in ((4, 4), (58, 4), (4, 46), (58, 46)):
            s.disc(x + a + 1, y + b + 1, 1.6, K.CHROME, 0.4, 0.4, dome=0.5)
    k.add("belly", 64, 52, belly)

    def psu(s, x, y):                                               # 电源条正面（朝后）
        s.panel(x, y, x + 128, y + 12, PSU, 0, 0)
        s.text("DC 9V", x + 25, y + 4, WHITE)
        for j in range(5):
            cx = x + 44 + j * 15
            s.disc(cx + 0.5, y + 6, 4.2, K.CHROME, -0.4, 0.5, dome=0.4)
            s.disc(cx + 0.5, y + 6, 2.6, K.HOLE, 0, -0.6, plain=True)
            s.rect(cx, y + 5, cx + 1, y + 7, K.BRASS_CAP, 1, 0, plain=True)
    k.add("psu", 128, 12, psu)
    k.add("psu_top", 128, 8, lambda s, x, y: s.panel(x, y, x + 128, y + 8, PSU, 0, 0.8))

    def plate(s, x, y):                                             # 铭牌：抛光铝底黑字
        s.panel(x, y, x + 44, y + 9, K.CHROME, 0.4, 0.2, plain=True)
        s.rect(x + 2, y + 1, x + 42, y + 8, K.BLACK_PLASTIC, -1.2, 0.1)
        s.text("RIFFCRAFT", x + 22, y + 2, (240, 220, 160), smooth=200, f0=231, z=0.5)
    k.add("plate", 44, 9, plate)

    def cap_top(s, x, y):
        s.panel(x, y, x + 11, y + 11, POLY, 0.3, 0.8)
        s.drop(x + 3, y + 3, x + 8, y + 8)
        s.disc(x + 5.5, y + 5.5, 2.6, K.CHROME, 0.2, 0.7, dome=0.5)
        for d in range(-1, 2):
            s.px(x + 5 + d, y + 5 - d, K.HOLE, 0, 0.3)
    k.add("cap_top", 11, 11, cap_top)
    k.add("cap_side", 11, 20, lambda s, x, y: s.panel(x, y, x + 11, y + 20, POLY, 0, 0.3))

    def end_face(label):
        def paint(s, x, y):                                         # 端板：插孔字样、螺丝
            s.panel(x, y, x + 88, y + 18, ANOD, 0, -0.2)
            s.text(label, x + 24, y + 6, INK, z=0.1)
            for a in (3, 84):
                s.disc(x + a + 0.5, y + 9, 2.0, K.STEEL, -0.6, 0.5, dome=0.5)
            s.disc(x + 44, y + 9, 7.0, ANOD_DARK, -0.4, -0.4)
        return paint
    k.add("end_in", 88, 18, end_face("IN"))
    k.add("end_out", 88, 18, end_face("OUT"))
    k.add("grip", 28, 6, lambda s, x, y: [s.px(x + a, y + b, K.RUBBER, (1.8, 1.0, 0, -0.4, -1, -1.6)[b] + (-0.8 if a % 3 == 2 else 0), 0.3) for a in range(28) for b in range(6)])
    k.jack_face()
    return k


def _board_cell(left, right, plate, led, lamp):
    """一格板子（朝北模型）。left = x=0 端封口（输入端），right = x=16 端封口（输出端）。"""
    k = _board_kit()
    k.tex["led_on"] = lamp.s
    a, b = (0.3 if left else 0.0), (15.7 if right else 16.0)

    def long(y0, y1, z0, z1, name, north=None, south=None, up=None, down=None):
        f = {}
        if north:
            f["north"] = _sub(north, 16 - b, 16 - a, 16)
        if south:
            f["south"] = _sub(south, a, b, 16)
        for d, ref in (("up", up), ("down", down)):
            if ref:
                f[d] = _sub(ref, a, b, 16)
        return k.box(a, y0, z0, b, y1, z1, f, name)

    # 前挤型（下翼缘 / 凹槽 / 上翼缘）
    long(0.5, 1.1, 1.5, 2.6, "rail_front", north=k["lip_low"], up=k["top8"], down=k["top8"])
    long(1.1, 1.85, 1.85, 2.6, "rail_front", north=k["web"])
    long(1.85, 2.6, 1.5, 2.0, "rail_front", north=k["lip_up"], south=k["lip_up"], up=k["top4"], down=k["web"])
    # 后挤型：上下翼缘夹着电源条
    long(0.5, 0.9, 13.5, 14.5, "rail_back", south=k["lip_low"], down=k["top8"])
    long(2.25, 3.0, 13.85, 14.5, "rail_back", north=k["back_up"], south=k["back_up"], up=k["top4"], down=k["web"])
    long(0.9, 2.25, 13.5, 14.2, "power", south=k["psu"], up=k["psu_top"])
    # 绒面与底板
    k.box(a, 0.8, 2.0, b, 2.5, 13.5, {"up": _subv(_sub(k["deck"], a, b, 16), 0, 11.5, 12), "down": _sub(k["belly"], a, b, 16)}, "deck")
    k.box(a, 0.8, 13.5, b, 2.5, 13.85, {"up": _subv(_sub(k["deck"], a, b, 16), 11.5, 11.85, 12)}, "deck")
    if led:                                                          # 电源指示灯：常亮
        k.box(13.875, 1.325, 14.2, 14.5, 1.95, 14.34, {d: k["ink_dark"] for d in ALL6 if d != "north"}, "led_bezel")
        k.box(14.0, 1.45, 14.34, 14.375, 1.825, 14.46, {d: lamp["lamp"] for d in ALL6 if d != "north"}, "led", glow=True)
    if plate:
        k.box(5.25, 0.9, 1.38, 10.75, 2.025, 1.85, {"north": k["plate"], "up": k["chrome_flat"], "down": k["chrome_flat"],
                                                 "east": k["chrome_flat"], "west": k["chrome_flat"]}, "brand_plate")
    for end, x_in in ((left, 0), (right, 1)):
        def X(x0, x1):                                               # 两端镜像
            return (x0, x1) if not x_in else (16 - x1, 16 - x0)
        if not end:
            continue
        out, inn = ("west", "east") if not x_in else ("east", "west")
        x0, x1 = X(0.25, 0.9)
        k.box(x0, 0.55, 2.6, x1, 2.8, 13.5, {out: k["end_out" if x_in else "end_in"], inn: k["alu_end"], "up": _rot(k["top8"], 90), "down": k["alu_end"]}, "end_plate")
        for z0, z1 in ((1.3, 2.7), (13.3, 14.7)):                    # 护角 + 螺丝
            cx0, cx1 = X(0.0, 1.35)
            k.box(cx0, 0.4, z0, cx1, 3.1, z1, {"up": k["cap_top"], "north": k["cap_side"], "south": k["cap_side"],
                                                 "east": k["cap_side"], "west": k["cap_side"], "down": k["cap_top"]}, "corner_cap")
        # 6.35 插座：螺母 + 孔（与 jackPosition 一致：y 1.5、z 8）
        n0, n1 = X(0.08, 0.25)
        k.star((1.5, 8.0), "x", n0, n1, 0.62, "chrome_flat", "chrome_v", "jack_nut")
        j0, j1 = X(0.0, 0.25)
        k.box(j0, 1.125, 7.625, j1, 1.875, 8.375, {out: k["jack_face"], "up": k["chrome_v"], "down": k["chrome_v"],
                                                   "north": k["chrome_v"], "south": k["chrome_v"]}, "jack")
        # 提手：两只镀铬座 + 橡胶握把
        h0, h1 = X(0.0, 0.25)
        for z0 in (9.5, 12.5):
            k.box(h0, 1.4, z0, h1, 2.4, z0 + 0.5, {d: k["chrome_nut"] for d in ALL6}, "handle_post")
        g0, g1 = X(0.0, 0.2)
        k.box(g0 + (0.012 if not x_in else 0), 1.55, 10.0, g1 - (0.012 if x_in else 0), 2.25, 12.5,
              {out: k["grip"], "up": k["rubber_side"], "down": k["rubber_side"]}, "handle")
    # 橡胶脚
    for x in (1.6, 14.4):
        for z in (3.0, 12.6):
            k.star((x, z), "y", 0.0, 0.8, 0.75, "rubber", "rubber_side", "foot")
    return k


BOARD_MODELS = {      # 模型名: (左端, 右端, 铭牌, 灯)
    "pedalboard_small": (True, True, True, True),
    "pedalboard_end_r": (True, False, True, True),       # part 0：观众右手端（模型 x=0）
    "pedalboard_mid": (False, False, False, False),
    "pedalboard_end_l": (False, True, False, False),     # 最后一格：观众左手端（模型 x=16）
}
BOARD_PARTS = {"pedalboard_small": ("pedalboard_small",) * 3,
               "pedalboard_medium": ("pedalboard_end_r", "pedalboard_end_l", "pedalboard_end_l"),
               "pedalboard_large": ("pedalboard_end_r", "pedalboard_mid", "pedalboard_end_l")}


def pedalboards():
    """三种板子：每格按 part 选端头 / 中段模型，拼起来是一整块。"""
    lamp = K.led_atlas((70, 255, 130), True)
    for name, spec in BOARD_MODELS.items():
        k = _board_cell(*spec, lamp)
        tex = K.finish(k, {})
        Gr.write_model(f"block/{name}", k.els, tex, {**BLOCK, "textures": {**tex, "particle": tex["board"]}})
    for bid, models in BOARD_PARTS.items():
        v = {}
        for f, r in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
            for part, m in enumerate(models):
                v[f"facing={f},part={part}"] = {"model": f"{Gr.MOD}:block/{m}", **({"y": r} if r else {})}
        _json(f"blockstates/{bid}", {"variants": v})
        _json(f"models/item/{bid}", {"parent": f"{Gr.MOD}:block/pedalboard_small"})


# ================================================================== 线材
def p_braid(x, y):
    """编织外皮：细人字纹，夹一根亮丝。"""
    k = (x + (y if (y % 6) < 3 else -y)) % 4
    return (0.9, 0.3, 8) if k == 0 else (-0.9, -0.25, -10) if k == 2 else (0, 0, 0)


# id: (外皮, 圈 [(半径, z)], 线径, 标签底色, 标签字, 插头壳, 插头环色)
CABLES = {
    "instrument_cable_3m": (S.Mat((38, 38, 46), 176, 11, 0, S.p_flat, 1.15), [(5.0, 7.2), (4.05, 7.75), (3.15, 8.3)], 0.95,
                            (232, 232, 228), "3M", "nickel", (240, 240, 240)),
    "instrument_cable_6m": (S.Mat((138, 36, 46), 62, 8, 26, p_braid, 1.15), [(5.2, 7.0), (4.45, 7.5), (3.7, 8.0), (2.95, 8.5)], 0.85,
                            (232, 190, 80), "6M", "black", (220, 60, 60)),
    "patch_cable": (S.Mat((54, 132, 226), 184, 11, 0, S.p_flat, 1.0), [(3.9, 7.4), (3.05, 8.0)], 0.75,
                    (244, 204, 48), "", "nickel", (240, 200, 40)),
    "speaker_cable": (S.Mat((84, 86, 98), 112, 9, 8, S.p_rubber, 1.1), [(5.0, 7.0), (3.55, 7.8)], 1.4,
                      (240, 146, 36), "SPK", "black", (240, 150, 40)),
}
NICKEL = S.Mat(None, 226, 255, 0, colors=S.CHROME_RAMP)
BLACK_METAL = S.Mat((52, 52, 62), 196, 255, 0, S.p_flat, 1.3)
BOOT = S.Mat((34, 33, 38), 84, 8, 0, S.p_ribs, 1.1)


def _tube(k, name, mat, t_px, stripe=None):
    """圆线的明暗：横跨线径做高光带和法线倾斜。h 版沿 u 走，v 版沿 v 走。"""
    def tone(b):
        f = (b + 0.5) / t_px
        return 1.9 - abs(f - 0.3) * 6.0 if f < 0.6 else 0.1 - (f - 0.6) * 5.5, (f - 0.5) * 1.3

    def paint(vertical):
        def fn(s, x, y):
            for a in range(32):
                for b in range(t_px):
                    tn, sl = tone(b)
                    m = stripe if stripe and b == t_px // 2 else mat
                    if vertical:
                        s.px(x + b, y + a, m, tn, 0, slope=(sl, 0))
                    else:
                        s.px(x + a, y + b, m, tn, 0, slope=(0, sl))
        return fn
    k.add(name + "_h", 32, t_px, paint(False))
    k.add(name + "_v", t_px, 32, paint(True))


def _loop(k, cx, cy, r, z, t):
    """16 段的正圆线圈（绕 z 轴的 22.5° 倍数）。"""
    half = r * math.tan(math.pi / 16) + t * 0.11
    for i in range(16):
        phi = i * 22.5
        px, py = cx + r * math.cos(math.radians(phi)), cy + r * math.sin(math.radians(phi))
        th = (phi + 90) % 180
        if th > 90:
            th -= 180
        dz = (i % 2) * 0.016
        L = 2 * half
        n = max(1, round(L * 8))
        if abs(th) <= 45:
            tex = _sub(k["tube_h"], 0, n, 32)
            f = {d: tex for d in ("south", "north", "up", "down")}
            f["east"] = f["west"] = k["end"]
            box, ang = (px - half, py - t / 2, z + dz, px + half, py + t / 2, z + t + dz), th
        else:
            tex = _subv(k["tube_v"], 0, n, 32)
            f = {d: tex for d in ("south", "north", "east", "west")}
            f["up"] = f["down"] = k["end"]
            box, ang = (px - t / 2, py - half, z + dz, px + t / 2, py + half, z + t + dz), th - 90 if th > 0 else th + 90
        k.box(*box, f, "cable", (ang, "z", (px, py, z)) if ang else None)


def _plug(k, x, y, z, w, ring):
    """竖直向上的 6.35 mm 插头：尾套（两节）→ 壳体 → 色环 → 套筒 → 黑绝缘环 → 尖端。"""
    k.star((x, z), "y", y - 0.3, y + 1.0, 0.56 * w, "boot_top", "boot", "plug_boot")
    k.star((x, z), "y", y + 0.99, y + 2.2, 0.70 * w, "boot_top", "boot", "plug_boot")
    k.oct((x, z), "y", y + 2.2, y + 4.7, 0.84 * w, "shell_top", "shell", "plug")
    k.star((x, z), "y", y + 2.65, y + 3.05, 0.90 * w, "ring", "ring", "plug_ring")
    k.star((x, z), "y", y + 4.69, y + 6.1, 0.40, "sleeve_top", "sleeve", "plug")
    k.star((x, z), "y", y + 6.09, y + 6.45, 0.43, "ink_dark", "ink_dark", "plug")
    k.star((x, z), "y", y + 6.44, y + 7.2, 0.36, "sleeve_top", "sleeve", "plug")
    k.star((x, z), "y", y + 7.19, y + 7.6, 0.22, "sleeve_top", "sleeve", "plug")


def cable(cid):
    mat, loops, t, tag_rgb, tag, shell, ring = CABLES[cid]
    k = K.Kit(256, "cable")
    stripe = S.Mat((240, 150, 40), 130, 9) if cid == "speaker_cable" else None
    _tube(k, "tube", mat, max(6, round(t * 8)), stripe)
    k.add("end", 6, 6, lambda s, x, y: s.rect(x, y, x + 6, y + 6, mat, -0.8))
    metal = BLACK_METAL if shell == "black" else NICKEL

    def barrel(m, glints):
        return lambda s, x, y: [s.px(x + a, y + b, m, glints[a] - (1.4 if b in (0, 19) else 0), -0.5 if b in (0, 4, 19) else 0,
                                     slope=((a - 4.5) * 0.14, 0)) for a in range(10) for b in range(20)]
    k.add("shell", 10, 20, barrel(metal, (-1.6, -0.4, 1.4, 2.8, 1.2, 0, -0.6, 0.8, -0.4, -2)))
    k.add("shell_top", 12, 12, lambda s, x, y: s.disc(x + 6, y + 6, 9, metal, 0.8, dome=0.6))
    k.add("sleeve", 8, 12, lambda s, x, y: [s.px(x + a, y + b, NICKEL, (-1.6, 0.4, 2.8, 1.4, 0, -1.2, 0.6, -1.8)[a], 0, slope=((a - 3.5) * 0.2, 0))
                                             for a in range(8) for b in range(12)])
    k.add("sleeve_top", 8, 8, lambda s, x, y: s.disc(x + 4, y + 4, 6, NICKEL, 1.4, dome=0.8))
    k.add("ring", 12, 4, lambda s, x, y: s.panel(x, y, x + 12, y + 4, S.Mat(ring, 170, 11), 0, 0))
    k.add("boot", 12, 10, lambda s, x, y: [s.px(x + a, y + b, BOOT, (-1, 0.2, 1.6, 0.8, 0, -0.4)[a // 2]) for a in range(12) for b in range(10)])
    k.add("boot_top", 12, 12, lambda s, x, y: s.rect(x, y, x + 12, y + 12, BOOT, 0.8))

    cx, bottom = 8.0, 2.2
    for i, (r, z) in enumerate(loops):
        cy = bottom + r + i * 0.14
        _loop(k, cx + (0.0, 0.22, -0.18, 0.12)[i], cy, r, z, t)
    R0, z0 = loops[0]
    cy0 = bottom + R0
    w = {"patch_cable": 0.92, "speaker_cable": 1.2}.get(cid, 1.0)
    for x in (cx - R0, cx + R0):                                     # 两个线头从最外圈两侧向上引出
        _plug(k, x, cy0, z0 + t / 2, w, ring)

    # 魔术贴扎带：箍住线圈底部
    zf = loops[-1][1] + t + 0.2
    n = len(loops)
    top = bottom + t / 2 + 0.9 + 0.12 * n

    def velcro(s, x, y):
        s.panel(x, y, x + 16, y + 26, LOOP, 0.3, 1.0, hi=1.6, lo=-1.2)
        s.rect(x, y + 4, x + 16, y + 7, S.Mat(ring, 90, 8, 20), 0, 0.5)
        for a in range(1, 15, 3):
            s.rect(x + a, y + 9, x + a + 2, y + 10, TAPE, 2.0, 0.4)
    k.add("velcro", 16, 26, velcro)
    y0 = bottom - t / 2 - 0.2
    k.box(7.0, y0, z0 - 0.2, 9.0, top, zf, {d: k["velcro"] for d in ALL6}, "tie")
    k.box(7.25, top - 0.65, zf, 8.75, top - 0.15, zf + 0.12, {d: k["ring"] for d in ALL6 if d != "north"}, "tie_tab")

    # 吊牌：挂在扎带上，朝南（物品栏看到的一面）
    tw = 5.6 if tag else 3.0
    th = 3.0 if tag else 2.0

    def label(s, x, y):
        W, H = int(tw * 8), int(th * 8)
        card = S.Mat(tag_rgb, 70, 9, 30, S.p_flat, 0.7)
        s.panel(x, y, x + W, y + H, card, 0.3, 0, hi=1.0, lo=-1.6)
        s.disc(x + W / 2, y + 2.5, 1.6, K.HOLE, 0, -0.5, plain=True)
        if tag:
            s.text(tag, x + W // 2, y + 6, PF.ink_for(tag_rgb), scale=3, z=0.45)
        else:
            for j in (7, 11):
                s.rect(x + 4, y + j, x + W - 4, y + j + 2, K.BLACK_PLASTIC, -0.5, 0.35)
    k.add("tag", int(tw * 8), int(th * 8), label)
    ty = top + 0.35
    k.box(7.8, top - 0.2, zf - 0.2, 8.2, ty + 0.4, zf + 0.1, {d: k["ink"] for d in ALL6}, "string")
    k.box(8 - tw / 2, ty, zf + 0.12, 8 + tw / 2, ty + th, zf + 0.4,
          {"south": k["tag"], "north": k["tag"], "up": k["ink"], "down": k["ink"], "east": k["ink"], "west": k["ink"]}, "label")
    tex = K.finish(k, {})
    import gen_gear as GG
    Gr.write_model(f"item/{cid}", k.els, tex, {"display": GG.CABLE_DISPLAY, "textures": {**tex, "particle": tex["cable"]}})


def cables():
    for cid in CABLES:
        cable(cid)


# ================================================================== 拨片
def p_delrin(x, y):
    """磨砂聚甲醛：细密的错位点。"""
    a = (x + 2 * (y % 2)) % 5
    return (0.45, 0.08, 4) if a == 0 and y % 2 == 0 else (-0.45, -0.08, -4) if a == 3 and y % 2 else (0, 0, 0)


def p_shell(x, y):
    """贝母：弯曲的层带，明暗三级。"""
    v = math.sin((x + y * 0.6) * 0.16 + math.sin(y * 0.11) * 2.2) + math.sin((x * 0.3 - y) * 0.13 + 1.7)
    return (1.6, 0, 22) if v > 1.25 else (0.7, 0, 10) if v > 0.45 else (-0.8, 0, -6) if v < -0.9 else (0, 0, 0)


def p_turtle(x, y):
    """玳瑁：大块深斑。"""
    i, j = x // 2, y // 2
    v = math.sin(i * 0.36 + math.sin(j * 0.27) * 2.4) + math.sin(j * 0.29 - i * 0.17 + 0.8)
    return (1.2, 0, 4) if v > 1.2 else (-2.2, 0, 0) if v < -1.05 else (-1.0, 0, 0) if v < -0.45 else (0, 0, 0)


# (后缀, 厚度字, 颜色, 料)
PICKS = [("", None, (232, 120, 40), "delrin"), ("_050", "0.50", (214, 42, 42), "pearl"), ("_060", "0.60", (232, 120, 40), "delrin"),
         ("_073", "0.73", (236, 200, 40), "delrin"), ("_088", "0.88", (40, 140, 70), "turtle"), ("_100", "1.00", (40, 80, 190), "pearl"),
         ("_114", "1.14", (120, 60, 170), "turtle")]
PICK_MATS = {"delrin": (112, 10, p_delrin), "pearl": (222, 16, p_shell), "turtle": (214, 12, p_turtle)}
# 轮廓控制点：从尖（下）到宽肩（上）(y, 半宽)，按 0.25 一行插值
PICK_PROFILE = [(3.5, 0.45), (4.0, 1.05), (5.0, 1.9), (6.0, 2.65), (7.0, 3.35), (8.0, 3.9), (9.0, 4.32), (10.0, 4.52),
                (10.75, 4.52), (11.5, 4.2), (12.0, 3.7), (12.5, 2.8), (12.75, 1.9)]


def _half(y):
    for (y0, a), (y1, b) in zip(PICK_PROFILE, PICK_PROFILE[1:]):
        if y <= y1:
            return a + (b - a) * max(0.0, y - y0) / (y1 - y0)
    return PICK_PROFILE[-1][1]


PICK_ROWS = [(3.5 + i * 0.25, round(_half(3.5 + i * 0.25 + 0.125) * 8) / 8) for i in range(37)]
DIGITS = {"0": (".###.", "##.##", "##.##", "##.##", "##.##", "##.##", ".###."),
          "1": ("..##.", ".###.", "..##.", "..##.", "..##.", "..##.", ".####"),
          "3": ("####.", "...##", "...##", ".###.", "...##", "...##", "####."),
          "4": ("...##", "..###", ".#.##", "##.##", "#####", "...##", "...##"),
          "5": ("#####", "##...", "####.", "...##", "...##", "##.##", ".###."),
          "6": (".###.", "##...", "##...", "####.", "##.##", "##.##", ".###."),
          "7": ("#####", "...##", "...##", "..##.", "..##.", ".##..", ".##.."),
          "8": (".###.", "##.##", "##.##", ".###.", "##.##", "##.##", ".###."),
          ".": ("..", "..", "..", "..", "..", "##", "##")}


def _digits(s, text, cx, y, rgb, z, k=2):
    w = sum(len(DIGITS[c][0]) + 1 for c in text) - 1
    x = cx - w * k // 2
    for c in text:
        for j, row in enumerate(DIGITS[c]):
            for i, bit in enumerate(row):
                if bit == "#":
                    for a in range(k):
                        for b in range(k):
                            s.set(x + i * k + a, y + j * k + b, rgb, 150, 10, z)
        x += (len(DIGITS[c][0]) + 1) * k


def _pick_px():
    """像素轮廓（128 见方，8px = 1 单位）：{(x, y)}。"""
    return {(x, 127 - int(y0 * 8) - j) for y0, hw in PICK_ROWS for j in range(2)
            for x in range(int(round((8 - hw) * 8)), int(round((8 + hw) * 8)))}


def _pick_surf(color, gauge, kind):
    smooth, f0, pat = PICK_MATS[kind]
    mat = S.Mat(color, smooth, f0, 0, pat, 0.95)
    s = S.Surf(128)
    cells = _pick_px()

    def depth(x, y):                                                # 离轮廓几像素
        for d in range(1, 6):
            if any((x + dx * d, y + dy * d) not in cells for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                return d
        return 6
    for y in range(128):                                            # 整张先铺满：侧面取样不会落在透明处
        for x in range(128):
            s.px(x, y, mat, -0.4)
    for x, y in cells:
        d = depth(x, y)
        up = (x, y - 4) not in cells or (x - 4, y) not in cells
        if d <= 3:                                                  # 倒角：左上亮、右下暗
            sx = -1 if x < 62 else 1 if x > 66 else 0
            s.px(x, y, mat, (1.9 if up else -1.5) if d <= 2 else (0.9 if up else -0.6), -1.6 + 0.45 * d, slope=(sx * 0.5, -0.5 if y < 50 else 0.5))
    # 模压防滑纹：肩部一组凸点
    for row, n in enumerate((6, 5, 4)):
        for i in range(n):
            x, y = 64 - n * 4 + i * 8 + 2, 36 + row * 5
            s.rect(x, y, x + 3, y + 3, mat, 0.2, 0.5, plain=True)
            s.px(x, y, mat, 2.4, 0.9, plain=True)
            s.px(x + 1, y, mat, 1.4, 0.9, plain=True)
            s.px(x + 2, y + 2, mat, -2.0, 0.4, plain=True)
            s.px(x + 1, y + 2, mat, -1.4, 0.4, plain=True)
    lum = 0.299 * color[0] + 0.587 * color[1] + 0.114 * color[2]
    ink = (252, 250, 240) if lum < 160 else (46, 32, 12)
    if gauge:
        if lum < 160:                                               # 深色底：字下压一道影子
            _digits(s, gauge, 65, 57, S.mix(color, (0, 0, 0), 0.6), 0.1)
        _digits(s, gauge, 64, 56, ink, 0.35)
        s.text("MM", 64, 73, ink, scale=1, z=0.3)
    else:                                                           # 默认拨片：一枚音符压印
        for x0, y0, w, h in ((66, 54, 3, 18), (69, 56, 3, 3), (72, 59, 2, 5), (60, 70, 8, 5), (61, 69, 6, 7)):
            s.rect(x0, y0, x0 + w, y0 + h, S.Mat(ink, smooth, f0), 0, 0.35)
    return s


def _pick_elements():
    els = []

    def box(x0, x1, y0, y1, z0, z1, name):
        uv = [x0, 16 - y1, x1, 16 - y0]
        e = 0.125                                                    # 侧面只取紧挨边缘的一条，不把正面的字压扁贴上去
        faces = {"north": ("pick", uv), "south": ("pick", uv), "west": ("pick", [x0, uv[1], x0 + e, uv[3]]),
                 "east": ("pick", [x1 - e, uv[1], x1, uv[3]]), "up": ("pick", [x0, uv[1], x1, uv[1] + e]),
                 "down": ("pick", [x0, uv[3] - e, x1, uv[3]])}
        els.append(K.el(x0, y0, z0, x1, y1, z1, faces, name))
    rows = PICK_ROWS
    for i, (y0, hw) in enumerate(rows):
        box(8 - hw, 8 + hw, y0, y0 + 0.25, 7.82, 8.18, "edge")       # 薄的刃口
        near = [rows[j][1] for j in (i - 2, i + 2) if 0 <= j < len(rows)]
        inner = min(near + [hw]) - 0.25 if len(near) == 2 else 0
        if inner > 0.2:                                              # 中间厚：倒角
            box(8 - inner, 8 + inner, y0 + 0.013, y0 + 0.263, 7.66, 8.34, "body")
    return els


def picks():
    import gen_accessories as GA
    for suf, gauge, color, kind in PICKS:
        rel = f"item/accessory/pick{suf}"
        _save(_pick_surf(color, gauge, kind), rel)
        m = GA._pick_model(rel)                                      # 沿用 parent / display
        m["elements"] = _pick_elements()
        _json(f"models/item/pick{suf}", m)


# ================================================================== 背带图标（32 像素，逐点摆）
LEATHER = S.Mat((122, 76, 42), 104, 9, 30, S.p_tolex, 0.45)
BUCKLE = S.Mat(None, 230, 255, 0, colors=S.CHROME_RAMP)


def _strap_surf(rgb):
    """手里拿的背带 = 物品栏图标同一张画（gen_icons.strap），这里按部位配光影材质：织带糙、皮头半哑、调节扣是金属。"""
    import gen_icons
    img = gen_icons.strap(rgb).convert("RGBA").load()
    s = S.Surf(32, ppu=2)
    web, buckle = S.Mat(rgb, 66, 8, 40, S.p_flat, 0.95), BUCKLE
    ys = [y for y in range(32) if any(img[x, y][3] > 128 for x in range(32))]
    top = ys[0] + 1                                                 # 去掉描边那一行
    for y in range(32):
        for x in range(32):
            c = img[x, y]
            if c[3] <= 128:
                continue
            metal = top + 12 <= y < top + 16 and max(c[:3]) - min(c[:3]) < 40 and x < 16 and max(c[:3]) > 90
            m = buckle if metal else LEATHER if y < top + 9 else web
            s.px(x, y, m, 0, 1.6 if metal else 0.7 if m is LEATHER else 0.2)
            s.rgb[y * 32 + x] = c[:3]
    return s


def straps():
    from gen_straps import COLORS
    for cid, _, _, rgb in COLORS:
        _save(_strap_surf(rgb), f"item/strap/{cid}")
        _json(f"models/item/strap_{cid}", {"parent": "minecraft:item/generated",
                                          "textures": {"layer0": f"{Gr.MOD}:item/strap/{cid}"}})


def string_pack():
    """一包琴弦：和物品栏图标同一张画（gen_icons.strings）。纸袋哑光，圆窗蒙着亮膜，里面的弦和下面的球头是金属。"""
    import gen_icons
    img = gen_icons.strings().convert("RGBA").load()
    paper, coil = S.Mat((60, 80, 130), 72, 8, 36, S.p_flat, 0.8), S.Mat(None, 205, 230, 0, colors=S.STEEL_RAMP)
    film = S.Mat((30, 36, 60), 224, 10)
    s = S.Surf(32, ppu=2)
    for y in range(32):
        for x in range(32):
            c = img[x, y]
            if c[3] > 128:
                d = math.hypot(x - 15.5, y - 17)
                metal = (d < 8.6 and sum(c[:3]) > 330) or (y == 28 and 7 <= x <= 24)
                s.px(x, y, coil if metal else film if d < 8.6 else paper, 0, 0.6 if metal else -0.6 if d < 8.6 else 0.2)
                s.rgb[y * 32 + x] = c[:3]
    _save(s, "item/accessory/guitar_strings")


# ================================================================== 唱片：只写 _n/_s（本体像素不动）
VINYL_M = S.Mat((60, 60, 60), 224, 12)
PAPER_M = S.Mat((200, 200, 190), 62, 8, 40)
RIM_M = S.Mat((220, 170, 50), 208, 231)


def disc_maps():
    """黑胶亮、纸标签哑、母带金边是金属。按 gen_accessories 的像素角色分材质。"""
    import gen_accessories as GA
    for name, master, label_only in (("blank_disc", False, False), ("master_disc", True, False), ("master_disc_label", True, True)):
        s = S.Surf(16, ppu=1)
        for y in range(16):
            for x in range(16):
                role = GA._disc_role(x, y)
                if role is None or (label_only and role not in ("label", "label_shade")):
                    continue
                if role in ("label", "label_shade") and (label_only or not master):
                    s.px(x, y, PAPER_M, 0, 0.3)
                elif master and role in ("lip", "bottom"):
                    s.px(x, y, RIM_M, 0, 0 if role == "lip" else -0.4)
                else:
                    s.px(x, y, VINYL_M, 0, {"groove": -0.35, "hole": -0.8, "outline": -0.4, "bottom": -0.5}.get(role, 0),
                         ds=-40 if role == "groove" else 0)
        _, n, sp = s.images()
        base = os.path.join(Gr.ASSETS, "textures", "item", "disc", name)
        os.makedirs(os.path.dirname(base), exist_ok=True)
        n.save(base + "_n.png")
        sp.save(base + "_s.png")


def main():
    pedalboards()
    cables()
    picks()
    straps()
    string_pack()
    disc_maps()


if __name__ == "__main__":
    main()
