"""
胶合琴颈一类吉他的零件：拱面琴身的漆与包边、调音桥 + 尾件、双线圈与拾音器框、礼帽 / 女巫帽 / 圆筒旋钮、
拨杆与垫圈、单独的护板、背面盖板、3+3 后倾琴头。每把琴用哪几样、什么尺寸颜色，都写在 luthier.SPECS 里（选项说明见 luthier.BASE）。

约定：所有零件从 body.top() 取自己脚下的高度——最高处决定零件多高，侧面一直伸到最低处，拱面的台阶上不会悬空。
琴头整体后倾 22.5°：实物是 14–17°（公开尺寸），原版元素只能转 22.5° 的倍数，取最近的一档；正面看缩短到 0.92，和正面照的比例一致。
"""
import math

from . import luthier as L
from . import outlines as O
from . import surface as S

U = O.MM_PER_UNIT
P = 16                  # 每单位像素
PICKUPS = ("covered", "open", "active", "filter", "toaster")
KNOBS = ("tophat", "witch", "barrel", "speed")
INLAYS = ("trapezoid", "big_blocks", "flags", "birds", "humps", "crowns", "leaves", "wedges")
TILT = 22.5


# ------------------------------------------------------------------ 木头与漆
def p_flame(seam):
    """火焰纹：横着穿过琴身的窄条，两块面板在中缝对拼成很平的人字；横向三像素一格，一段一段错开，不是渐变。"""
    def pattern(x, y):
        k = abs(x - seam) // 3
        yy = y + k * 0.55 + 1.6 * math.sin(k * 0.31 + y * 0.02)
        n = int(yy // 7)                                             # 第几条：约 15 mm 一条，宽窄、明暗各不相同
        at, w = yy - n * 7, 2 + (S._h(n, 1, 31) > 0.45)
        if S._h((k + n * 5) // 7, n, 32) < 0.2:                      # 有的地方条纹断开
            return 0, 0, 0
        if at < w:
            return -1, 0, 0
        return (1, 0, 0) if w + 1 <= at < w + 3 and S._h(k // 5, n, 33) > 0.35 else (0, 0, 0)
    return pattern


def p_mahogany(x, y):
    """桃花心木（漆下）：顺琴长的短木孔，成段出现，配很宽的淡色带。"""
    d = x + int(1.4 * math.sin(y * 0.03) + 0.8 * math.sin(y * 0.011 + 1))
    n = 6 + int(S._h(d, 1, 41) * 9)
    if S._h(d, (y + int(S._h(d, 2, 42) * 30)) // n, 43) < 0.12:
        return -1, 0, 0
    return (0.5, 0, 0) if S._h(d, (y + int(S._h(d, 4, 44) * 60)) // 37, 45) < 0.13 else (0, 0, 0)


def p_board(seam):
    """亮光原木：顺琴长的细直纹 + 很宽的一深一浅的带，两块板在中缝（第 seam 列）对拼，两边的带不对称。"""
    def pattern(x, y):
        k = 0 if x < seam else 1
        if x == seam:
            return -3, 0, 0                                          # 合缝：从头到尾一条最深的线，木纹没有这一档
        d = int(math.floor(x + 1.7 * math.sin(y * 0.017 + x * 0.09 + 1.7 * k)))      # 相邻的纹路错开高度拐弯，不会齐刷刷断成一道横线
        v = S._h(d, k, 52)
        if v < 0.17 and S._h(d, (y + int(S._h(d, 3, 53) * 50)) // 52, 54) > 0.25:
            return -2, 0, 0                                          # 深色细纹：长段，偶尔断开
        band = S._h((d + 6 * k) // 9, k, 58)
        if 0 < x - seam < 8:                                          # 紧挨合缝的两边一深一浅，看得出是两块板
            band = 0
        return (-1 if band < 0.19 else 1 if v > 0.9 else 0), 0, 0
    return pattern


def p_shell(x, y):
    """贝母：两像素一格的斜向色块。"""
    v = math.sin((x // 2) * 1.3 + (y // 2) * 0.7) + math.sin((y // 2) * 0.9 - (x // 2) * 0.4)
    return (1, 0, 14) if v > 0.7 else (-1, 0, -6) if v < -0.9 else (0, 0, 0)


def stained(rgb, pattern=p_mahogany, contrast=0.8):
    """透明着色的亮光漆：木纹透得出来，漆面是平的。"""
    return S.Mat(rgb, 236, 11, 0, pattern, contrast)


def finish(body, color, face):
    """finish 选项 → 漆。top：burst_flame 日落色罩火焰纹 / stain 透明着色桃花心木 / candy 金属漆 / gloss 不透明亮光漆。"""
    from . import guitar as G
    opt = body.spec["finish"]
    base = G._rgb(color["rgb"])
    dark = G._lum(base) < 60
    wood = opt.get("back")
    w_mat = stained(wood) if wood else None
    if face == "back" and wood:
        return {"mats": [w_mat], "bright": [S.Mat(S.mix(wood, (255, 220, 180), 0.08), 236, 11, 0, p_mahogany, 0.8)], "edge": w_mat, "neck": w_mat, "quiet": 0, "grain": True}
    seam = int(round((8 - body.x0) * P))
    if opt["top"] == "burst_flame":
        second = G._rgb(color["second"])
        amber = S.mix(base, opt.get("centre", (255, 206, 104)), 0.62)
        cols = [S.mix(second, opt.get("rim", (70, 8, 14)), 0.25), S.mix(second, base, 0.22), S.mix(second, base, 0.6), S.mix(base, amber, 0.30), amber]
        fl = p_flame(seam)
        mats = [S.Mat(c, 236, 11, 0, fl, k) for c, k in zip(cols, (0.45, 0.6, 0.75, 0.85, 0.85))]
        return {"mats": mats, "bright": [S.Mat(lifted(c), 236, 11, 0, fl, k) for c, k in zip(cols, (0.45, 0.6, 0.75, 0.85, 0.85))],
                "edge": w_mat, "neck": w_mat, "quiet": 0, "grain": True, "edge_grain": True}
    if opt["top"] == "flame":                                         # 单色染色的火焰枫木：深条是染料吃进去的地方，亮条偏黄；外缘压深一圈
        second, fl = G._rgb(color["second"]), p_flame(seam)
        glow = opt.get("glow", [(96, 196, 118), (150, 214, 120), (190, 230, 150), (214, 240, 176)])
        cols = [S.mix(second, base, 0.30), S.mix(second, base, 0.72), base, S.mix(base, glow[0], 0.34)]
        ramp_ = lambda c, k: [S.mix(c, second, 0.75 * k), S.mix(c, second, 0.62 * k), S.mix(c, second, 0.50 * k), c, S.mix(c, glow[1], 0.30 * k), S.mix(c, glow[2], 0.42 * k), S.mix(c, glow[3], 0.5 * k)]
        mats = [S.Mat(None, 238, 11, 0, fl, colors=ramp_(c, k)) for c, k in zip(cols, (0.7, 0.85, 1.0, 1.0))]
        return {"mats": mats, "bright": [S.Mat(None, 238, 11, 0, fl, colors=[lifted(q) for q in m_.colors]) for m_ in mats], "edge": w_mat, "neck": w_mat, "quiet": 0, "grain": True, "edge_grain": True,
                "head": S.Mat(None, 238, 11, 0, p_flame(19), colors=ramp_(S.mix(second, base, 0.55), 0.55))}          # 琴头贴面和面板同一种染色，压深一点衬出五金
    if opt["top"] == "natural":
        if face == "back":                                           # 背面贴图左右相反：合缝仍在正中
            seam = int(round((body.x1 - 8) * P))
        tones = lambda c: [S.mix(c, (92, 48, 26), t) for t in (0.42, 0.24, 0.09, 0)] + [S.mix(c, (255, 226, 170), t) for t in (0.14, 0.24, 0.36)]      # 深纹、宽带、底色、亮纹
        wood_ = lambda c, at: S.Mat(None, 236, 11, 0, p_board(at), colors=tones(c))
        m_, neck = wood_(base, seam), wood_(base, -99)
        return {"mats": [m_], "bright": [wood_(lifted(base), seam)], "edge": wood_(S.mix(base, (120, 74, 40), 0.12), -99), "neck": neck,
                "quiet": 0, "grain": True, "edge_grain": True}
    if opt["top"] == "stain":
        m_ = stained(base)
        return {"mats": [m_], "bright": [S.Mat(lifted(base), 236, 11, 0, p_mahogany, 0.8)], "edge": m_, "neck": m_, "quiet": 0, "grain": True, "edge_grain": True}
    if dark:                                                         # 黑漆：只抬一点点；拱面靠三级平涂和法线读出来
        base = S.mix(base, (92, 88, 104), 0.05)
        lit, low = S.mix(base, (170, 176, 196), 0.13), S.mix(base, (0, 0, 0), 0.40)
    else:
        lit, low = S.mix(base, (255, 214, 200), 0.13), S.mix(base, (40, 6, 26), 0.26)
        if G._lum(base) > 200:                                       # 白漆：暗部是暖灰，不往红里走；亮部已经到顶
            lit, low = S.mix(base, (255, 254, 248), 0.5), S.mix(base, (112, 98, 80), 0.20)
    f0 = 24 if opt["top"] == "gold" else 20 if opt["top"] == "candy" else 11     # 漆的反射率与颜色无关：黑漆也是 11（约 4%），压低了光影下就不像亮漆
    m_ = S.Mat(None, 238, f0, colors=[low, low, low, base, lit, lit, lit])
    out = {"mats": [m_], "bright": [S.Mat(lit if dark else lifted(base), 238, f0)], "edge": w_mat or m_, "neck": w_mat or m_, "quiet": 0, "grain": False}
    if w_mat:                                                        # 只喷面板：侧面、背面、琴颈是桃花心木
        out["edge_grain"] = True
    if opt.get("head"):
        out["head"] = opt["head"]
    return out


def facing(gx, gy, least=0.02):
    """斜面朝哪边：朝左上 1、朝右下 −2（透明漆背光处更深）、平的 0。只看朝向、不看多陡，一段斜边整块同色。"""
    if math.hypot(gx, gy) < least:
        return 0
    return 1 if gx + gy < 0 else -2


def lifted(rgb, k=0.82):
    """台阶立面：原版把侧面压暗到六成，颜色先提亮一些抵消掉一半，台阶边不至于碎成一道道黑缝。"""
    return tuple(min(255, int(v / k)) for v in rgb)


def settle(form):
    """明暗分级的边界收干净：单格的孤岛并进四周。"""
    for _ in range(2):
        for c in sorted(form):
            near = [form[n] for n in L.X.neighbours4(c) if n in form]
            if near.count(form[c]) <= 1:
                form[c] = max(sorted(set(near)), key=near.count)
    return form


# ------------------------------------------------------------------ 包边
def _ply(plies):
    out = []
    for rgb, n, *gloss in plies:                                     # 第三个数：光滑度（包在清漆里的原木边比塑料亮）
        out += [rgb if isinstance(rgb, S.Mat) else S.Mat(rgb, *(gloss or (196,)), 11, 0)] * n
    return out


def rings_from_edge(px, n):
    """像素集合里每个像素离外面几格（1 = 最外圈，八邻域，只算到 n）：台阶处宽度不变。"""
    out, cur = {}, set(px)
    for r in range(1, n + 1):
        ring = {p for p in cur if any((p[0] + a, p[1] + b) not in cur for a in (-1, 0, 1) for b in (-1, 0, 1))}
        out.update({p: r for p in ring})
        cur -= ring
    return out


def bind_face(s, body, face, plies):
    """琴身正面 / 背面外圈的包边：由外到内几层，每层几像素；琴颈槽口不包。"""
    mats = _ply(plies)
    if not mats:
        return
    n4 = 4
    px = {}
    for c in body.cells:
        u0, v0 = body.px(face, L.cx0(c[0]) + 0.03), body.py(L.cy0(c[1]) + 0.03)
        for a in range(n4):
            for b in range(n4):
                px[(u0 + (a if face == "front" else -a), v0 - b)] = c
    skip = body.pocket if face == "front" else set()
    for p, r in rings_from_edge(px, len(mats)).items():
        if px[p] not in skip:
            out = r == 1                                             # 最外一像素：棱上的高光，法线往外倒一点
            s.px(p[0], p[1], mats[r - 1], 1.0 if out else 0, 0, slope=None)


def edge_line(s, body, face, mat):
    """平板琴身的棱：最外一像素朝左上的亮一级、朝右下的暗一级；法线（圆角的坡）保持原样。"""
    px = {}
    for c in body.cells:
        u0, v0 = body.px(face, L.cx0(c[0]) + 0.03), body.py(L.cy0(c[1]) + 0.03)
        for a in range(4):
            for b in range(4):
                px[(u0 + (a if face == "front" else -a), v0 - b)] = c
    for (u, v), c in px.items():
        lit, low = (u - 1, v) not in px or (u, v - 1) not in px, (u + 1, v) not in px or (u, v + 1) not in px
        if (lit or low) and c not in body.pocket:
            s.px(u, v, mat, 1 if lit else -1, 0, plain=True, slope=s.slope[v * s.w + u])


def bind_edges(body, eu, ev):
    """侧面的包边：贴着正面（和背面）那条棱的几像素；木头从包边下面开始。"""
    b = body.spec["binding"]
    drop = max([f["drop"] for f in body.arches["front"] if f["kind"] == "carve"] or [0])
    k0, depth = int(round(drop * P)), int(round(body.T * P))
    rows = [(k0 + k, m) for k, m in enumerate(_ply(b.get("side", ())))] + [(depth - 1 - k, m) for k, m in enumerate(_ply(b.get("back_side", ())))]
    for k, m in rows:
        for j in range(256):
            t = 0.8 if k == k0 else 0
            eu.px(k, j, m, t)
            ev.px(j, k, m, t)
    for v, n in body.dips.items():                                   # 缺角里挖低的外缘：包边跟着往下走，宽度不变
        for k, m in enumerate(_ply(b.get("side", ()))):
            for j in range(256):
                at = int(round(v * P)) + k + 64 * n
                eu.px(at, j, m, 0.8 if k == 0 else 0)
                ev.px(j, at, m, 0.8 if k == 0 else 0)
    end = k0 + len(_ply(b.get("side", ())))
    for j in range(256):                                             # 包边下沿的一道细影
        eu.shade(end, j, end + 1, j + 1, 1.2, 220)
        ev.shade(j, end, j + 1, end + 1, 1.2, 220)


# ------------------------------------------------------------------ 小工具
def snap(v, d):
    """直径 d 像素的圆件：圆心吸到像素格（奇数落在像素中间，偶数落在格线上）。"""
    return (math.floor(v * P) + 0.5) / P if d % 2 else round(v * P) / P


def box(els, x0, y0, z0, x1, y1, z1, top, side, name):
    els.append(L.el(x0, y0, z0, x1, y1, z1, {"south": top, **L.side_faces(side)}, name=name))


def black(rgb, smooth, f0=11):
    """黑塑料、黑漆件：亮部走中性灰，不带通用色阶里的暖色，免得边棱发褐。"""
    return S.Mat(None, smooth, f0, colors=[S.mix(rgb, (226, 228, 238) if k > 0 else (0, 0, 0), abs(k) * (0.16 if k > 0 else 0.26)) for k in range(-3, 4)])


def screw(s, u, v, mat):
    """2×2 的沉头小螺丝。"""
    for a, b, t in ((0, 0, 1.6), (1, 0, 0.4), (0, 1, 0.2), (1, 1, -1.8)):
        s.px(u + a, v + b, mat, t, 0.1)


def sheen(a, b, period=30, lo=6, hi=11):
    return lo <= (a + b) % period < hi


# ------------------------------------------------------------------ 调音桥 + 尾件
def tom_bridge(els, A, body, by, sy, HB, HW, marks):
    """调音桥：两只滚轮托着桥身，桥身离开面板，六只弦鞍；后面单独一根尾件，架在两只开槽螺柱上。
    柱距 73.7 mm、桥身约 90 × 12 mm（公开尺寸 / 估计），尾件约 98 × 15 mm、柱距 82 mm（照片实测）。"""
    shiny, satin, screw_ = HW
    z1 = body.z1
    side = A["chrome_v"]

    def bar(s, x, y):
        for a in range(40):
            for b in range(6):
                t = (1.8, 0.6, -0.4, -0.4, -0.8, -2.0)[b] - (0.8 if a in (0, 39) else 0)
                s.px(x + a, y + b, satin, t, 0, slope=(0, (b - 2.5) * 0.10))
        for u in (x + 2, x + 34):                                    # 两端的立柱螺丝：圆头 + 一字槽
            s.disc(u + 2, y + 3, 2.1, screw_, 1.4, 0.2, edge=(0.8, 0.2))
            s.px(u + 1, y + 3, screw_, -2.6, 0)
            s.px(u + 2, y + 3, screw_, -2.6, 0)
    A.add("tom", 40, 6, bar)
    uv = A["tom"][1]
    x0, z = 8 - 1.25, z1 + 0.15
    els.append(L.el(x0, by - 0.125, z, 8 + 1.25, by + 0.125, z + 0.16, {"south": ("parts", L._sub(uv, 0, 1 / 6, 1, 5 / 6)), **L.side_faces(side), "north": side}, name="tom"))
    els.append(L.el(x0 + 0.0625, by - 0.1875, z, 8 + 1.25 - 0.0625, by + 0.1875, z + 0.16, {"south": ("parts", L._sub(uv, 1 / 40, 0, 39 / 40, 1)), **L.side_faces(side), "north": side}, name="tom"))

    def wheel(s, x, y):
        L.turned_top(6, satin, 1.0, -0.6, 0.2)(s, x, y)
    A.add("wheel", 6, 6, wheel)
    A.add("knurl_hw", 6, 3, lambda s, x, y: [s.px(x + a, y + b, S.Mat(None, 170, shiny.f0, 0, S.p_knurl, colors=shiny.colors), 0.2 - 0.5 * b) for a in range(6) for b in range(3)])
    for d in (-1, 1):
        L.turned(els, A, 8 + d * 1.0625, by, z1, z1 + 0.11, 6, "wheel", "knurl_hw", ("thumbwheel", "thumbwheel"))

    def saddle(s, x, y):
        for a in range(3):
            for b in range(4):
                s.px(x + a, y + b, shiny, (0.6, 2.2, 0.2, -1.8)[b] + (0.4, 0, -0.8)[a], 0.2, slope=(0, (b - 1.5) * 0.3))
        s.px(x + 1, y + 1, S.Mat((48, 44, 48), 120), 0, -0.4)        # 弦槽
        s.px(x + 1, y + 2, S.Mat((48, 44, 48), 120), 0, -0.4)
    A.add("tom_saddle", 3, 4, saddle)
    for k in range(6):
        x = 8 - HB + k * 2 * HB / 5
        dy = (0.03, 0.0, -0.03)[k // 2]                              # 低音侧靠琴尾一点：各弦长度补偿
        box(els, x - 0.09375, by - 0.125 - dy, z + 0.16, x + 0.09375, by + 0.125 - dy, z1 + 0.385, A["tom_saddle"], side, "saddle")
    marks.append((x0, by - 0.1875, 8 + 1.25, by + 0.1875))

    def tail(s, x, y):
        for a in range(44):
            for b in range(8):
                ear = a < 8 or a > 35
                t = (1.2, 2.0, 1.2, 0.4, -0.2, -0.6, -1.2, -2.0)[b] - (0.6 if ear else 0) - (0.8 if a in (0, 43) else 0)
                s.px(x + a, y + b, shiny, t, 0, slope=(0, (b - 3.5) * 0.11))
    A.add("stopbar", 44, 8, tail)
    uv = A["stopbar"][1]
    sy = round(sy * P) / P
    for w, h, za, zb in ((1.375, 0.15625, 0.13, 0.27), (1.0, 0.25, 0.10, 0.31)):      # 两端的耳朵薄一级
        els.append(L.el(8 - w, sy - h, z1 + za, 8 + w, sy + h, z1 + zb, {"south": ("parts", L._sub(uv, 0.5 - w / 2.75, 0.5 - h * 2, 0.5 + w / 2.75, 0.5 + h * 2)), **L.side_faces(side), "north": side},
                        name="stopbar"))

    def stud(s, x, y):
        L.turned_top(6, screw_, 1.0, 0.2, 0.8)(s, x, y)
        for a in range(1, 5):
            s.px(x + a, y + 2 + a // 3, screw_, -2.8, -0.4)
    A.add("stud", 6, 6, stud)
    for d in (-1, 1):
        L.turned(els, A, 8 + d * 1.15625, sy, z1, z1 + 0.33, 6, "stud", "chrome_v", ("stud", "stud"))
    marks.append((8 - 1.375, sy - 0.1875, 8 + 1.375, sy + 0.1875))


def onepiece_bridge(els, A, by, z1, spec, HB, HW, marks):
    """一体式摇把：整块底板约 76 × 40 mm（照片实测），前沿六颗螺丝，两侧和后沿一道矮棱，六只独立的方块弦鞍；摇把杆插在高音侧后角。板厚、棱高是估计。"""
    shiny, satin, screw_ = HW
    side = L.side_faces(A["chrome_v"])
    w, y0, y1 = 17 / P, round((by - 0.6875) * P) / P, round((by + 0.4375) * P) / P
    h = round((y1 - y0) * P)

    def plate(s, x, y):
        s.panel(x, y, x + 34, y + h, satin, 0, 0, 1.2, -1.4)
        for k in range(6):                                           # 前沿的螺丝：圆头一亮一暗两像素
            u = x + 3 + int(round(k * 5.2))
            s.px(u, y + 2, screw_, 2, 0.2)
            s.px(u + 1, y + 2, screw_, -2.4, -0.2)
            s.shade(u - 1, y + 4, u + 3, y + h - 3, 1.4, 195)        # 弦鞍下面的影子
        s.shade(x + 2, y + h - 11, x + 32, y + h - 3, 1.6, 180)      # 两侧矮棱之间凹下去，弦鞍才分得开
    A.add("op_plate", 34, h, plate)
    els.append(L.el(8 - w, y0, z1, 8 + w, y1, z1 + 0.125, {"south": A["op_plate"], **side}, name="trem"))
    A.add("op_lip", 34, 3, lambda s, x, y: s.panel(x, y, x + 34, y + 3, shiny, 0, 0.4, 1.6, -1.6))
    els.append(L.el(8 - w, y0, z1 + 0.125, 8 + w, y0 + 3 / P, z1 + 0.25, {"south": A["op_lip"], **side}, name="trem_wall"))
    A.add("op_rail", 2, 10, lambda s, x, y: [s.px(x + a, y + b, shiny, (1.4, -0.6)[a] - (0.8 if b == 9 else 0)) for a in range(2) for b in range(10)])
    for d in (-1, 1):
        xa, xb = sorted((8 + d * w, 8 + d * (w - 2 / P)))
        els.append(L.el(xa, y0 + 3 / P, z1 + 0.125, xb, y0 + 13 / P, z1 + 0.22, {"south": A["op_rail"], **side}, name="trem_wall"))

    def saddle(s, x, y):
        for a in range(3):
            for b in range(8):
                s.px(x + a, y + b, shiny, (1.6, 1.0, -0.8)[a] + (1.0 if b == 0 else -1.6 if b == 7 else 0), (0.0, 0.3, 0.0)[a])
        for b in (2, 5):                                             # 一前一后两颗螺丝
            s.px(x + 1, y + b, screw_, -3, -0.6)
    A.add("saddle", 3, 8, saddle)
    for k in range(6):
        x = 8 - HB + k * 2 * HB / 5
        dy = (0.0, 0.0625, 0.125, 0.0, 0.0625, 0.125)[k] * -1        # 各弦补偿不同
        els.append(L.el(x - 0.09375, by - 0.4375 + dy, z1 + 0.125, x + 0.09375, by + 0.0625 + dy, z1 + 0.375, {"south": A["saddle"], **side}, name="saddle"))
    marks.append((8 - w, y0, 8 + w, y1))
    (ax, ay), length, turn = spec["arm"]                             # 杆顺着 +y 画好再转：朝琴颈、偏高音侧
    x, y = (round(v * P) / P for v in L.G.mm(ax, ay))
    A.add("collet", 6, 6, L.turned_top(6, shiny, 1.2, -0.2, 0.8))
    L.turned(els, A, x, y, z1 + 0.125, z1 + 0.40, 6, "collet", "chrome_v", ("arm_collet", "arm_collet"))
    zr, rot = z1 + 0.47, (turn, "z", (x, y, 8))
    A.add("rod", 2, 48, lambda s, u, v: [s.px(u + a, v + b, shiny, (2.2, -1.2)[a], 0, slope=((a - 0.5) * 0.8, 0)) for a in range(2) for b in range(48)])
    els.append(L.el(x - 0.0625, y - 0.0625, zr - 0.07, x + 0.0625, y + length, zr + 0.06, {d: A["rod"] for d in ("south", "north", "east", "west", "down")}, name="arm", rot=rot))
    A.add("arm_tip", 4, 7, lambda s, u, v: s.panel(u, v, u + 4, v + 7, black((38, 36, 41), 176), 0, 0.3, 1.6, -1))
    els.append(L.el(x - 0.125, y + length - 0.02, zr - 0.125, x + 0.125, y + length + 0.42, zr + 0.12, {d: A["arm_tip"] for d in ("south", "north", "up", "down", "east", "west")}, name="arm_tip", rot=rot))


# ------------------------------------------------------------------ 双线圈
def humbucker(els, A, body, spec, style, n, yc, fb_y, HW, marks):
    """covered 金属罩（一排螺丝磁极）/ open 露线圈 / active 有源方盒。有 rings 就装在框里：框外沿 90 × 46 mm、罩 70 × 38 mm（照片实测）。"""
    shiny, satin, screw_ = HW
    ring = spec["rings"]
    half = 21 / 32 if ring else 17 / 32
    yc = (math.floor(min(yc, fb_y - half - 0.01) * P) + 0.5) / P      # 21、17 像素高：中心落在像素中间
    if ring:
        rgb = ring["rgb"]
        dark = rgb != "metal" and sum(rgb) < 200
        m_ = satin if rgb == "metal" else black(rgb, 176) if dark else S.Mat(rgb, 176, 11, 0)
        lip = S.Mat(ring["edge"], 190, 11, 0) if ring.get("edge") else m_
        key = f"ring{n}"

        def frame(s, x, y):
            for a in range(40):
                for b in range(21):
                    e = min(a, b, 39 - a, 20 - b)
                    if e == 0:
                        s.px(x + a, y + b, lip, 0.9 if b == 0 or a == 0 else (-0.2 if dark else -1.2), -0.4)
                    else:
                        s.px(x + a, y + b, m_, 0, 0)
            s.shade(x + 3, y + 1, x + 37, y + 20, 1.6, 190)          # 罩子四周一圈暗缝
            for u in (1, 37):
                for v in (1, 18):
                    screw(s, x + u, y + v, screw_)
        A.add(key, 40, 21, frame)
        A.add("ring_side", 8, 4, lambda s, x, y: s.panel(x, y, x + 8, y + 4, m_, 0, -0.4, 0.9 if not dark else 1.6, -1))
        x0, y0, x1, y1 = 6.75, yc - half, 9.25, yc + half
        hi, lo = body.top(x0, y0, x1, y1)
        z = hi + ring["up"][min(n, 1)]
        box(els, x0, y0, lo, x1, y1, z, A[key], A["ring_side"], "pickup_ring")
        marks.append((x0, y0, x1, y1))
        base, top = z - 0.02, z + 0.11
    else:
        base = body.top(7, yc - half, 9, yc + half)[1]
        top = body.z1 + (0.27 if n == 0 else 0.23)
        marks.append((7, yc - half, 9, yc + half))
    w, h, key = 32, 17, style if style != "covered" else f"covered{n}"
    if style == "active":                                            # 光板黑盒：没有磁极，两端露出安装耳
        blk = black((34, 34, 38), 150)

        def cover(s, x, y):
            for a in range(w):
                for b in range(h):
                    e = min(a, b, w - 1 - a, h - 1 - b)
                    t = (1.6 if b == 0 or a == 0 else -1.0) if e == 0 else 0
                    s.px(x + a, y + b, blk, t, 0, slope=((a == w - 1) * 0.5 - (a == 0) * 0.5, (b == h - 1) * 0.5 - (b == 0) * 0.5))
        A.add("tab", 40, 7, lambda s, x, y: [s.panel(x, y, x + 40, y + 7, blk, 0, 0.4, 1.4, -1.2), screw(s, x + 1, y + 2, screw_), screw(s, x + 37, y + 2, screw_)])
        lo = body.top(6.75, yc - 0.22, 9.25, yc + 0.22)
        box(els, 6.75, yc - 7 / 32, lo[1], 9.25, yc + 7 / 32, lo[0] + 0.05, A["tab"], ("parts", L._sub(A["tab"][1], 0, 0, 0.1, 0.1)), "pickup_tab")
        side_mat = blk
    elif style == "open":
        blk = black((40, 39, 44), 150)
        near = 11 if n == 0 else 4                                   # 可调的一排螺丝：琴桥拾音器靠琴桥，琴颈拾音器靠指板

        def cover(s, x, y):                                          # 两只黑色线圈骨架，中间一道深缝，各有自己的棱
            for v0 in (0, 9):
                s.panel(x, y + v0, x + w, y + v0 + 8, blk, 0, 0, 1.6, -1.0)
            s.rect(x + 1, y + 8, x + w - 1, y + 9, blk, -3, -0.8)
            for k in range(6):
                u = x + 3 + int(round(k * 4.8))
                for v in (4, 11):
                    if v == near:                                    # 一字槽螺丝
                        for a, b, t in ((0, 0, 1.6), (1, 0, -2.4), (0, 1, -2.4), (1, 1, 0.4)):
                            s.px(u + a, y + v + b, screw_, t, 0.1)
                    else:                                            # 光面圆柱
                        for a, b, t in ((0, 0, 1.4), (1, 0, 0.6), (0, 1, 0.6), (1, 1, -0.6)):
                            s.px(u + a, y + v + b, L.NICKEL, t, 0.1)
        side_mat = blk
    elif style in L.HL.COVERS:
        cover, side_mat = L.HL.COVERS[style](shiny, screw_, w, h)
    else:
        near = 3 if n else h - 5                                     # 一排可调螺丝：琴颈拾音器靠指板、琴桥拾音器靠琴桥

        def cover(s, x, y):
            for a in range(w):
                for b in range(h):
                    e = min(a, b, w - 1 - a, h - 1 - b)
                    t = (1.8 if b == 0 or a == 0 else -1.8) if e == 0 else 0.9 if sheen(a, b, 34, 14, 23) else -0.2      # 平的金属罩：一道斜反光
                    s.px(x + a, y + b, shiny, t, 0, slope=((a == w - 1) * 0.5 - (a == 0) * 0.5, (b == h - 1) * 0.5 - (b == 0) * 0.5))
            for k in range(6):
                u, v = x + 3 + int(round(k * 4.8)), y + near
                s.px(u, v, screw_, 1.6, 0.2)
                s.px(u + 1, v, screw_, -3, -0.3)
                s.px(u, v + 1, screw_, -3, -0.3)
                s.px(u + 1, v + 1, screw_, -1, 0.1)
        side_mat = None
    A.add(key, w, h, cover)
    if side_mat:
        A.add("pu_side", 8, 4, lambda s, x, y: s.panel(x, y, x + 8, y + 4, side_mat, 0, -0.4, 1.2, -1))
    sd = A["pu_side"] if side_mat else A["chrome_v"]
    uv = A[key][1]
    q = 1 / P
    for a, b, zt in ((0, q, top - 0.02), (q, 0, top)):               # 两只盒子叠出一像素的圆角
        els.append(L.el(7 + a, yc - h / 32 + b, base, 9 - a, yc + h / 32 - b, zt, {"south": ("parts", L._sub(uv, a / 2, b / (h / 16), 1 - a / 2, 1 - b / (h / 16))), **L.side_faces(sd)},
                        name="pickup" if a else "pickup_end"))


# ------------------------------------------------------------------ 旋钮
def knobs(els, A, body, spec, at, HW, marks):
    """speed 直筒（一样粗、顶面一圈数字）/ tophat 礼帽（宽帽檐 + 直筒）/ witch 女巫帽（帽檐 + 细柄，顶上浅色圆片）/ barrel 金属圆筒。直径约 25 / 27 / 20 mm（照片实测），高度约 15–18 mm 是估计。"""
    shiny, satin, screw_ = HW
    kind = spec["knob"]
    if kind == "barrel":
        A.add("k_rim", 9, 9, L.turned_top(9, shiny, 1.1, -1.0, 0, under=6))
        A.add("k_dome", 6, 6, L.turned_top(6, shiny, 1.0, 0.3, 1.2, pointer=[(3, 0, S.Mat((34, 32, 40), 150)), (3, 1, S.Mat((34, 32, 40), 150))]))
        A.add("k_side", 8, 6, lambda s, u, v: [s.px(u + a, v + b, S.Mat(None, 180, shiny.f0, 0, S.p_knurl, colors=shiny.colors), 0.6 - 0.35 * b) for a in range(8) for b in range(6)])
        parts = [(9, 0, 0.37, "k_rim", "k_side"), (6, 0.37, 0.43, "k_dome", "chrome_v")]
    elif kind == "speed":
        m_, ink = black(spec["knob_rgb"], 206), S.Mat(spec["knob_ink"], 150)
        ticks = [(a, b, ink) for a, b in ((1, 3), (1, 6), (2, 8), (3, 1), (6, 1), (8, 2), (9, 4), (9, 7), (4, 9), (7, 9))]
        A.add("k_dome", 11, 11, L.turned_top(11, m_, 1.8, -0.2, 0.2, ticks=ticks, pointer=[(5, 0, ink), (5, 1, ink), (5, 2, ink)]))
        A.add("k_side", 9, 6, lambda s, u, v: [s.px(u + a, v + b, m_, (1.0 if a == 2 else -0.8 if a > 6 else 0) - 0.25 * b) for a in range(9) for b in range(6)])
        parts = [(11, 0, 0.36, "k_dome", "k_side")]
    else:
        rgb = spec["knob_rgb"]
        dark = sum(rgb) < 200
        m_ = black(rgb, 206) if dark else S.Mat(rgb, 206, 24, 0, S.p_flat, 1.25)
        ink = S.Mat(spec["knob_ink"] or ((206, 176, 104) if dark else (138, 88, 34)), 150)
        cap = spec["knob_cap"]
        cm = shiny if cap == "metal" else S.Mat(cap, 170, 11) if cap else None
        ticks = [(a, b, ink) for a, b in ((0, 4), (1, 2), (1, 7), (3, 1), (6, 0), (8, 1), (9, 3), (10, 5), (9, 8), (2, 9))]      # 帽檐一圈数字：每个一像素
        d2 = 9 if kind == "tophat" else 7
        A.add("k_rim", 11, 11, L.turned_top(11, m_, 1.3, -0.2, 0, under=d2, ticks=ticks))

        def top(s, x, y):
            L.turned_top(d2, m_, 1.4, 0.2, 0.6)(s, x, y)
            if cm:
                L.turned_top(5, cm, 0.6, 0.2, 0.9)(s, x + (d2 - 5) // 2, y + (d2 - 5) // 2)
            else:
                s.px(x + d2 // 2, y, ink, 0)
                s.px(x + d2 // 2, y + 1, ink, 0)
        A.add("k_dome", d2, d2, top)
        A.add("k_side", 9, 6, lambda s, u, v: [s.px(u + a, v + b, m_, (1.0 if a == 2 else -0.8 if a > 6 else 0) - 0.25 * b) for a in range(9) for b in range(6)])
        parts = [(11, 0, 0.09, "k_rim", "k_side"), (d2, 0.09, 0.43, "k_dome", "k_side")]
    d0 = parts[0][0]
    for mx, my in at:
        x, y = (snap(v, d0) for v in L.G.mm(mx, my))
        r = d0 / 2 / P
        zc, lo = body.top(x - r * 0.8, y - r * 0.8, x + r * 0.8, y + r * 0.8)
        for n, (d, za, zb, top_, side_) in enumerate(parts):
            cx, cy = (x, y) if d % 2 == d0 % 2 else (x + 1 / 32, y + 1 / 32)
            turned(els, A, cx, cy, min(lo, zc) if n == 0 else zc + za, zc + zb, d, top_, side_, "knob" if n == len(parts) - 1 else "knob_part")
        marks.append((x - 0.25, y - 0.25, x + 0.25, y + 0.25, True))


def turned(els, A, x, y, z0, z1, d, top, side, name):
    """同 luthier.turned，第一只叫 name，其余叫 knob_part。"""
    L.turned(els, A, x, y, z0, z1, d, top, side, (name, "knob_part"))


def toggle(els, A, body, spec, x, y, HW, marks):
    """三挡拨杆：贴着面板的圆垫圈（薄片，一张镂空贴图）、圆螺母、斜着的杆和圆头杆帽。垫圈约 34 mm（照片实测）。"""
    shiny, satin, screw_ = HW
    o = spec["toggle"]
    d = o["d"]
    x, y = snap(x, d), snap(y, d)
    r = d / 2 / P
    hi, lo = body.top(x - r * 0.75, y - r * 0.75, x + r * 0.75, y + r * 0.75)
    m_ = S.Mat(o["rgb"], 180, 11) if o.get("rgb") else satin
    c = (d - 1) / 2

    def washer(s, u, v):
        for a in range(d):
            for b in range(d):
                q = math.hypot(a - c, b - c)
                if q <= d / 2:
                    out = q > d / 2 - 1.1
                    s.px(u + a, v + b, m_, (0.9 if a + b < d - 1 else -0.9 if not o.get("edge") else 0.9) if out else 0, 0)
                    if out and o.get("edge"):
                        s.px(u + a, v + b, S.Mat(o["edge"], 180, 11), 0.4 if a + b < d - 1 else -0.6, 0)
        if o.get("ink"):                                             # 上下两行小字缩到一像素高：断开的短划，不写成能认的词
            ink = S.Mat(o["ink"], 150, 231 if o.get("gilt") else 11)
            for k, b in ((0, 2), (1, d - 3)):
                for a in range(4, d - 4):
                    if a % 3 != 1:
                        s.px(u + a, v + b, ink, 0, 0.05)
        s.shade(u + int(c) - 3, v + int(c) - 2, u + int(c) + 5, v + int(c) + 6, 1.2, 200)
    A.add("washer", d, d, washer)
    els.append(L.el(x - r, y - r, hi + 0.03, x + r, y + r, hi + 0.03, {"south": A["washer"]}, name="washer"))
    nd = 7 if d % 2 else 6
    A.add("sw_nut", nd, nd, lambda s, u, v: (L.turned_top(nd, shiny, 1.3, -0.4, 0.6)(s, u, v), s.disc(u + nd / 2, v + nd / 2, 1.6, S.Mat((30, 28, 34), 60), 0, -0.6)))
    turned(els, A, x, y, lo, hi + 0.13, nd, "sw_nut", "chrome_v", "switch_nut")
    rot = (22.5, "x", (x, y, hi))
    tip = S.Mat(o["tip"], 190, 14) if o.get("tip") else shiny
    A.add("sw_tip", 4, 5, lambda s, u, v: [s.px(u + a, v + b, tip, (1.8, 1.0, 0, -0.6, -1.6)[b] - (0.6 if a == 3 else 0), 0) for a in range(4) for b in range(5)])
    els.append(L.el(x - 0.055, y - 0.055, hi + 0.05, x + 0.055, y + 0.055, hi + 0.40, L.side_faces(A["chrome_v"]), name="switch_stem", rot=rot))
    els.append(L.el(x - 0.11, y - 0.11, hi + 0.38, x + 0.11, y + 0.11, hi + 0.62, {"south": A["sw_tip"], **L.side_faces(A["sw_tip"])}, name="switch", rot=rot))
    if hi - lo < 0.2:
        marks.append((x - r * 0.8, y - r * 0.8, x + r * 0.8, y + r * 0.8, True))


def blade(els, A, body, spec, x, y, HW):
    """多挡拨杆：一条细槽、两头各一颗螺丝（薄片，一张镂空贴图）、斜伸出来的金属杆和小方帽。槽长约 34 mm 是估计。"""
    shiny, satin, screw_ = HW
    o = spec["blade"]
    x, y = snap(x, 5), snap(y, 15)
    hi, lo = body.top(x - 0.1, y - 0.3, x + 0.1, y + 0.3)

    def slot(s, u, v):
        s.rect(u + 1, v + 3, u + 4, v + 14, S.Mat((22, 21, 26), 60), 0, -0.6)
        for w in (v, v + 15):
            screw(s, u + 1, w, screw_)
    A.add("blade_slot", 5, 17, slot)
    rot = (o["turn"], "z", (x, y, 8))
    els.append(L.el(x - 5 / 32, y - 17 / 32, hi + 0.02, x + 5 / 32, y + 17 / 32, hi + 0.02, {"south": A["blade_slot"]}, name="switch_slot", rot=rot))
    A.add("blade_tip", 4, 5, lambda s, u, v: s.panel(u, v, u + 4, v + 5, black(o["tip"], 176), 0, 0.4, 1.8, -1))
    els.append(L.el(x - 0.04, y + 0.06, lo, x + 0.04, y + 0.2, hi + 0.26, L.side_faces(A["chrome_v"]), name="switch_stem", rot=rot))
    els.append(L.el(x - 0.125, y - 0.03, hi + 0.24, x + 0.125, y + 0.28, hi + 0.46, {"south": A["blade_tip"], **L.side_faces(A["blade_tip"])}, name="switch", rot=rot))


# ------------------------------------------------------------------ 护板、背面盖板、插孔、背带钉
def polygon_cells(poly_mm, q=0.125):
    """毫米轮廓 → q 单位的格子，去掉单格毛刺。"""
    X = L.X
    cells = X.clean(X.cells_of([L.G.mm(x, y) for x, y in poly_mm], q))
    sq = [{(i + a, j + b) for a in (0, 1) for b in (0, 1)} for i, j in cells]
    return set().union(*[g for g in sq if g <= cells])


def guard(els, A, tex, body, o, HW, marks, key="guard", base=0.0):
    """护板：板面一张镂空贴图（外形到两像素），四周的厚度由盒子给出。lift > 0 时悬在拱面上方，影子落在下面的琴身上。"""
    q = 0.125
    X = L.X
    inside = lambda c: (c[0] // 2, c[1] // 2) in body.cells and (c[0] // 2, c[1] // 2) not in body.rim
    cells = {c for c in polygon_cells(o["mm"], q) if inside(c)}
    x0 = min(X.cell_x0(i, q) for i, _ in cells)
    y1 = max(X.cell_y0(j, q) for _, j in cells) + q
    w, h = max(X.cell_x0(i, q) for i, _ in cells) + q - x0, y1 - min(X.cell_y0(j, q) for _, j in cells)
    s = tex[key] = S.Surf(256, ppu=P)
    px = {(int(round((X.cell_x0(i, q) - x0) * P)) + a, int(round((y1 - X.cell_y0(j, q) - q) * P)) + b) for i, j in cells for a in (0, 1) for b in (0, 1)}
    face, plies = L.TORTOISE if o.get("mat") == "tortoise" else o["mat"] if o.get("mat") else black(o["rgb"], 200) if sum(o["rgb"]) < 200 else S.Mat(o["rgb"], 200, 11, 0, S.p_flat, 0.8), _ply(o.get("ply", ()))
    ring = rings_from_edge(px, max(2, len(plies)))
    for u, v in px:
        r = ring.get((u, v), 9)
        up = (u, v - 1) not in px or (u - 1, v) not in px
        if r <= len(plies):
            s.px(u, v, plies[r - 1], 0.4 if up else -0.4, 0)
        else:
            s.px(u, v, face, (0.9 if up else -0.9) if r == 1 else 0, 0)
    if o.get("mount"):                                               # 零件装在护板上：影子落在护板上
        from types import SimpleNamespace
        L.contact(s, SimpleNamespace(x0=x0, y1=y1), marks)
    if o.get("art"):                                                 # 刻在板面上的图案
        L.HL.ART[o["art"]](s, lambda mx, my: (int(round((L.G.mm(mx, my)[0] - x0) * P)), int(round((y1 - L.G.mm(mx, my)[1]) * P))), o["mm"])
    lift = o.get("lift", 0)
    z = body.z1 + lift + base
    t = 0.0625
    for mx, my in o.get("screws", ()):
        x, y = L.G.mm(mx, my)
        u, v = int((x - x0) * P), int((y1 - y) * P)
        s.shade(u - 1, v - 1, u + 3, v + 3, 0.8, 220)
        screw(s, u, v, HW[2])
    els.append(L.el(x0, y1 - h, z + t, x0 + w, y1, z + t, {"south": (key, [0, 0, w, h])}, name="guard"))
    side = min(p for p in px if ring.get(p) == 1)
    uv = [side[0] / P, side[1] / P, (side[0] + 1) / P, (side[1] + 1) / P]
    seen = set()
    for i0, j0, i1, j1 in L.cover(cells)[:o.get("boxes", 7)]:
        els.append(L.el(X.cell_x0(i0, q), X.cell_y0(j0, q), z, X.cell_x0(i1, q), X.cell_y0(j1, q), z + t - 0.004, L.side_faces((key, uv)), name="guard_edge"))
        seen |= {(i, j) for i in range(i0, i1) for j in range(j0, j1)}
    b, bx0, by1 = (tex["body"], body.x0, body.y1) if key == "guard" else tex["_under"]
    ox, oy = int(round((x0 - bx0) * P)), int(round((by1 - y1) * P))
    if o.get("upper"):                                               # 第二层板：叠在第一层上面，影子落在第一层
        tex["_under"] = (s, x0, y1)
        guard(els, A, tex, body, {**o, "ply": (), "screws": (), **o["upper"], "upper": None}, HW, marks, "guard2", t)
        del tex["_under"]
    reach = 3 if lift else 1                                         # 悬得越高影子落得越远（光从左上来）
    for u, v in {(u + k, v + k) for u, v in px for k in range(1, reach + 1)} | {(u - 1, v) for u, v in px} | {(u, v - 1) for u, v in px}:
        b.shade(ox + u, oy + v, ox + u + 1, oy + v + 1, 1.7 if lift else 1.2, 180)
    if o.get("bracket"):                                             # 侧面的金属支架：从护板边下面伸到琴身侧缘
        (ax, ay), (bx, by_) = (L.G.mm(*p) for p in o["bracket"])
        lo = body.top(bx - 0.05, by_ - 0.05, bx, by_ + 0.05)[1]
        rod = {d: A["chrome_v"] for d in ("south", "up", "down", "east", "west")}
        els.append(L.el(min(ax, bx), ay - 0.0625, z - 0.05, max(ax, bx), ay + 0.0625, z, rod, name="guard_bracket"))
        els.append(L.el(bx - 0.0625, ay - 0.0625, lo - 0.3, bx, ay + 0.0625, z, rod, name="guard_bracket"))
    return cells


def lids(s, body, specs, HW):
    """背面与漆面齐平的盖板：多边形或圆；板比漆面亮一级、四周一道缝，黑琴上也看得出。"""
    for o in specs:
        if "disc" in o:
            x, y, r = o["disc"]
            hit = lambda a, b: math.hypot(a - x, b - y) <= r
            bx = (x - r, y - r, x + r, y + r)
        elif "pill" in o:                                            # 斜放的长圆：((一头圆心), (另一头), 半径)
            (ax, ay), (cx, cy), r = o["pill"]
            hit = lambda a, b: L.poly_dist([(ax, ay), (cx, cy)], a, b) <= r
            bx = (min(ax, cx) - r, min(ay, cy) - r, max(ax, cx) + r, max(ay, cy) + r)
        else:
            poly = [(a, b) for a, b in o["mm"]]
            hit = lambda a, b: L._inside(poly, a, b)
            bx = (min(a for a, _ in poly), min(b for _, b in poly), max(a for a, _ in poly), max(b for _, b in poly))
        px = set()
        for i in range(int((8 + bx[0] / U - body.x0) * P) - 1, int((8 + bx[2] / U - body.x0) * P) + 2):
            for j in range(int(bx[1] / U * P) - 1, int(bx[3] / U * P) + 2):
                x_, y_ = body.x0 + (i + 0.5) / P, (j + 0.5) / P
                if hit((x_ - 8) * U, y_ * U):
                    px.add((body.px("back", x_), body.py(y_)))
        px = {p for p in px if sum((p[0] + a, p[1] + b) in px for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1))) >= 2}
        ring = rings_from_edge(px, 2)
        gap = S.Mat((10, 9, 12), 40, 6)
        lid = S.Mat(None, 128, 10, colors=[(22, 22, 25), (28, 28, 32), (34, 34, 38), (40, 39, 45), (62, 62, 70), (84, 84, 94), (100, 100, 110)])
        for u, v in px:
            r = ring.get((u, v), 9)
            up = (u, v - 1) not in px or ring.get((u, v - 1)) == 1 or ring.get((u - 1, v)) == 1
            if r == 1:
                s.px(u, v, gap, 0, -0.9, ao=170)
            else:
                s.px(u, v, lid, (1 if up else 0) if r == 2 else 0, -0.2)
        if o.get("slot"):                                            # 盖板上的长孔：看得见里面六个穿弦孔
            x0, y0, x1, y1 = o["slot"]
            ua, ub = sorted((body.px("back", 8 + x0 / U), body.px("back", 8 + x1 / U)))
            va, vb = sorted((body.py(y0 / U), body.py(y1 / U)))
            brass = S.Mat(None, 190, 255, colors=S.BRASS_RAMP)
            for u in range(ua, ub + 1):
                for v in range(va, vb + 1):
                    if not (u in (ua, ub) and v in (va, vb)):
                        s.px(u, v, gap, 0, -1.4, ao=150)
            for k in range(6):
                u, v = ua + 2 + int(round(k * (ub - ua - 5) / 5)), (va + vb) // 2
                for a, b, t in ((0, 0, 0.4), (1, 0, -0.6), (0, 1, -0.6), (1, 1, -1.6)):
                    s.px(u + a, v + b, brass, t, -0.8, ao=190)
        for mx, my in o.get("screws", ()):
            screw(s, body.px("back", 8 + mx / U), body.py(my / U), HW[2])


def jack_and_pins(els, A, body, spec, HW):
    shiny, satin, screw_ = HW
    j = spec["jack"]
    hole = S.Mat((22, 20, 26), 50)

    def nut(s, x, y):
        s.disc(x + 3.5, y + 3.5, 3.5, shiny, 0.8, 0.2, edge=(1.1, -0.6))
        s.disc(x + 3.5, y + 3.5, 1.7, hole, 0, -1)
    if j and "side" in j:                                            # 侧面的方板：约 36 mm 见方，四颗螺丝
        m_ = S.Mat(j["rgb"], 180, 11) if j.get("rgb") else satin

        ph, pw = j.get("size", (15, 15))                             # 沿琴长、沿厚度（像素）

        def plate(s, x, y):
            s.panel(x, y, x + pw, y + ph, m_, 0, 0, 0.9, -1.2)
            for a in (1, pw - 3):
                for b in (1, ph - 3) if ph > 12 else (ph // 2 - 1,):
                    screw(s, x + a, y + b, screw_)
            nut(s, x + (pw - 7) // 2, y + (ph - 7) // 2)
        A.add("jack_plate", pw, ph, plate)
        y = round(j["side"] / U * P) / P
        rows = [body.rows[k][1] for k in body.rows if y - ph / 32 < L.cy0(k) + 0.125 < y + ph / 32]
        x = L.cx0(max(rows)) + L.C
        z = (body.z0 + body.z1 - max([f["drop"] for f in body.arches["front"] if f["kind"] == "carve"] or [0])) / 2 - 0.05
        els.append(L.el(x - 0.25, y - ph / 32, z - pw / 32, x + 0.05, y + ph / 32, z + pw / 32, {"east": A["jack_plate"], **{d: ("parts", L._sub(A["jack_plate"][1], 0, 0, 1, 1 / ph)) for d in ("up", "down", "north", "south")}},
                        name="jack_plate"))
    elif j:
        A.add("jack", 7, 7, nut)
        x, y = (snap(v, 7) for v in L.G.mm(*j["face"]))
        z = body.top(x, y)[0] + 0.05
        els.append(L.el(x - 7 / 32, y - 7 / 32, z, x + 7 / 32, y + 7 / 32, z, {"south": A["jack"]}, name="jack"))
    if spec["pins"]:
        A.add("pin2", 6, 6, lambda s, x, y: L.turned_top(6, shiny, 1.2, 0, 0.8)(s, x, y) or [s.px(x + a, y + b, shiny, -1) for a in range(6) for b in range(6) if s.rgb[(y + b) * s.w + x + a] is None])
    for p in spec["pins"]:
        f = {d: A["pin2"] for d in ("south", "north", "east", "west", "up", "down")}
        if p[0] == "top":                                            # 肩部外缘：钉子朝上
            x = round((8 + p[1] / U) * P) / P
            y = min(max(L.cy0(j_) for i, j_ in body.cells if i == k) for k in {int(math.floor((x + d - L.X.GX) / L.C)) for d in (-0.18, 0.18)}) + L.C
            els.append(L.el(x - 0.1875, y - 0.25, 8 - 0.1875, x + 0.1875, y + 0.19, 8 + 0.1875, f, name="strap_pin"))
        else:
            x, y = (round(v * P) / P for v in L.G.mm(p[1], p[2]))
            els.append(L.el(x - 0.1875, y - 0.1875, body.z0 - 0.17, x + 0.1875, y + 0.1875, body.z0 + 0.1, f, name="strap_pin"))


# ------------------------------------------------------------------ 指板
BIRDS = {   # 品记上的小鸟：自己画的十种姿势，越靠琴身越小；品号 → 点阵
    3: ["##.............", ".###...........", "..#####........", "...######..###.", "....###########", "##..##########.", ".###########...", "...########....", ".....###......."],
    5: ["#.............#", "##...........##", ".###...#...###.", "..####.#.####..", "...#########...", ".....#####.....", "......###......", ".....##.##....."],
    7: ["......##.....", ".....####....", "##..######...", ".############", "..#########..", "....#####....", ".....##......"],
    9: [".........###", "......####..", "#...#####...", "##########..", ".########.##", "...####....."],
    12: [".#.......#.", ".###...###.", "..#######..", "#########..", ".######....", "...##......"],
    15: ["##......#..", ".####.###..", "..########.", "#######....", "...##......"],
    17: ["#....###..", ".########.", "..#######.", "...##....."],
    19: ["..##...##", ".#######.", "######...", "..##....."],
    21: ["##..###.", ".#######", "...###.."],
    24: [".#...#.", "..###..", "####..."],
}


def board_inlays(fb, style, fv, frets, pearl):
    """trapezoid 梯形（低音侧长、高音侧短）/ big_blocks 几乎满宽的方块（从 1 品起）/ flags 斜切带缺口的旗形（从 1 品起）/ birds 小鸟。指板宽 24 像素。"""
    marks = ([1] if style in ("big_blocks", "flags") else []) + [n for n in L.X.INLAY_FRETS if n <= frets]
    for n in marks:
        a, b = fv[n - 1], fv[n]
        gap = b - a
        cy = (a + b) / 2
        if style == "birds":
            rows = BIRDS[n]
            x0, y0 = 12 - max(map(len, rows)) // 2, int(round(cy + 0.5 - len(rows) / 2))
            for r_, row in enumerate(rows):
                for q, ch in enumerate(row):
                    if ch == "#":
                        fb.px(x0 + q, y0 + r_, pearl, 0.8 if r_ == 0 or rows[r_ - 1].ljust(len(row), ".")[q] == "." else 0)
            fb.px(29, int(cy), pearl, 0.6)                           # 侧点
        elif style == "humps":                                       # 驼峰块：靠低音侧一整块，上沿拱起来
            h = max(4, int(round(gap * 0.62)))
            y0 = int(round(cy - h / 2))
            for q in range(18):
                top_ = int(round((1 - math.sin((q + 0.5) / 18 * math.pi)) * h * 0.55))
                for k in range(top_, h):
                    fb.px(3 + q, y0 + k, pearl, 0.8 if k == top_ else 0)
        elif style == "crowns":                                      # 皇冠：平底，上面三个尖，中间最高
            h = max(5, int(round(min(gap * 0.7, 16))))
            y0 = int(round(cy - h / 2))
            for q in range(14):
                d = abs(q - 6.5)
                peak = 0 if d < 1 else 0.55 if d < 2.6 else 0.2 if d < 4.2 else 0.6 if d < 5.6 else 0.3
                for k in range(int(round(peak * h)), h):
                    if not (k == h - 3 and h > 7 and 1 < q < 12):    # 冠底一道细缝
                        fb.px(5 + q, y0 + k, pearl, 0.8 if q < 7 else 0)
        elif style == "leaves":                                      # 两片错开的翼形叶子
            for sgn in (-1, 1):
                for q in range(8):
                    w = (1, 2, 3, 3, 2, 2, 1, 1)[q]
                    for k in range(w):
                        u, v = 12 + sgn * q - (1 if sgn < 0 else 0), int(round(cy)) + sgn * (k + (q // 4) - 1)
                        fb.px(u, v, pearl, 0.8 if k == 0 else 0)
        elif style == "wedges":                                      # 三角：底边在低音侧，尖朝高音侧
            h = max(4, int(round(gap * 0.66)))
            for q in range(18):
                w = h * (1 - q / 18) / 2
                for k in range(int(round(cy - w)), int(round(cy + w))):
                    fb.px(3 + q, k, pearl, 0.8 if k == int(round(cy - w)) else 0)
        elif style == "trapezoid":
            h = max(4, int(round(gap * 0.66)))
            cut = max(1, int(round(h * 0.2)))
            y0 = int(round(cy - h / 2))
            for q in range(17):                                      # 上下两条斜边：越往高音侧越短
                c = int(round(cut * q / 16))
                for k in range(c, h - c):
                    fb.px(4 + q, y0 + k, pearl, 0.8 if k == c else 0)
        elif style == "big_blocks":
            h = max(4, int(round(gap * 0.70)))
            y0 = int(round(cy - h / 2))
            for q in range(18):
                for k in range(h):
                    fb.px(3 + q, y0 + k, pearl, 0.8 if k == 0 else -0.8 if k == h - 1 and h > 5 else 0)
        else:
            h = max(3, int(round(gap * 0.62)))
            y0 = int(round(cy - h / 2))
            for q in range(18):
                lift = min(q, 13) * h // 40                          # 整面旗往高音侧斜，旗尾那几列不再错开
                for k in range(h):
                    if q > 13 and abs(k - (h - 1) / 2) < (q - 13) * h / 14:      # 旗尾的 V 形缺口
                        continue
                    fb.px(3 + q, y0 + k - lift, pearl, 0.8 if k == 0 else 0)


def bind_board(fb, rgb, fv, frets, rows):
    """指板包边：两边各一像素 + 整个侧面，侧点是黑的。"""
    m_, dot = rgb if isinstance(rgb, S.Mat) else S.Mat(rgb, 190, 11), S.Mat((40, 34, 34), 120)
    for v in range(rows):
        fb.px(0, v, m_, 0.6)
        fb.px(23, v, m_, 0)
        for u in range(28, 32):
            fb.px(u, v, m_, -0.2 if u > 28 else 0.4)
    for n in L.X.INLAY_FRETS:
        if n <= frets:
            v = int((fv[n - 1] + fv[n]) / 2)
            fb.px(29, v, dot)
            fb.px(30, v, dot)


# ------------------------------------------------------------------ 3+3 后倾琴头
WORDS = {   # 琴头顶上横排的品牌字：自己画的点阵，不描任何商标
    "gibsen": [".####..#.#.........................",
               "#....#...#.........................",
               "#......#.#.....###..##..###........",
               "#..###.#.####.#....#..#.#..#.......",
               "#....#.#.#..#..##..####.#..#.......",
               "#....#.#.#..#....#.#....#..#.......",
               ".####..#.###..###...###.#..#......."],
    "gretch": [".####............#.......#...",
               "#....#..........###......#...",
               "#......#.#..##...#...###.###.",
               "#..###.##..#..#..#..#....#..#",
               "#....#.#...####..#..#....#..#",
               "#....#.#...#.....#..#....#..#",
               ".####..#....###..##..###.#..#"],
    "marlowe": ["#...#..........#...............",
                "##.##..........#...............",
                "#.#.#.###.#.##.#.###.#...#.###.",
                "#...#...#.##...#.#.#.#.#.#.#.#.",
                "#...#.###.#....#.#.#.#.#.#.##..",
                "#...#.###.#....#.###..#.#..###."],
    "talon": ["#####......#..........",
              "..#........#..........",
              "..#....###.#..##..###.",
              "..#...#..#.#.#..#.#..#",
              "..#...#..#.#.#..#.#..#",
              "..#....###.#..##..#..#"],
    "esb": ["#####..#####.#####.",
            "##....##.....##..##",
            "##....##.....##..##",
            "####...####..#####.",
            "##........##.##..##",
            "##........##.##..##",
            "#####.#####..#####."],
}
EMBLEMS = {   # 弦柱中间的小镶嵌（两边的弦留出空）：自己的图案，左右对称
    "shards": ["....#....", "....#....", "...###...", "...###...", "..##.##..", "..##.##..", ".##...##.", ".##.#.##.", "....#....", "...###...", "...###...", "..#####..", "..#####..",
               "...###...", "...###...", "....#....", ".##.#.##.", ".##...##.", "..##.##..", "..##.##..", "...###...", "...###...", "....#....", "....#...."],
    "crown": ["....#....", "...###...", "#..###..#", "##.###.##", "#########", "#########", ".#######.", "..#####..", ".........", ".#######.", ".#######.", "..#####.."],
    "sprout": ["....#....", "...###...", "...###...", "...###...", ".#..#..#.", "###.#.###", ".###.###.", "..##.##..", "...###...", "....#....", "....#...."],
}
TRUSS = {   # 琴颈调节孔盖板：从上（远离弦枕）到下各行的半宽（像素），整体左右对称
    "bell": [1, 2, 2, 3, 3, 3, 3, 3, 3, 3, 3, 4, 4, 4, 5, 5, 6, 6, 6, 6],
    "leaf": [1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 5, 5, 5, 5, 4, 4],
    "vee": [9, 8, 7, 6, 5, 4, 4, 3, 3, 3, 3, 3, 3, 4, 4, 5, 5, 6, 6, 5, 3],      # 上宽下收的小牌子：估计
    "slim": [2, 3] + [4] * 20 + [3],                                 # 约 17 × 50 mm（照片实测）
    "bullet": [1, 2, 3, 3, 4, 4, 5, 5, 6, 6, 6, 7, 7, 7, 8, 8, 8, 8, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 8, 8, 8, 8, 7, 6],      # 子弹形，约 95 mm 长（照片实测），宽收到 40 mm 让开弦柱
}


def _interp(pts, v):
    for (a, p), (b, q) in zip(pts, pts[1:]):
        if a <= v <= b:
            return p + (q - p) * (v - a) / ((b - a) or 1)
    return pts[-1][1] if v > pts[-1][0] else pts[0][1]


def head_shape(o):
    """两条线定形：side = 离弦枕多高 → 半宽；top = 离中线多远 → 顶边多高（毫米）。取到一像素，左右镜像。返回 (各行半宽, 各列高度)。"""
    H = int(round(max(y for _, y in o["top"] + o.get("top_bass", [])) / U * P))
    half = [int(round(_interp(o["side"], (v + 0.5) / P * U) / U * P)) for v in range(H)]
    n = max(half)
    tops = [int(round(_interp(o["top"], (u + 0.5) / P * U) / U * P)) for u in range(n)]
    return half, tops


def head_cells(o):
    if o.get("outline"):                                             # 单排弦钮：不对称，直接取描边（grid：几像素一格）
        g = o.get("grid", 1)
        k = g / P
        cells = L.X.clean({(i, j) for i, j in L.X.R.rasterize([(x / U, y / U) for x, y in O._ccw(O._smooth(o["outline"]))], k) if j >= 0})
        return {(i * g + a, j * g + b) for i, j in cells for a in range(g) for b in range(g)}
    half, tops = head_shape(o)
    right = {(u, v) for v, w in enumerate(half) for u in range(w) if v < tops[u]}
    left = {(u, v) for v, w in enumerate(half) for u in range(w) if v < head_shape({**o, "top": o["top_bass"], "top_bass": o["top"]})[1][u]} if o.get("top_bass") else right
    return right | {(-1 - u, v) for u, v in left}


def headstock(m, spec, A, tex, nut_y, nt, z1, sx, HW, coat):
    """先按不倾斜画在 (8, yp) 之上，剔掉看不见的面，再整体绕弦枕后沿转 22.5°。"""
    from . import meshpack as MP
    shiny, satin, screw_ = HW
    o = spec["head"]
    cells = head_cells(o)
    inline = o["layout"] == "6"
    hw, H = max(max(u, -1 - u) for u, _ in cells) + 1, max(v for _, v in cells) + 1
    yp, T = nut_y + nt, 0.375
    zb = z1 - T
    wood = L.WOODS.get(spec["wood"]) or coat["neck"]
    face = (coat.get("head") or coat["mats"][0]) if o["face"] == "paint" else S.Mat(None, 232, 6, colors=[(8, 8, 10), (12, 12, 14), (16, 15, 18), (21, 20, 23), (44, 43, 49), (66, 65, 73), (90, 88, 98)])
    f, b, es = (tex.setdefault(k, S.Surf(n, ppu=P)) for k, n in (("head", 256), ("head_back", 256), ("head_side", 256)))
    uvx = lambda i: i + hw                                           # 正面：第几列像素
    at = lambda v: H - 1 - v                                         # 第几行（v 从弦枕往上数）
    plies = _ply((spec["binding"] or {}).get("head", ()))
    ring = rings_from_edge(cells, max(2, len(plies)))
    for i, v in cells:
        r = ring.get((i, v), 9)
        edge_x = (i + 1, v) not in cells or (i - 1, v) not in cells
        sl = ((0.45 if ((i + 1, v) not in cells if inline else i >= 0) else -0.45), 0) if edge_x else (0, -0.45) if (i, v + 1) not in cells else None
        if r <= len(plies):
            f.px(uvx(i), at(v), plies[r - 1], 0.6 if r == 1 else 0, 0, slope=sl)
        else:
            f.px(uvx(i), at(v), face, 1.0 if r == 1 else 0, 0, slope=sl)      # 最外一像素提亮：黑面板和黑背景、黑侧面分得开；左右一样
        b.px(hw - 1 - i, at(v), wood, -0.6 if r == 1 else 0, 0, slope=sl and (-sl[0], sl[1]))
    # 侧面：最前面一像素是包边或面板的黑边，往后是木头
    front = (plies[0] if plies else face)
    for u in range(12):
        for v in range(120):
            mat, t = (front, 0.2) if u < (2 if plies else 1) else (wood, (0.2, 0.2, 0, 0, -0.5, -1)[min(5, u)])
            es.px(u, v, mat, t, slope=((u - 2.5) * 0.12, 0))
            es.px(16 + v, 16 + u, mat, t, slope=(0, (u - 2.5) * 0.12))
            es.px(16 + v, 32 + u, front, 2 if inline and not plies else -0.2)      # 朝弦枕的一面：后倾以后正面看得见，跟面板同色才不像毛刺；单排的台阶多，跟面板的亮边同色
    # ---- 五金的位置：左右严格镜像
    posts = [(px_, mm / U * P) for px_, mm in o["posts"]] if not inline else [(-px_, y) for px_, y in o["posts"]]       # 单排：全在低音侧，离中线带正负号
    sides = (-1,) if inline else (-1, 1)
    treble = [(px_, mm / U * P) for px_, mm in o.get("posts_treble", ())] or posts        # 两排弦柱高低错开的琴头
    row = lambda d: treble if d > 0 else posts
    for d in sides:
        for px_, y in row(d):
            cu, cv = hw + d * px_, H - round(y)
            f.disc(cu, cv, 4.3, face, -1, 0)
            f.disc(cu, cv, 3.6, shiny, 0.4, 0.2, edge=(1.0, 1.2), dome=0.3)
            f.disc(cu, cv, 2.1, shiny, -1.8, 0)
    word = _word(f, o, cells, hw, H, posts)
    if o.get("emblem"):
        rows = EMBLEMS[o["emblem"]["shape"]]
        pearl = S.Mat((220, 216, 202), 196, 14, 0, S.p_flat, 0.8)
        at_ = o["emblem"].get("at")                                  # 不在中线上的图案：中心在第几像素
        cv = H - (at_[1] if at_ else int(round(o["emblem"]["mm"] / U * P)))
        for r_, row in enumerate(rows):
            for q, ch in enumerate(row):
                if ch == "#":                                        # 图案宽是奇数、琴头宽是偶数：中间一列画成两列，仍然对称
                    k = q - len(row) // 2
                    for i in (k + at_[0],) if at_ else ((k, -1 - k) if k == 0 else (k,) if k > 0 else (k - 1,)):
                        f.px(uvx(i), cv - len(rows) // 2 + r_, pearl, 1 if (abs(k) + r_) % 5 == 0 else 0, 0.05)
    out = []
    x_ = lambda i: 8 + i / P
    y_ = lambda v: yp + v / P
    g = o.get("grid", 1)
    fit = L.cover(cells) if g == 1 else [tuple(q * g for q in r_) for r_ in L.cover({(i // g, j // g) for i, j in cells})]
    # 正面整张一片镂空贴片，盖在方块前面一丝：方块接缝处露不出里面那些面的包边色
    out.append(L.el(x_(-hw), y_(0), z1 + 0.01, x_(hw), y_(H), z1 + 0.01, {"south": ("head", [0, 0, 2 * hw / P, H / P])}, name="head"))
    for i0, j0, i1, j1 in fit:
        w, h = (i1 - i0) / P, (j1 - j0) / P
        out.append(L.el(x_(i0), y_(j0), zb, x_(i1), y_(j1), z1, {
            "north": ("head_back", [(hw - i1) / P, (H - j1) / P, (hw - i0) / P, (H - j0) / P]),
            "east": ("head_side", [0, 0, T, h]), "west": ("head_side", [T, 0, 0, h]),
            "up": ("head_side", [1, 1 + T, 1 + w, 1]), "down": ("head_side", [1, 2, 1 + w, 2 + T])}, name="head"))
    if o.get("truss"):
        rows = TRUSS[o["truss"]["shape"]]
        rim = S.Mat(o["truss"].get("edge", (132, 129, 128)), 180, 11)
        blk = S.Mat(o["truss"]["rgb"], 190, 11) if o["truss"].get("rgb") else black((30, 29, 33), 200)
        n, r0 = len(rows), max(rows)
        shape = {(k, r_) for r_, w in enumerate(rows) for k in range(-w, w)}

        def cover(s, x, y):
            e = rings_from_edge(shape, 1)
            for k, r_ in shape:
                s.px(x + r0 + k, y + r_, rim if (k, r_) in e else blk, 0, 0)
            wide = o["truss"].get("spread", 0)
            for m, k in enumerate(o["truss"]["screws"]):
                c = 0 if not wide or m == 0 else wide if m == 1 else -wide      # 三颗的：顶上一颗，底下左右各一颗
                for a in (-1, 0):
                    s.px(x + r0 + a + c, y + k, screw_, 1.4, 0.1)
                    s.px(x + r0 + a + c, y + k + 1, screw_, -1, 0.1)
        A.add("truss", 2 * r0, n, cover)
        y0 = o["truss"].get("up", 2)
        for k, r_ in shape:                                          # 盖板在面板上的影子
            for a in (-1, 0, 1):
                f.shade(hw + k + a, H - y0 - n + r_, hw + k + a + 1, H - y0 - n + r_ + 2, 0.5, 210)
        out.append(L.el(8 - r0 / P, y_(y0), z1 + 0.03, 8 + r0 / P, y_(y0 + n), z1 + 0.03, {"south": A["truss"]}, name="truss_cover"))
    if o.get("blade"):
        L.HL.name_blade(out, A, o["blade"], hw, yp, z1 + 0.012, f, H, screw_)
    if o.get("volute"):                                              # 弦枕背后的加强鼓包
        q = ("head_back", [(hw - 6) / P, (H - 12) / P, (hw + 6) / P, (H - 2) / P])
        sd = ("head_side", [4 / P, 0, 6 / P, 0.6])
        out.append(L.el(8 - 0.5, y_(1), zb - 0.1, 8 + 0.5, y_(11), zb, {"north": q, **L.side_faces(sd)}, name="volute"))
    # ---- 弦钮
    k_ = o["button"]
    bw, bh = k_["size"]                                              # 伸出方向长、沿琴头方向高（像素）
    bm = S.Mat(k_["rgb"], 176, 14, 0, S.p_flat, 1.1) if k_.get("rgb") else shiny

    def button(s, x, y):
        for a in range(bw):
            for c in range(bh):
                t = (1.6 if c <= 1 else -0.2 if c < bh - 2 else -1.4) - (0.4 if a in (0, bw - 1) else 0)
                s.px(x + a, y + c, bm, t, slope=((a - (bw - 1) / 2) * 0.05, (c - (bh - 1) / 2) * 0.10))
    A.add("button", bw, bh, button)
    A.add("button_s", 3, bh, lambda s, x, y: [s.px(x + a, y + c, bm, (0.6, 0, -0.8)[a] - (0.8 if c in (0, bh - 1) else 0)) for a in range(3) for c in range(bh)])
    hh = 11 if k_["back"] == "ridged" else 9
    ww = 9
    if k_.get("housing"):
        ww, hh = k_["housing"]

    def housing(s, x, y):
        s.panel(x, y, x + ww, y + hh, shiny, 0, 0, 1.4, -1.8)
        if k_["back"] == "ridged":                                   # 长方盒，中间竖着一道凸棱
            s.rect(x + 3, y + 1, x + 4, y + hh - 1, shiny, 1.6, 0.4)
            s.rect(x + 5, y + 1, x + 6, y + hh - 1, shiny, -1.8, 0)
        else:                                                        # 密封式：圆盖
            s.disc(x + ww / 2, y + hh / 2, 3.4 if ww > 8 else 2.9, shiny, 0.4, 0.4, edge=(1.0, -1.4), dome=0.4)
    A.add("housing", ww, hh, housing)
    A.add("post", 3, 3, lambda s, x, y: [s.px(x + a, y + c, shiny, 1.8 if (a, c) == (0, 0) else -1.6 if a == c == 1 else 0.4) for a in range(3) for c in range(3)])
    A.add("post_s", 4, 4, lambda s, x, y: [s.px(x + a, y + c, shiny, (1.4, 0.4, -1.6, -0.6)[c]) for a in range(4) for c in range(4)])
    reach_ = {d: [max([-u if d < 0 else u + 1 for u, v_ in cells if v_ == v] or [0]) for v in range(H)] for d in sides}       # 弦钮那一侧的边离中线多远（像素）
    zc = z1 - T / 2 - 0.02
    zs = o.get("string_up", 0.33)
    uv = A["button"][1]
    for px_, y, only in [(a, b_, None) for a, b_ in posts] if treble is posts else [(a, b_, d) for d in sides for a, b_ in row(d)]:
        yy = y_(round(y))
        for d in sides if only is None else (only,):
            half = reach_[d]
            edge = min(half[max(0, round(y) - 2):round(y) + 3])
            tip = max(half[round(y) - 3:round(y) + 4]) + 3           # 弦钮离琴头边 3 像素
            span = lambda a, b_: tuple(sorted((8 + d * a / P, 8 + d * b_ / P)))
            s0 = bw // 2 + 1                                         # 梯形钮：里半截窄、外半截宽
            shape_ = ((tip, tip + bw, bh - 4, 0.09), (tip + s0 - 2, tip + bw - 0.5, bh - 2, 0.085), (tip + s0, tip + bw - 1, bh, 0.08))
            if k_.get("shape") == "half":                            # 半月形：里侧平直、外侧一级一级收圆
                shape_ = ((tip, tip + bw, bh - 4, 0.09), (tip, tip + bw - 1, bh - 2, 0.085), (tip + 1, tip + bw - 3, bh, 0.08))
            for a, b_, h, zt in shape_[:k_.get("boxes", 3)]:
                xa, xb = span(a, b_)
                u0, u1 = (a - tip) / bw, (b_ - tip) / bw
                cu = L._sub(uv, u0, 0.5 - h / bh / 2, u1, 0.5 + h / bh / 2)
                fu = [cu[2], cu[1], cu[0], cu[3]] if d < 0 else cu
                sd = A["button_s"]
                out.append(L.el(xa, yy - h / 32, zc - zt, xb, yy + h / 32, zc + zt, {"south": ("parts", fu), "north": ("parts", fu), **L.side_faces(sd)}, name="tuner" if h == bh - 4 else "tuner_btn"))
            xa, xb = span(edge - 1, tip + 1)
            out.append(L.el(xa, yy - 0.05, zc - 0.05, xb, yy + 0.05, zc + 0.05, {q: A["chrome_v"] for q in ("south", "north", "up", "down")}, name="tuner_shaft"))
            xa, xb = 8 + d * px_ / P - ww / 32, 8 + d * px_ / P + ww / 32
            out.append(L.el(xa, yy - hh / 32, zb - 0.13, xb, yy + hh / 32, zb, {"north": A["housing"], **L.side_faces(A["chrome_v"])}, name="tuner_housing"))
            xc = 8 + d * px_ / P
            out.append(L.el(xc - 3 / 32, yy - 3 / 32, z1, xc + 3 / 32, yy + 3 / 32, z1 + zs + 0.05, {"south": A["post"], **L.side_faces(A["post_s"])}, name="tuner_post"))
    out = MP.cull(out)
    for e in out:
        e["rotation"] = {"angle": -TILT, "axis": "x", "origin": [8, round(yp, 4), round(z1, 4)]}
    f.brand = {"px": word, "text": m["brand"]["en_us"]}
    if inline:
        return out, {"tilt": TILT, "posts": [(8 - a / P, y_(round(c))) for a, c in posts], "yp": yp, "z1": z1, "hw": hw, "inline": True}
    pos = [(8 - posts[k][0] / P, y_(round(posts[k][1]))) for k in range(3)] + [(8 + treble[k][0] / P, y_(round(treble[k][1]))) for k in (2, 1, 0)]
    return out, {"tilt": TILT, "posts": pos, "yp": yp, "z1": z1, "hw": hw}


def _word(f, o, cells, hw, H, posts):
    """品牌字放在最上面一对弦柱和顶边之间，左右居中；四周至少空一像素，碰不到弦和弦柱。"""
    w = o.get("word")
    if not w:
        return []
    rows = [r.rstrip(".") for r in WORDS[w["text"]]]
    n = max(map(len, rows))
    ink = w.get("mat") or S.Mat(w.get("rgb", (222, 218, 204)), 196, 14)
    v0 = H - int(round(w["mm"] / U * P)) - len(rows) // 2
    out = []
    for r_, row in enumerate(rows):
        for q, ch in enumerate(row):
            if ch == "#":
                p = (hw - (n + 1) // 2 + q, v0 + r_)
                if (p[0] - hw, H - 1 - p[1]) not in cells:
                    raise ValueError("字标出了琴头")
                f.px(p[0], p[1], ink, 0, 0.05)
                out.append(p)
    return out


def head_strings(s, sx, y_top, zs, h, both):
    """弦枕到弦柱：一张和琴头面平行的贴片（同样转 22.5°），绕在弦柱朝里的一侧。"""
    a = math.radians(h["tilt"])
    dy, dz = y_top - h["yp"], zs - h["z1"]
    back = dy * math.cos(a) - dz * math.sin(a)                        # 弦的转轴在琴头面上的投影：离琴头原点多远（负 = 靠琴颈）
    W = 1.6 if not h.get("inline") else 2 * max(abs(x - 8) + 0.2 for x, _ in h["posts"])
    W = math.ceil(W * P / 2) * 2 / P if h.get("inline") else W
    far = max(y for _, y in h["posts"])
    n = far - h["yp"] - back
    for i, (px_, py_) in enumerate(h["posts"]):
        x1 = px_ + (1 if px_ < 8 or h.get("inline") else -1) * 2 / P
        L._string(s, i, [((sx[i] - 8 + W / 2) * P, n * P - 1), ((x1 - 8 + W / 2) * P, (far - py_) * P)])
    return L.el(8 - W / 2, y_top, zs, 8 + W / 2, y_top + n, zs, both("strings_head", [0, 0, W, n]), name="strings", rot=(-h["tilt"], "x", (8, y_top, zs)))
