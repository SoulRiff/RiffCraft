"""
空心琴与木吉他的零件：音孔（真的挖下去，玫瑰花饰盖住格子边）、f 孔、贴面琴桥、悬浮琴桥与摇把尾件、镂空尾件、
雕花护板的图案、琴头上的长条名牌、侧板上的小旋钮；以及云杉 / 玫瑰木 / 椭圆日落色的漆。

只经由 luthier 使用（luthier 的规格表要用这里的外形和材质），不单独先导入。
尺寸都是毫米，照厂家正面照叠网格读出来的（和 outlines 里同一坐标系：x 高音侧为正，y 从琴尾往上）；标"估计"的没有资料。
每把琴用哪几样写在 luthier.SPECS 里：soundhole / fholes / bridge / tail / guard_part.art / head.plate / side_knobs。
"""
import math

from . import luthier as L
from . import outlines as O
from . import setneck as SN
from . import surface as S

U = O.MM_PER_UNIT
P = 16
DARK = (20, 15, 14)


# ------------------------------------------------------------------ 木头与漆
def p_spruce(seam):
    """云杉面板：很细、很匀的直纹，靠合缝密、往外疏；只差一级明暗，偶尔一条深的。"""
    def pattern(x, y):
        if x == seam:
            return -1, 0, 0
        k = 0 if x < seam else 1
        d = int(math.floor(x + 0.9 * math.sin(y * 0.013 + 1.9 * k)))
        v = S._h(d, k, 71)
        if v < 0.10:
            return -1, 0, 0
        if v < 0.30 and S._h(d, (y + int(S._h(d, 5, 72) * 40)) // 44, 73) > 0.35:
            return -1, 0, 0
        return (1 if v > 0.80 else 0), 0, 0
    return pattern


def p_rosewood(seam):
    """玫瑰木背侧板：深色宽窄不一的长条，缓缓摆动，两块板对拼。"""
    def pattern(x, y):
        a = abs(x - seam) if seam >= 0 else x
        d = a + 2.2 * math.sin(y * 0.016 + a * 0.05) + 1.1 * math.sin(y * 0.041)
        n = int(d // 3)
        v = S._h(n, 1, 81)
        if S._h(int(d), (y + int(S._h(int(d), 2, 82) * 30)) // 26, 83) < 0.10:
            return -2, 0, 0
        return (-1 if v < 0.34 else 1 if v > 0.74 else 0), 0, 0
    return pattern


def p_sparkle(x, y):
    """金葱包边：一粒一粒的反光。"""
    v = S._h(x, y, 91)
    return (2, 0.2, 20) if v > 0.78 else (-1, -0.1, -20) if v < 0.25 else (0, 0, 0)


def p_herring(x, y):
    """人字纹：两列一组，斜着的黑白短条。"""
    return (3, 0, 0) if (y + (x % 2) * 1) % 4 < 2 else (-3, 0, 0)


GOLD_SPARKLE = S.Mat(None, 214, 24, 0, p_sparkle, colors=[(120, 62, 14), (150, 82, 20), (178, 104, 28), (202, 126, 38), (222, 152, 58), (240, 186, 92), (252, 220, 140)])
HERRING = S.Mat(None, 180, 11, 0, p_herring, colors=[(48, 38, 32)] * 3 + [(140, 120, 92)] + [(226, 210, 172)] * 3)
ABALONE = S.Mat(None, 214, 16, 0, lambda x, y: SN.p_shell(x, y), colors=[(84, 96, 108), (108, 126, 130), (128, 150, 146), (164, 182, 172), (194, 204, 190), (214, 204, 212), (238, 236, 230)])


def _ramp7(c, dark, light, k=1.0):
    return [S.mix(c, dark, t * k) for t in (0.40, 0.26, 0.12, 0)] + [S.mix(c, light, t * k) for t in (0.12, 0.22, 0.34)]


def finish(body, color, face):
    """acoustic：面板、背侧板、琴颈三种木头；lobe：椭圆日落色（色环个数任意）。"""
    from . import guitar as G
    o = body.spec["finish"]
    base = G._rgb(color["rgb"])
    seam = int(round((8 - body.x0 if face == "front" else body.x1 - 8) * P))
    wood = lambda c, pat, k=1.0, sm=236: S.Mat(None, sm, 11, 0, pat, colors=_ramp7(c, (60, 24, 14), (255, 228, 180), k))
    kinds = {"rosewood": lambda c, at: wood(c, p_rosewood(at), 1.1), "flame": lambda c, at: wood(c, SN.p_flame(at if at >= 0 else 0), 0.8), "maple": lambda c, at: wood(c, S.p_ash(at), 0.55),
             "spruce": lambda c, at: wood(c, p_spruce(at), 0.62), "mahogany": lambda c, at: SN.stained(c)}
    kind, rgb = o["back"][0], o["back"][1] or base
    neck = kinds[o["neck"][0]](o["neck"][1] or base, -99)
    edge = kinds[kind](o.get("side") or rgb, -99)
    top_kind = o.get("grain", "spruce")
    pick = kinds[kind] if face == "back" else kinds[top_kind]
    cols = o.get("rings", {}).get(color["id"]) if face == "front" or o.get("both") else None      # 按配色分：没写的就是单色
    if cols:
        mats = [pick(c, seam) for c in cols]
    else:
        mats = [pick(rgb if face == "back" else base, seam)]
    out = {"mats": mats, "bright": [S.Mat(None, m_.smooth, m_.f0, 0, m_.pattern, colors=[SN.lifted(c) for c in m_.colors]) for m_ in mats], "edge": edge, "neck": neck, "quiet": 0,
           "grain": True, "edge_grain": True}
    if o.get("head"):
        out["head"] = o["head"]
    return out


def lobe_ring(body, x, y):
    """椭圆日落色：离亮心多远（0 中心，1 外缘），再和离边多近取大的——琴边一圈总是最深。"""
    b = body.spec["burst"]
    mx, my = (x - 8) * U, y * U
    q = min(math.hypot((mx - cx) / rx, (my - cy) / ry) for (cx, cy), (rx, ry) in [(b["at"], b["r"]), *b.get("more", ())])      # 上半身另有一块亮心时取近的
    if b.get("rim"):
        q = max(q, 1.02 - L.poly_dist(body.poly, x, y) * U / b["rim"])
    return sum(q < lim for lim in b["limits"])


def lacquer(rgb, grain="plain"):
    """琴头贴面：亮光漆下的木头。"""
    return S.Mat(rgb, 232, 11, 0, S.p_rosewood if grain == "rosewood" else S.p_flat, 0.8)


PLEXI = S.Mat(None, 226, 40, 0, S.p_flat, colors=[(132, 86, 30), (160, 110, 42), (186, 136, 58), (208, 160, 76), (222, 180, 98), (236, 202, 128), (250, 228, 170)])      # 背面喷金的透明护板
RED_SHELL = S.Mat(None, 190, 11, 0, S.p_tortoise, colors=[(30, 10, 10), (44, 14, 12), (60, 18, 15), (78, 24, 18), (98, 32, 22), (120, 42, 26), (142, 54, 32)])
ROSE_GUARD = S.Mat((74, 42, 34), 200, 10, 0, S.p_rosewood, 0.8)


# ------------------------------------------------------------------ 像素外形
def stroke(pts):
    """粗细会变的折线：[(x, y, 宽)]，返回判断一点在不在里面的函数。"""
    def hit(mx, my):
        for (ax, ay, aw), (bx, by, bw) in zip(pts, pts[1:]):
            dx, dy = bx - ax, by - ay
            t = max(0.0, min(1.0, ((mx - ax) * dx + (my - ay) * dy) / ((dx * dx + dy * dy) or 1)))
            if math.hypot(mx - ax - t * dx, my - ay - t * dy) <= (aw + (bw - aw) * t) / 2:
                return True
        return False
    return hit


def disc(x, y, r):
    return lambda a, b: math.hypot(a - x, b - y) <= r


def poly(pts):
    return lambda a, b: L._inside(pts, a, b)


def either(*fs):
    return lambda a, b: any(f(a, b) for f in fs)


def mask(hit, box):
    """外形函数 → 像素集合。box 是毫米范围；返回 (像素, x0, y1)，单位坐标对齐到像素格。"""
    x0, y0, x1, y1 = box
    a, b = math.floor((8 + x0 / U) * P), math.ceil((8 + x1 / U) * P)
    c, d = math.floor(y0 / U * P), math.ceil(y1 / U * P)
    px = {(i - a, d - 1 - j) for i in range(a, b) for j in range(c, d) if hit(((i + 0.5) / P - 8) * U, (j + 0.5) / P * U)}
    px = {p for p in px if sum((p[0] + e, p[1] + f) in px for e, f in ((1, 0), (-1, 0), (0, 1), (0, -1))) >= 2}
    u, v = min(p[0] for p in px), min(p[1] for p in px)
    return {(p[0] - u, p[1] - v) for p in px}, (a + u) / P, (d - v) / P


def slab(els, A, key, shape, z0, z1, mat, side, name, boxes=8, paint=None, tone=0, hi=1.3, lo=-1.3, back=False):
    """任意外形的平板：正面一张镂空贴图（外形到一像素），厚度由下面几只盒子给出。paint(s, x, y, px)：在板面上另画东西。"""
    px, x0, y1 = shape
    w, h = max(u for u, _ in px) + 1, max(v for _, v in px) + 1

    def face(s, x, y):
        for u, v in px:
            up = (u - 1, v) not in px or (u, v - 1) not in px
            low = (u + 1, v) not in px or (u, v + 1) not in px
            s.px(x + u, y + v, mat, tone + (hi if up else lo if low else 0), 0)
        if paint:
            paint(s, x, y, px)
    uv = A.add(key, w, h, face)
    f = {"south": uv}
    if back:
        f["north"] = (uv[0], [uv[1][2], uv[1][1], uv[1][0], uv[1][3]])
    els.append(L.el(x0, y1 - h / P, z1, x0 + w / P, y1, z1, f, name=name))
    cells = {(u // 2, v // 2) for u, v in px}
    cells = {(i, -1 - j) for i, j in cells if all((2 * i + a, 2 * j + b) in px for a in (0, 1) for b in (0, 1))}
    rects = L.cover(cells) if cells else []
    slab.rects = [(x0 + a / 8, y1 + b / 8, x0 + c / 8, y1 + d / 8) for a, b, c, d in rects]      # 给接触阴影用：跟着外形走，不是一整块方的
    for i0, j0, i1, j1 in rects[:boxes]:
        els.append(L.el(x0 + i0 / 8, y1 + j0 / 8, z0, x0 + i1 / 8, y1 + j1 / 8, z1 - 0.004, L.side_faces(side), name=name + "_side"))
    return x0, y1 - h / P, x0 + w / P, y1


def flat_side(A, key, mat):
    return A.add(key, 4, 4, lambda s, x, y: s.panel(x, y, x + 4, y + 4, mat, 0, 0, 0.8, -0.8))


# ------------------------------------------------------------------ 音孔、f 孔
def hole_cells(o):
    """音孔下面要挖掉的格子：碰到圆的都挖，锯齿由盖在上面的花饰遮住。"""
    (mx, my), r = o["at"], o["r"] / U
    x, y = 8 + mx / U, my / U
    n = int(r / L.C) + 3
    ci, cj = int(math.floor((x - L.X.GX) / L.C)), int(math.floor(y / L.C))
    out = set()
    for i in range(ci - n, ci + n + 1):
        for j in range(cj - n, cj + n + 1):
            dx = max(L.cx0(i) - x, 0, x - L.cx0(i) - L.C)
            dy = max(L.cy0(j) - y, 0, y - L.cy0(j) - L.C)
            if math.hypot(dx, dy) < r:
                out.add((i, j))
    return out


def soundhole(els, A, tex, body, o):
    """音孔里面：暗的背板、一道横梁、一张没有字的纸标；四壁也是暗的。外面一圈花饰（由里到外 [(颜色或材质, 几像素)]）。"""
    s, ris = tex["body"], tex["body_riser"]
    (mx, my), r = o["at"], o["r"]
    inner = S.Mat(None, 12, 4, 30, p_rosewood(-1), colors=[S.mix(o["inside"], (0, 0, 0), t) for t in (0.86, 0.80, 0.74, 0.68, 0.62, 0.56, 0.5)])
    wall = S.Mat(None, 12, 4, 30, colors=[S.mix(o["inside"], (0, 0, 0), t) for t in (0.92, 0.88, 0.84, 0.80, 0.76, 0.72, 0.68)])
    paper = S.Mat((150, 138, 112), 40, 9, 20)
    n4 = int(L.C * P)
    for c in body.hole:
        u0, v0 = body.px("front", L.cx0(c[0]) + 0.03), body.py(L.cy0(c[1]) + 0.03)
        for a in range(n4):
            for b in range(n4):
                u, v = u0 + a, v0 - b
                x, y = ((body.x0 + (u + 0.5) / P) - 8) * U - mx, (body.y1 - (v + 0.5) / P) * U - my
                s.px(u, v, inner, -1 if y > r * 0.5 or x < -r * 0.55 else 0, -2, ao=120)
                if abs(y + r * 0.62) < 4:                            # 横梁
                    s.px(u, v, inner, 2, -1.5, ao=140)
                elif abs(x) < r * 0.36 and -r * 0.36 < y < r * 0.34:       # 纸标：四周留一道暗边，两行淡淡的横线
                    s.px(u, v, paper, -2 if abs(y - r * 0.12) < 1.2 or abs(y + r * 0.10) < 1.2 else 0, -1.8, ao=150)
        for u in range(u0 - 2, u0 + n4 + 2):
            for v in range(v0 - n4 - 1, v0 + 3):
                ris.px(u, v, wall, 0, 0, slope=(0.6, 0))
    rows = [m for m, n in ((m, n) for m, n in o["rings"]) for _ in range(n)]
    mats = [m if m is None or isinstance(m, S.Mat) else S.Mat(m, 196, 11) for m in rows]
    top = body.coat_mats[min(len(body.coat_mats) - 1, lobe_ring(body, 8 + mx / U, (my + r) / U) if body.spec["burst"].get("by") == "lobe" else 0)]
    d = int(round(r / U * P)) * 2 + 2 * len(rows)
    x, y = 8 + mx / U, my / U
    x0, y1 = round((x - d / 2 / P) * P) / P, round((y + d / 2 / P) * P) / P
    bu, bv = int(round((x0 - body.x0) * P)), int(round((body.y1 - y1) * P))

    def ring(q, u, v):
        for a in range(d):
            for b in range(d):
                e = math.hypot(a + 0.5 - d / 2, b + 0.5 - d / 2) - (d / 2 - len(rows))
                k = int(math.floor(e))
                if 0 <= k < len(rows):
                    m = mats[k]
                    if m is None or rows[k] is None:
                        i = (bv + b) * s.w + bu + a                  # 露出面板：和下面同一像素
                        q.rgb[(v + b) * q.w + u + a] = s.rgb[i] or top.colors[3]
                        q.spec[(v + b) * q.w + u + a] = s.spec[i]
                    else:
                        q.px(u + a, v + b, m, 0.5 if a + b < d and k == 0 else 0, 0)
    A.add("rosette", d, d, ring)
    els.append(L.el(x0, y1 - d / P, body.z1 + 0.008, x0 + d / P, y1, body.z1 + 0.008, {"south": A["rosette"]}, name="rosette"))


def fholes(tex, body, shapes):
    """f 孔 / 猫眼孔：切穿面板的口子，里面近乎全黑；朝左上的一侧压着影子，朝右下的一侧露出一像素面板的断面。"""
    s, ris = tex["body"], tex["body_riser"]
    pit = S.Mat(None, 36, 8, 16, colors=[(6, 5, 6), (9, 7, 8), (13, 10, 10), (18, 14, 13), (26, 20, 17), (36, 27, 22), (46, 35, 28)])
    for hit, box in shapes:
        px, x0, y1 = mask(hit, box)
        u0, v0 = int(round((x0 - body.x0) * P)), int(round((body.y1 - y1) * P))
        for u, v in px:
            if (u, v - 1) not in px or (u - 1, v) not in px:
                t = -1
            elif (u + 1, v) not in px or (u, v + 1) not in px:
                t = 3
            else:
                t = 0
            s.px(u0 + u, v0 + v, pit, t, -2.2 if t < 3 else -1.0, ao=130)
            if ris.rgb[(v0 + v) * ris.w + u0 + u]:                   # 口子跨过拱面台阶的地方，立面也是黑的
                ris.px(u0 + u, v0 + v, pit, 0, 0, ao=130)
        edge = {(u + a, v + b) for u, v in px for a, b in ((1, 0), (0, 1), (1, 1))} - px
        for u, v in edge:                                             # 口子右下沿的亮棱
            i = (v0 + v) * s.w + u0 + u
            if s.rgb[i]:
                s.rgb[i] = S.mix(s.rgb[i], (255, 236, 214), 0.16)


F_ES = (either(disc(-77, 280, 8.5), stroke([(-77, 286, 6), (-84, 293, 6), (-92, 284, 8), (-99, 262, 10), (-107, 225, 13), (-119, 192, 10), (-131, 167, 8), (-139, 158, 6), (-147, 164, 6)]), disc(-146, 170, 9),
               stroke([(-96, 230, 5), (-118, 220, 5)])), (-160, 145, -64, 302))
F_FALCON = (either(disc(-71, 290, 9), stroke([(-71, 297, 6), (-79, 304, 6), (-88, 294, 8), (-94, 272, 10), (-100, 226, 13), (-110, 184, 10), (-120, 158, 8), (-128, 149, 6), (-137, 154, 6)]), disc(-137, 160, 9.5),
                   stroke([(-88, 230, 5), (-112, 220, 5)])), (-152, 138, -56, 314))
SLASH_RICK = (poly([(-81, 274), (-76, 272), (-69, 249), (-93, 220), (-113, 186), (-127, 152), (-135, 129), (-143, 129), (-142, 147), (-129, 191), (-110, 235), (-88, 270)]), (-148, 124, -64, 280))
# 拱面的平台：照五金实测位置圈出来（估计）
ARCH_ES = [(-30, 424), (-34, 392), (-62, 372), (-66, 336), (-62, 300), (-66, 262), (-92, 222), (-110, 170), (-96, 118), (-50, 84), (50, 84), (96, 118), (110, 170), (92, 222), (66, 262), (62, 300), (66, 336), (62, 372), (34, 392), (30, 424)]
ARCH_FALCON = [(-30, 500), (-36, 440), (-66, 400), (-74, 350), (-70, 300), (-84, 250), (-112, 196), (-116, 140), (-92, 84), (-45, 50), (45, 50), (92, 84), (116, 140), (112, 196), (84, 250), (70, 300), (74, 350), (66, 400), (36, 440), (30, 500)]
GUARD_ES = [(29, 428), (48, 423), (65, 411), (73, 393), (79, 363), (96, 323), (113, 291), (115, 271), (108, 255), (94, 251), (67, 261), (47, 263), (47, 309), (29, 309), (29, 371), (47, 371), (47, 405), (29, 405)]
GUARD_FALCON = [(30, 433), (40, 424), (65, 416), (78, 404), (85, 379), (92, 349), (110, 314), (122, 284), (127, 259), (122, 239), (110, 224), (95, 222), (75, 232), (52, 244), (52, 330), (30, 340), (30, 380), (30, 410)]
GUARD_RICK = [(29, 326), (44, 326), (74, 306), (108, 270), (137, 230), (157, 191), (168, 147), (165, 108), (147, 74), (108, 46), (83, 69), (64, 103), (52, 147), (48, 186), (48, 230), (29, 245)]
GUARD_RICK_UP = [(160, 210), (100, 208), (78, 186), (62, 150), (72, 108), (92, 76), (108, 54), (140, 76), (158, 110), (162, 146), (158, 180)]
GUARD_D = [(48, 404), (65, 402), (90, 385), (110, 355), (122, 310), (127, 265), (118, 240), (95, 234), (60, 237), (42, 250), (33, 275), (35, 310), (55, 318), (68, 345), (65, 380)]
GUARD_J = [(33, 505), (60, 505), (85, 490), (98, 460), (108, 425), (122, 408), (108, 385), (103, 350), (118, 320), (140, 290), (148, 270), (135, 252), (115, 256), (75, 264), (40, 264), (32, 280), (32, 334), (54, 346), (68, 370), (68, 410),
           (54, 434), (33, 445)]
GUARD_T = [(28, 408), (46, 401), (60, 384), (66, 362), (64, 335), (66, 308), (84, 275), (97, 248), (93, 230), (65, 236), (28, 239), (8, 252), (6, 282), (18, 292), (40, 304), (58, 324), (62, 356), (52, 386), (36, 400)]
BELLY = [(-78, 192), (-78, 226), (78, 226), (78, 192), (50, 192), (30, 187), (-30, 187), (-50, 192)]
WING = [(-70, 230), (-42, 224), (42, 224), (70, 230), (78, 200), (52, 202), (24, 186), (0, 182), (-24, 186), (-52, 202), (-78, 200)]
MOUSTACHE = either(poly([(-40, 210), (-40, 251), (40, 251), (40, 210), (20, 205), (0, 208), (-20, 205)]),
                   *[stroke([(d * 36, 230, 34), (d * 56, 222, 26), (d * 70, 212, 20), (d * 82, 212, 15), (d * 89, 222, 11), (d * 86, 234, 8)]) for d in (-1, 1)])


def moustache_pearl(s, x, y, px):
    """琴桥中间两边各两块贝母。"""
    w = max(u for u, _ in px) + 1
    m_ = S.Mat((220, 214, 198), 196, 14, 0, SN.p_shell, 0.8)
    for a in (21, 27):
        for u0 in (a, w - a - 4):
            for u in range(4):
                for v in range(5):
                    s.px(x + u0 + u, y + 10 + v, m_, 0.8 if v == 0 else 0, 0.05)


HEAD_RICK = O._HEADSTOCKS["rick"]
BLADE_RICK = [(-8, 8), (9, 8), (9, 40), (8, 80), (8, 120), (10, 150), (12, 166), (4, 168), (-4, 158), (-9, 140), (-11, 118), (-9, 92), (-7, 60), (-9, 32)]


def both_sides(hit, box):
    return [(hit, box), (lambda a, b: hit(-a, b), (-box[2], box[1], -box[0], box[3]))]


# ------------------------------------------------------------------ 琴桥
def _pins(els, A, y, z, xs, rgb, dot=None):
    m_ = S.Mat(rgb, 190, 12)

    def top(s, u, v):
        for a in range(3):
            for b in range(3):
                s.px(u + a, v + b, m_, 1.2 if a + b < 2 else -1.4 if a + b > 2 else 0, 0.1)
        if dot:
            s.px(u + 1, v + 1, S.Mat(dot, 150), 0, 0.1)
    A.add("pin_top", 3, 3, top)
    A.add("pin_side", 3, 2, lambda s, u, v: s.rect(u, v, u + 3, v + 2, m_, -0.6))
    for x in xs:
        x = (math.floor(x * P) + 0.5) / P
        SN.box(els, x - 1.5 / P, y - 1.5 / P, z, x + 1.5 / P, y + 1.5 / P, z + 0.07, A["pin_top"], A["pin_side"], "bridge_pin")


def _saddle(els, A, by, z, half, HB, rgb=(236, 228, 206)):
    """骨质下弦枕：低音侧靠琴尾一点，三段错成斜线。"""
    m_ = S.Mat(rgb, 170, 11)
    A.add("bone", 12, 3, lambda s, u, v: [s.px(u + a, v + b, m_, (1.2, 0.2, -1.2)[b]) for a in range(12) for b in range(3)])
    A.add("bone_s", 4, 3, lambda s, u, v: s.rect(u, v, u + 4, v + 3, m_, -0.4))
    for k in range(3):
        a, b = 8 - half + k * 2 * half / 3, 8 - half + (k + 1) * 2 * half / 3
        dy = (k - 1) / P
        SN.box(els, a, by - 1.5 / P + dy, z, b, by + 1.5 / P + dy, z + 0.13, A["bone"], A["bone_s"], "saddle")


def pin_bridge(els, A, body, by, spec, HB, HW, marks):
    """贴面琴桥（木头，直接粘在面板上）：外形 mm + 中间高起的一块 + 下弦枕 + 六颗弦钉。"""
    o = spec["bridge_part"]
    z1 = body.z1
    wood = S.Mat(None, 150, 9, 0, S.p_rosewood, colors=_ramp7(o["rgb"], (0, 0, 0), (196, 160, 130), 0.8))
    side = flat_side(A, "br_side", wood)
    shape = o["shape"]
    x0, y0, x1, y1 = slab(els, A, "bridge", mask(shape, o["box"]), z1, z1 + 0.17, wood, side, "bridge", boxes=o.get("boxes", 7), paint=o.get("inlay"), hi=1.0, lo=-1.2)
    marks.append((0, slab.rects))
    a, b, c, d = (v / U for v in o["block"])                         # 中间厚的一块
    w, h = int(round((c - a) * P)), int(round((d - b) * P))
    xa, yb = round((8 + a) * P) / P, round(d * P) / P

    def block(s, u, v):
        s.panel(u, v, u + w, v + h, wood, 0, 0, 1.0, -1.2)
        if o.get("block_inlay"):
            o["block_inlay"](s, u, v, w, h)
    A.add("br_block", w, h, block)
    SN.box(els, xa, yb - h / P, z1 + 0.1, xa + w / P, yb, z1 + 0.25, A["br_block"], side, "bridge")
    _saddle(els, A, by, z1 + 0.25, HB + 0.09, HB)
    xs = [8 - HB + k * 2 * HB / 5 for k in range(6)]
    _pins(els, A, spec["tail_mm"] / U, z1 + 0.25, xs, o.get("pin", (232, 226, 208)), o.get("pin_dot"))


def ebony_bridge(els, A, body, by, spec, HB, HW, marks):
    """浮动琴桥：两头翘的乌木底座架在拱面上，两只滚花轮托着金属横杆，杆上六只可以左右挪的滚轮。"""
    shiny, satin, screw_ = HW
    z1 = body.z1
    wood = SN.black((38, 30, 30), 150)
    side = flat_side(A, "eb_side", wood)
    m = by * U
    shape = mask(poly([(-68, m - 7), (-30, m - 5), (30, m - 5), (70, m - 3), (70, m + 12), (30, m + 8), (-30, m + 8), (-68, m + 7)]), (-72, m - 10, 74, m + 14))
    b = slab(els, A, "eb_base", shape, body.top(8 - 1.9, by, 8 + 1.9, by)[1], z1 + 0.13, wood, side, "bridge", boxes=4)
    marks.append((0, slab.rects))
    A.add("eb_bar", 36, 4, lambda s, x, y: [s.px(x + a, y + c, shiny, (1.6, 0.6, -0.6, -1.8)[c], 0) for a in range(36) for c in range(4)])
    SN.box(els, 8 - 1.125, by - 2 / P, z1 + 0.19, 8 + 1.125, by + 2 / P, z1 + 0.29, A["eb_bar"], A["chrome_v"], "tom")
    A.add("eb_wheel", 9, 9, lambda s, x, y: (L.turned_top(9, shiny, 1.0, -0.8, 0)(s, x, y), s.disc(x + 4.5, y + 4.5, 2.4, screw_, 1, 0.3, edge=(0.8, -0.6)), s.rect(x + 3, y + 4, x + 6, y + 5, screw_, -2.6)))
    A.add("eb_knurl", 6, 3, lambda s, x, y: [s.px(x + a, y + c, S.Mat(None, 170, shiny.f0, 0, S.p_knurl, colors=shiny.colors), 0.2 - 0.5 * c) for a in range(6) for c in range(3)])
    for d in (-1, 1):
        L.turned(els, A, SN.snap(8 + d * 1.09, 9), SN.snap(by, 9), z1 + 0.13, z1 + 0.32, 9, "eb_wheel", "eb_knurl", ("thumbwheel", "thumbwheel"))
    A.add("eb_roller", 3, 6, lambda s, x, y: [s.px(x + a, y + c, shiny, (1.4, -2.0, 0.2)[a] + (1.0 if c == 0 else -1.2 if c == 5 else 0), (0.2, -0.4, 0.2)[a]) for a in range(3) for c in range(6)])
    for k in range(6):
        x = 8 - HB + k * 2 * HB / 5
        SN.box(els, x - 1.5 / P, by - 3 / P, z1 + 0.2, x + 1.5 / P, by + 3 / P, z1 + 0.385, A["eb_roller"], A["chrome_v"], "saddle")


def cover_bridge(els, A, body, by, spec, HB, HW, marks):
    """琴桥外面扣着一只抛光金属罩：中间一条长罩，两头各一只带铆钉的耳朵（照片实测 86 × 18 mm）。"""
    shiny, satin, screw_ = HW
    z1 = body.z1
    y = round(by * P) / P

    def lid(s, u, v):
        for a in range(32):
            for b in range(8):
                e = min(a, 31 - a, b, 7 - b)
                s.px(u + a, v + b, shiny, (1.8 if b == 0 or a == 0 else -1.8) if e == 0 else (0.8, 0.4, -0.4, -1.2, -1.0, -0.2)[b - 1], 0, slope=(0, (b - 3.5) * 0.14))
    A.add("br_lid", 32, 8, lid)

    def ear(s, u, v):
        s.panel(u, v, u + 40, v + 8, satin, 0, 0, 1.4, -1.6)
        for a in (1, 36):
            for b in (1, 5):
                SN.screw(s, u + a, v + b, screw_)
    A.add("br_ear", 40, 8, ear)
    SN.box(els, 8 - 1.25, y - 0.25, z1, 8 + 1.25, y + 0.25, z1 + 0.12, A["br_ear"], A["chrome_v"], "bridge")
    SN.box(els, 8 - 1, y - 0.25 + 0.01, z1 + 0.1, 8 + 1, y + 0.25 - 0.01, z1 + 0.385, A["br_lid"], A["chrome_v"], "bridge_cover")
    marks.append((8 - 1.25, y - 0.25, 8 + 1.25, y + 0.25))


BRIDGES = {"pins": pin_bridge, "ebony": ebony_bridge, "cover": cover_bridge}


# ------------------------------------------------------------------ 尾件
def roller_vibrato(els, A, body, spec, HB, HW, marks):
    """滚轴摇把：梯形骨架从琴尾伸上来，中间一个 V 形开口；两只轴承座夹着一根滚轴，弹簧杯在高音侧，扁摇把杆弯到琴颈方向。"""
    shiny, satin, screw_ = HW
    z1, (x_, y) = body.z1, L.G.mm(0, spec["stopbar_mm"])
    m = spec["stopbar_mm"]
    side = A["chrome_v"]
    frame = lambda a, b: L._inside([(-19, 0), (19, 0), (37, m - 8), (28, m - 8), (28, m - 1), (-28, m - 1), (-28, m - 8), (-37, m - 8)], a, b) and not L._inside([(-23, m - 12), (0, m - 26), (23, m - 12), (2, m - 60), (-2, m - 60)], a, b)

    def lines(s, x, y_, px):                                         # 骨架中间一块压花的斜牌子：只有外框，没有字
        for k in range(11):
            for a in (0, 5):
                u, v = x + 11 + k, y_ + 43 - k // 2 + a
                s.px(u, v, shiny, -2 if a == 0 else 1.4, 0)
    b = slab(els, A, "vib_frame", mask(frame, (-40, -2, 40, m + 2)), z1 + 0.02, z1 + 0.15, S.Mat(None, 200, shiny.f0, colors=shiny.colors), side, "tailpiece", boxes=8, paint=lines, tone=-0.3)
    marks.append((0, slab.rects))
    A.add("vib_hinge", 20, 8, lambda s, u, v: (s.panel(u, v, u + 20, v + 8, satin, 0, 0, 1.4, -1.6), SN.screw(s, u + 3, v + 3, screw_), SN.screw(s, u + 15, v + 3, screw_)))
    els.append(L.el(8 - 0.625, -0.06, z1 - 1.2, 8 + 0.625, 0.25, z1 + 0.18, {"south": A["vib_hinge"], "down": A["vib_hinge"], "east": side, "west": side}, name="tailpiece"))
    A.add("vib_roll", 36, 4, lambda s, u, v: [s.px(u + a, v + c, shiny, (1.0, 2.2, 0, -1.8)[c] - (2.2 if a % 6 == 3 and c in (1, 2) else 0), 0, slope=(0, (c - 1.5) * 0.3)) for a in range(36) for c in range(4)])
    SN.box(els, 8 - 1.125, y - 2 / P, z1 + 0.16, 8 + 1.125, y + 2 / P, z1 + 0.32, A["vib_roll"], side, "stopbar")
    A.add("vib_ear", 7, 10, lambda s, u, v: (s.panel(u, v, u + 7, v + 10, shiny, 0, 0, 1.6, -1.8), s.disc(u + 3.5, v + 5, 1.9, screw_, 0, 0.2, edge=(0.8, 1.2))))
    for d in (-1, 1):
        x = 8 + d * 1.0
        SN.box(els, x - 3.5 / P, y - 5 / P, z1 + 0.05, x + 3.5 / P, y + 5 / P, z1 + 0.36, A["vib_ear"], side, "stopbar")
    x, ys = SN.snap(8 + 40 / U, 11), SN.snap(y + 14 / U, 11)
    A.add("vib_cup", 11, 11, L.turned_top(11, shiny, 1.2, -0.8, 0.2, under=6))
    A.add("vib_coil", 8, 6, lambda s, u, v: [s.px(u + a, v + c, shiny, 1.2 if c % 2 == 0 else -2) for a in range(8) for c in range(6)])
    L.turned(els, A, x, ys, z1 + 0.02, z1 + 0.36, 11, "vib_cup", "vib_coil", ("arm_collet", "arm_collet"))
    arm = stroke([(42, m + 10, 13), (60, m + 22, 13), (72, m + 42, 13), (82, m + 78, 13), (85, m + 108, 13), (85, m + 134, 14)])
    slab(els, A, "vib_arm", mask(arm, (30, m, 100, m + 145)), z1 + 0.40, z1 + 0.47, S.Mat(None, 190, satin.f0, colors=satin.colors), side, "arm", boxes=6, back=True, tone=0.4)
    marks.append((0, [(a + 0.12, b - 0.12, c + 0.12, d - 0.12) for a, b, c, d in slab.rects]))      # 悬着的杆：影子往右下错开


def lattice_tail(els, A, body, spec, HB, HW, marks):
    """镂空的梯形尾件：上面一道斜着的粗横梁压住六根弦，两条腿收到琴尾，中间一道闪电形的撑子（自己设计的图案）。"""
    shiny, satin, screw_ = HW
    z1, side = body.z1, A["chrome_v"]
    shape = either(stroke([(-29, 66, 15), (-14, 79, 15), (8, 88, 14), (34, 92, 12)]), stroke([(-30, 62, 9), (-20, 34, 8), (-13, 6, 8)]), stroke([(36, 90, 9), (28, 46, 8), (20, 6, 8)]),
                   stroke([(14, 78, 7), (-8, 48, 8), (14, 44, 8), (-4, 14, 7)]), poly([(-18, 0), (24, 0), (22, 14), (-15, 14)]))

    def slots(s, x, y, px):
        for k in range(6):                                           # 六道弦槽
            u = x + int(round((8 - HB * 0.96 + k * 2 * HB * 0.96 / 5 - slots.x0) * P))
            for v in range(y, y + 16):
                if (u - x, v - y) in px and (u - x, v - y - 6) not in px:
                    s.px(u, v, shiny, -2.6, -0.6)
    sh = mask(shape, (-42, -2, 46, 100))
    slots.x0 = sh[1]
    slab(els, A, "tail", sh, z1 + 0.05, z1 + 0.24, shiny, side, "tailpiece", boxes=12, paint=slots, tone=0.2)
    A.add("tail_hinge", 18, 7, lambda s, u, v: (s.panel(u, v, u + 18, v + 7, shiny, 0, 0, 1.6, -1.8), s.rect(u + 3, v + 3, u + 15, v + 4, shiny, 1.6)))
    els.append(L.el(8 - 0.47, -0.06, z1 - 0.9, 8 + 0.65, 0.375, z1 + 0.29, {"south": A["tail_hinge"], "down": A["tail_hinge"], "east": side, "west": side}, name="tailpiece"))
    marks.append((0, slab.rects))


TAILS = {"roller": roller_vibrato, "lattice": lattice_tail}


# ------------------------------------------------------------------ 拾音器面子
def filter_cover(shiny, screw_, w, h):
    """两条开窗的金属罩：窗里黑底，各六颗大头螺丝磁极。"""
    pit = SN.black((30, 28, 32), 120)

    def cover(s, x, y):
        for a in range(w):
            for b in range(h):
                e = min(a, b, w - 1 - a, h - 1 - b)
                s.px(x + a, y + b, shiny, (1.8 if b == 0 or a == 0 else -1.8) if e == 0 else 0.4 if b in (1, 8) else -0.2, 0)
        for v in (3, 10):
            for k in range(6):
                u = x + 3 + int(round(k * 4.8))
                s.rect(u - 1, y + v, u + 3, y + v + 4, pit, 0, -0.8, ao=160)
                for a, b, t in ((0, 1, 2), (1, 1, 0.4), (0, 2, 0.4), (1, 2, -1.4)):
                    s.px(u + a, y + v + b, screw_, t, 0.2)
    return cover, None


def toaster_cover(shiny, screw_, w, h):
    """"烤面包机"：镀铬罩，中间一道亮脊，上下各一条黑色长条窗。"""
    pit = SN.black((24, 23, 27), 90)

    def cover(s, x, y):
        for a in range(w):
            for b in range(h):
                e = min(a, b, w - 1 - a, h - 1 - b)
                s.px(x + a, y + b, shiny, (1.8 if b == 0 or a == 0 else -1.8) if e == 0 else 0.6 if e == 1 else 1.4 if b == h // 2 else 0, 0, slope=((a - w / 2) * 0.01, (b - h / 2) * 0.04))
        for v in (3, h - 7):
            s.panel(x + 3, y + v, x + w - 3, y + v + 4, pit, -0.8, 0, -1.4, 1.4)
    return cover, None


COVERS = {"filter": filter_cover, "toaster": toaster_cover}


# ------------------------------------------------------------------ 护板上的图案
def flower_art(s, at, mm):
    """雕花护板：四朵圆花、一条藤蔓、几颗花苞。at(mx, my) → 像素。花是自己画的点阵。"""
    cream, gold = S.Mat((222, 204, 152), 170, 12), S.Mat((226, 138, 46), 170, 12)
    vine = [(54, 494), (66, 478), (82, 455), (100, 430), (112, 412), (96, 392), (86, 360), (90, 330), (92, 312), (104, 292), (128, 268)]
    for (ax, ay), (bx, by) in zip(vine, vine[1:]):
        n = int(math.hypot(bx - ax, by - ay) / 2)
        for k in range(n):
            u, v = at(ax + (bx - ax) * k / n, ay + (by - ay) * k / n)
            if k % 5 != 4:
                s.px(u, v, cream, 0, 0)
            if k % 6 == 2:
                s.px(u + (1 if (k // 6) % 2 else -1), v, cream, 0, 0)
    for mx, my in ((50, 446), (77, 409), (62, 336), (71, 304)):
        u, v = at(mx, my)
        for a in range(-5, 6):
            for b in range(-5, 6):
                d = math.hypot(a, b)
                ang = int((math.atan2(b, a) / math.pi + 1) * 4 + 0.5) % 8
                if d < 1.6:
                    s.px(u + a, v + b, gold, 1 if a + b < 0 else 0, 0.2)
                elif 2.2 < d < 5.2 and (d > 4.2 and ang % 2 == 0 or (abs(a) == abs(b) or a == 0 or b == 0)):
                    s.px(u + a, v + b, cream, 0, 0.1)
    for mx, my in ((55, 493), (53, 474), (86, 454), (69, 381), (105, 326), (59, 274), (127, 262)):
        u, v = at(mx, my)
        for a, b in ((0, 0), (1, 0), (0, 1), (1, 1)):
            s.px(u + a, v + b, gold, 1 - a - b, 0.1)


FALCON = [  # 护板上刻的展翅鸟：自己画的点阵
    "..............#####.",
    "............##...##.",
    "##.........#..#.##..",
    ".####......#.#.##...",
    "..#..##...##..###...",
    "...##..####....##...",
    ".....#........####..",
    "......##....##...##.",
    ".......#...######...",
    "......#..###..##....",
    ".....#..##..........",
    "....#..#............",
    "...#.##.............",
    "...###..............",
    "..##................",
]


def falcon_art(s, at, mm):
    ink = S.Mat((96, 62, 22), 130, 30)
    u0, v0 = at(56, 318)
    for r, row in enumerate(FALCON):
        for q, ch in enumerate(row):
            if ch == "#":
                s.px(u0 + q * 1 + 2, v0 + r, ink, 0, -0.4)
    a, b = at(108, 270)
    for k in range(12):                                              # 竖着的一道花体短划：不是字
        s.px(a + (k // 3) % 2, b + k, ink, 0, -0.3)


ART = {"flowers": flower_art, "bird": falcon_art}


# ------------------------------------------------------------------ 琴头上的长条名牌
def name_blade(els, A, o, hw, yp, z, f, H, screw_):
    """压在琴颈调节孔上的白色长刃形板，字从下往上竖着排。形状照正面照（毫米，弦枕为 0）。"""
    from . import pixfont as PF
    px, x0, y1 = mask(poly(o["mm"]), (-30, 0, 30, 170))
    face = S.Mat(o["rgb"], 196, 11, 0, S.p_flat, 0.7)
    ink = S.Mat((26, 25, 29), 150)
    rows = LETTERS[o["word"]]
    n = len(rows[0])

    def paint(s, x, y, px_):
        v0 = max(v for _, v in px_)
        for r, row in enumerate(rows):
            for q, ch in enumerate(row):
                if ch == "#":
                    v = v0 - o["from"] - q
                    mid = [u for u, w in px_ if w == v]
                    c = (max(mid) - len(rows) - 1) if mid else 0     # 字贴着右边那条直边
                    if (c + r, v) in px_:
                        s.px(x + c + r, y + v, ink, 0, -0.2)
        for u, v in ((3, v0 - 5), (max(u for u, w in px_ if w == v0 - 5) - 4, v0 - 5)):
            SN.screw(s, x + u, y + v, screw_)
    b = slab(els, A, "blade", (px, x0, y1 + yp), z, z + 0.035, face, flat_side(A, "blade_s", face), "truss_cover", boxes=0, paint=paint, hi=0.6, lo=-0.8)
    for u, v in px:                                                  # 琴头面上的影子
        a, c = int(round((x0 - 8) * P)) + hw + u + 1, H - int(round(y1 * P)) + v + 1
        f.shade(a, c, a + 1, c + 1, 1.0, 200)


def _vword(text):
    """5 像素高的细长手写体小字母：自己画的。"""
    G_ = {"R": ("###.", "#..#", "###.", "#.#.", "#..#"), "i": ("#", ".", "#", "#", "#"), "c": ("...", "###", "#..", "#..", "###"), "k": ("#..", "#.#", "##.", "##.", "#.#"),
          "e": ("...", "###", "###", "#..", "###"), "n": ("...", "###", "#.#", "#.#", "#.#"), "b": ("#..", "###", "#.#", "#.#", "###"), "a": ("...", "###", "..#", "###", "###"), "r": ("...", "###", "#..", "#..", "#..")}
    return [".".join(G_[ch][r] for ch in text) for r in range(5)]


LETTERS = {"Rickenbaker": _vword("Rickenbaker")}


# ------------------------------------------------------------------ 总装：琴身贴图画好以后再放的东西
def fittings(els, A, tex, body, spec, HW, marks):
    if spec["soundhole"]:
        soundhole(els, A, tex, body, spec["soundhole"])
    if spec["fholes"]:
        fholes(tex, body, spec["fholes"])
    if spec["back_strip"]:                                           # 背板合缝的镶条
        s = tex["body_back"]
        u = body.px("back", 8)
        for v in range(body.tall):
            for a, m in zip((-2, -1, 0, 1), spec["back_strip"]):
                if s.rgb[v * s.w + u + a] is not None:
                    s.px(u + a, v, m if isinstance(m, S.Mat) else S.Mat(m, 196, 11), 0, 0)
    for k, x in enumerate(spec["side_knobs"]):                       # 侧板上的小旋钮：露在低音侧肩上
        if k == 0:
            m_ = SN.black((34, 33, 38), 150)
            A.add("sknob", 5, 5, L.turned_top(5, m_, 1.4, 0, 0.8, pointer=[(2, 0, S.Mat((214, 210, 200), 150))]))
            A.add("sknob_s", 5, 3, lambda s, u, v: [s.px(u + a, v + b, m_, (1.2 if a % 2 == 0 else -0.8) - 0.3 * b) for a in range(5) for b in range(3)])
        x = round((8 + x / U) * P) / P
        y = min(max(L.cy0(j) for i, j in body.cells if i == q) for q in {int(math.floor((x + d - L.X.GX) / L.C)) for d in (-0.15, 0.15)}) + L.C
        f = {"up": A["sknob"], **{d: A["sknob_s"] for d in ("south", "north", "east", "west")}}
        els.append(L.el(x - 2.5 / P, y - 0.2, 8.35, x + 2.5 / P, y + 0.14, 8.35 + 5 / P, f, name="preamp_knob"))
    if spec["heel_cap"]:                                             # 琴踵底下的小盖片
        m_ = S.Mat(spec["heel_cap"], 190, 11)
        w, h = spec["heel"]["tiers"][0][0], spec["heel"]["tiers"][0][1]      # 正好盖住琴踵最深的那一级
        A.add("heel_cap", 18, 6, lambda s, u, v: s.panel(u, v, u + 18, v + 6, m_, 0, 0, 0.8, -1))
        y = body.pocket_y
        els.append(L.el(8 - w, y - 0.0625, body.z0 - 0.03, 8 + w, y + h, body.z0 + 0.03, {"north": A["heel_cap"], **L.side_faces(("parts", L._sub(A["heel_cap"][1], 0.2, 0.2, 0.4, 0.4)))}, name="heel_cap"))
