"""
半像素 2:1 吉他模型（用户定的美术方向）：
手持时模型 1 单位 ≈ 1 个玩家皮肤像素，所以一切按 0.5 单位的格子（每单位 2 个贴图像素）。
- 形状来自 outlines.py 的实测数据，取样到格子上；x 方向的格子错开 0.25，让中线 x=8 正好落在格子中间（琴颈等奇数宽度的部件居中）。
- 护板、拾音器罩、旋钮、logo 都是纯色像素块，不用渐变和平滑字体。
- 每个元素正面贴图都是 32×32、每单位 2 像素，和格子一一对应。
"""
import math

from PIL import Image

from . import guitar as G
from . import outlines as O
from . import raster as R
from . import pbr as PBR
from . import detail as DETAIL
from . import pixfont as PF

C = 0.5          # 格子边长（模型单位）
TPU = 2          # 每单位贴图像素
N = 32           # 贴图边长（16 单位）
GX = 0.25        # x 方向格子偏移：格子 [GX + k·C, GX + (k+1)·C)
U = O.MM_PER_UNIT
# 琴头用更细的格子（用户要求：每单位 4 像素，0.25 单位一格），琴头贴图 64×64（细分后 256×256），仍覆盖 16 单位
HC = 0.25
HTPU = 4
HN = 64
TUNER_PITCH_MM = 24      # 单排弦钮间距（实物约 24 mm）
TUNER_FIRST_MM = {"gilmoore_modern_t": 41.5}     # 用户照片：第一个弦柱离上弦枕约 41.5 mm（长"喉部"）


# ------------------------------------------------------------------ 格子工具
def cells_of(poly, c=C):
    """多边形（模型单位）→ 格子集合 (i, j)：格子 i 覆盖 x ∈ [GX + i·c, …)，j 覆盖 y ∈ [j·c, …)。"""
    shifted = [(x - GX, y) for x, y in poly]
    return R.rasterize(shifted, c)


def clean(cells):
    """只去掉真正的单格毛刺（四邻里最多 1 个邻居的格子）。不补缺口：缺口往往就是腰线、琴头的钩子这类特征。"""
    cur = set(cells)
    for _ in range(2):
        cur = {c for c in cur if sum(n in cur for n in neighbours4(c)) >= 2}
    return cur


# 粗格子上需要手工强调的特征（像素画的做法：缩小后把最有辨识度的地方夸张一点）
def head_accent(hname, cells):
    cur = set(cells)
    # 开书琴头顶端的凹口在这个分辨率下只会变成一个缺格，读起来像缺口，不再挖
    return cur


def cell_x0(i, c=C):
    return GX + i * c


def cell_y0(j, c=C):
    return j * c


def snap_cx(x):
    """把中心点吸到格子中心（x 方向格子中心是 0.5 的整数倍）。"""
    return round(x * 2) / 2


def snap_cy(y):
    return math.floor(y / C) * C + C / 2


def boxes_from_cells(cells, z0, z1, front, side, origin, back=None, c=C):
    ox, oy = origin
    out = []
    for i0, j0, i1, j1 in _merge_idx(cells):
        x0, x1 = cell_x0(i0, c), cell_x0(i1, c)
        y0, y1 = cell_y0(j0, c), cell_y0(j1, c)
        out.append(G.box(x0, y0, z0, x1, y1, z1, front, side, back, front_uv=G._uv(x0 - ox, oy - y1, x1 - ox, oy - y0)))
    return out


def _merge_idx(cells):
    rects = R.merge(cells, 1)   # 以格子下标为单位合并
    return [(int(a), int(b), int(c), int(d)) for a, b, c, d in rects]


# ------------------------------------------------------------------ 贴图
def canvas(rgb=None, n=N):
    return Image.new("RGBA", (n, n), (rgb + (255,)) if rgb else (0, 0, 0, 0))


def flat(rgb):
    return canvas(rgb)


def shade(rgb, k):
    return tuple(max(0, min(255, int(v * k))) for v in rgb)


def part(pixels, w, h, rgb):
    """小部件贴图：w×h 像素，pixels(i, j) 返回颜色或 None（用底色）。"""
    img = canvas()
    px = img.load()
    for j in range(h):
        for i in range(w):
            c = pixels(i, j) if pixels else None
            px[i, j] = (c or rgb) + (255,)
    return img


def neighbours4(c):
    i, j = c
    return ((i + 1, j), (i - 1, j), (i, j + 1), (i, j - 1))


def paint_front(cells, origin, color_at, pbr_at=None, cs=C, tpu=TPU, n=N):
    """按格子给正面贴图上色：color_at(cell) → rgb；pbr_at(cell) → (材质, 高度)，记进 img.info["pbr"]。
    cs/tpu/n：格子边长、每单位像素、贴图边长（琴头用 0.25 / 4 / 64）。"""
    img = canvas(n=n)
    px = img.load()
    cv = PBR.PbrCanvas((n, n)) if pbr_at else None
    ox, oy = origin
    for c in cells:
        u = round((cell_x0(c[0], cs) - ox) * tpu)
        v = round((oy - cell_y0(c[1], cs) - cs) * tpu)
        if 0 <= u < n and 0 <= v < n:
            px[u, v] = color_at(c) + (255,)
            if cv:
                cv.set(u, v, *pbr_at(c))
    if cv:
        img.info["pbr"] = cv
    return img


def give_pbr(img, material):
    """没有逐像素材质的贴图：整张一种材质，透明交界处倒角。"""
    if "pbr" not in img.info:
        img.info["pbr"] = PBR.flat_canvas(img, material)
    return img


# ------------------------------------------------------------------ 品牌琴头 logo（几个像素的小记号）
def paint_head(m, color, hcells, origin, neck_rgb, tuner_rows, inline):
    st = G.HEAD_STYLE.get(m["brand"]["en_us"].lower(), G.HEAD_STYLE["fendrix"])
    face = neck_rgb if st["face"] == "neck" else G._rgb(color["rgb"]) if st["face"] == "body" else st["face"]
    logo = st["logo"] or ((240, 238, 230) if G._lum(face) < 110 else (24, 22, 20))
    marks = {}
    xs = [c[0] for c in hcells]
    ys = [c[1] for c in hcells]
    j0, j1 = min(ys), max(ys)
    rows = j1 - j0 + 1

    def row_span(j):
        r = [c[0] for c in hcells if c[1] == j]
        return (min(r), max(r)) if r else None

    # 品牌名改在细节层上写可读小字（decorate_head），这里不再画几个像素的 logo 记号
    em = G.MODEL_EMBLEM.get(m["id"], st.get("emblem"))
    ej = j1 - 5
    ec = (min(xs) + max(xs) + 1) // 2
    if em in ("crown", "split_diamond"):
        pass                     # 照片描的镶嵌轮廓在细节层上画（decorate_head）
    elif em in ("eagle", "falcon", "shell", "forks", "flowerpot"):
        marks[(ec, ej)] = logo
    # 单排弦钮的弦柱：琴头面上靠低音侧边缘的一个亮点
    metal = shade(G.METAL[G.hardware(m)], 1.0) if G.hardware(m) != "black" else (70, 70, 74)   # 弦柱跟五金颜色
    if inline:
        for c in post_cells(hcells, tuner_rows):
            marks[c] = metal              # 弦柱靠琴头低音侧边缘（实物如此，也给品牌名留出宽度）

    def at(c):
        return marks.get(c, face)
    return paint_front(hcells, origin, at, cs=HC, tpu=HTPU, n=HN)


POST_COLS = {}      # build() 算好的"直线排列"弦柱列：{(id(hcells), j): a}


def post_cells(hcells, tuner_rows):
    """单排弦钮的弦柱：每个占 2×2 格（0.5 单位）。列号来自 build() 按直线算好的位置（没有就贴低音侧边缘）。"""
    out = set()
    for j in tuner_rows:
        a = POST_COLS.get((id(hcells), j))
        if a is None:
            r = [c[0] for c in hcells if c[1] == j]
            if not r:
                continue
            a = min(r)
        out |= {c for c in ((a, j), (a + 1, j), (a, j + 1), (a + 1, j + 1)) if c in hcells}
    return out


def straight_tuner_line(hcells, trows):
    """单排弦钮沿一条直线排：取第一个和最后一个弦钮所在行的低音侧边缘，线性插值。
    返回 {j: 边缘 x（模型单位）}，弦柱、弦钮都按这条直线放，不再跟着琴头边缘的台阶走。"""
    def edge(j):
        r = [c[0] for c in hcells if c[1] in (j, j + 1)]
        return cell_x0(min(r), HC) if r else None
    ends = [(j, edge(j)) for j in (trows[0], trows[-1])]
    if any(e is None for _, e in ends) or trows[-1] == trows[0]:
        return {j: edge(j) for j in trows}
    (ja, xa), (jb, xb) = ends
    return {j: xa + (xb - xa) * (j - ja) / (jb - ja) for j in trows}


FRET_RGB = (214, 212, 204)      # 镍银品丝


def fret_count(m):
    """目录里写的品数（"21 frets"）；没写的按 22。"""
    import re
    t = G._en(m, "fretboard") + " " + G._en(m, "neck")
    g = re.search(r"(\d\d)\s*frets?", t, re.I)
    return int(g.group(1)) if g else 22


def add_frets(img, frets, scale_u, board_len_u):
    """细节层（每单位 8 像素）上画品丝：第 n 品在 scale·(1 − 2^(−n/12)) 处，一像素宽的镍银横线，贯穿指板宽度；
    指板以外（超过指板长度）的不画。品丝在光影里是金属、略凸。"""
    ppu = TPU * DETAIL.F
    px = img.load()
    cv = img.info["pbr"]
    w = int(round(1.5 * ppu))
    rows = int(round(board_len_u * ppu))
    for n in range(1, frets + 1):
        v = int(round(scale_u * (1 - 2 ** (-n / 12)) * ppu))
        if v >= rows - 1:
            break
        for u in range(w):
            if px[u, v][3]:
                px[u, v] = FRET_RGB + (255,)
                cv.set(u, v, "chrome", 176)
    return img


def paint_fretboard(wood, scale_u, fb_end_y, nut_y, inlay, dot_hint=""):
    """指板正面：3 像素宽，品位标记 1 像素（12 品两个），块状/梯形标记占满 3 像素。"""
    base = G.WOOD[wood]
    dark_board = wood not in ("maple", "roasted_maple")
    if "white" in dot_hint or "pearl" in dot_hint:
        dark_board = True       # 目录写明白点时照写（如烤枫木配白点）
    elif "black" in dot_hint:
        dark_board = False
    dot = (236, 230, 210) if dark_board else (30, 26, 24)
    img = canvas()
    px = img.load()
    rows = round((nut_y - fb_end_y) * TPU)
    for v in range(rows):
        for u in range(3):
            px[u, v] = base + (255,)
    for u in range(3):
        px[u, 0] = G.CREAM + (255,)     # 上弦枕
    # 品记在细化之后按"两根品丝正中间"画在细节层上（add_inlays），粗格子层只画木色和上弦枕
    return img


def inlay_rgb(wood, dot_hint=""):
    dark_board = wood not in ("maple", "roasted_maple")
    if "white" in dot_hint or "pearl" in dot_hint:
        dark_board = True
    elif "black" in dot_hint:
        dark_board = False
    return (236, 230, 210) if dark_board else (30, 26, 24)


INLAY_FRETS = (3, 5, 7, 9, 12, 15, 17, 19, 21, 24)


def add_inlays(img, style, rgb, scale_u, board_len_u, frets):
    """品记：每个标记的中心正好在两根品丝的正中间（细节层，每单位 8 像素；指板宽 12 像素，中线在 6）。
    圆点 2×2（12 品两个）；方块/皇冠/驼峰块占指板宽 2/3、品格高 55%；梯形上窄下宽；鲨鱼鳍斜三角；鸟形小 V；藤蔓按圆点。"""
    ppu = TPU * DETAIL.F
    px = img.load()
    cv = img.info["pbr"]
    W = int(round(1.5 * ppu))
    rows = int(round(board_len_u * ppu))
    fret_v = lambda n: scale_u * (1 - 2 ** (-n / 12)) * ppu

    def put(x, y):
        if 0 <= x < W and 0 <= y < rows - 1 and px[x, y][3]:
            px[x, y] = tuple(rgb) + (255,)
            cv.set(x, y, "plastic", 150)

    for n in INLAY_FRETS:
        if n > frets:
            break
        a, b = fret_v(n - 1), fret_v(n)                       # 第 n 品格：第 n−1 根和第 n 根品丝之间
        if b >= rows - 1:
            break
        cy, gap = (a + b) / 2, b - a
        cx = W / 2
        if style in ("blocks", "crown", "trapezoid", "sharkfin"):
            h = max(2, int(round(gap * 0.55)))
            y0 = int(round(cy - h / 2))
            for k in range(h):
                if style == "trapezoid":
                    half = 2.5 + 1.5 * k / max(1, h - 1)          # 上窄下宽
                elif style == "sharkfin":
                    half = 4.0 * (k + 1) / h                       # 低音侧直边、斜边往高音侧
                    for x in range(int(cx - 4), int(cx - 4 + 2 * half)):
                        put(x, y0 + k)
                    continue
                else:
                    half = 4.0
                for x in range(int(round(cx - half)), int(round(cx + half))):
                    put(x, y0 + k)
        elif style == "birds":
            yb = int(round(cy))
            for dx, dy in ((-2, -1), (-1, 0), (0, 0), (1, 0), (2, -1), (0, 1)):
                put(int(cx) + dx, yb + dy)
        else:                                                  # 圆点（12、24 品两个）
            xs = (cx - 3, cx + 3) if n in (12, 24) else (cx,)
            for x0 in xs:
                for dx in (-1, 0):
                    for dy in (-1, 0):
                        put(int(round(x0)) + dx, int(round(cy)) + dy)
    return img


def _in_poly(x, y, poly):
    inside = False
    n = len(poly)
    for i in range(n):
        (x0, y0), (x1, y1) = poly[i], poly[(i + 1) % n]
        if (y0 > y) != (y1 > y) and x < x0 + (y - y0) * (x1 - x0) / (y1 - y0):
            inside = not inside
    return inside


def decorate_head(img, m, color, hcells, origin, tuner_rows, inline, neck_rgb):
    """细节层（细分后）上的琴头装饰：照片描的皇冠/分菱镶嵌 + 可读的品牌名。记录排版信息到 img.info["layout"]。"""
    st = G.HEAD_STYLE.get(m["brand"]["en_us"].lower(), G.HEAD_STYLE["fendrix"])
    face = neck_rgb if st["face"] == "neck" else G._rgb(color["rgb"]) if st["face"] == "body" else st["face"]
    lum = lambda c: 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]
    # 固定 logo 色只在和琴头面对比够强时用（琴头跟随琴身配色的品牌，浅色琴身配浅字会看不见）
    ink = st["logo"] if st["logo"] and abs(lum(st["logo"]) - lum(face)) >= 80 else PF.ink_for(face)
    k = DETAIL.F * HTPU * HC         # 每格的细节像素数（4）
    ox, oy = origin
    cellpx = {}
    pxcell = {}
    for c in hcells:
        u = round((cell_x0(c[0], HC) - ox) * HTPU) * DETAIL.F
        v = round((oy - cell_y0(c[1], HC) - HC) * HTPU) * DETAIL.F
        cellpx[(u // int(k), v // int(k))] = c
        pxcell[c] = (u, v)
    def inside(x, y):
        return (x // int(k), y // int(k)) in cellpx
    us = [a for a, _ in cellpx]
    vs = [b for _, b in cellpx]
    x0, x1 = min(us) * int(k), (max(us) + 1) * int(k)
    y0, y1 = min(vs) * int(k), (max(vs) + 1) * int(k)
    width, length = x1 - x0, y1 - y0
    cx = (x0 + x1) / 2
    post_px = set()
    if inline:
        hp = img.load()
        K = int(k)
        for j in tuner_rows:
            cells = [c for c in post_cells(hcells, [j])]
            if not cells:
                continue
            region = {(pxcell[c][0] + i, pxcell[c][1] + jj) for c in cells for i in range(K) for jj in range(K)}
            post_px |= region
            # 弦柱画成 2×2 格（8×8 像素）中间的圆点（外圈两像素还是琴头面色），一排 6 个也分得开
            xs_, ys_ = [p[0] for p in region], [p[1] for p in region]
            mx, my = (min(xs_) + max(xs_) + 1) / 2, (min(ys_) + max(ys_) + 1) / 2
            for (a, b) in region:
                if (a + 0.5 - mx) ** 2 + (b + 0.5 - my) ** 2 > 2.6 ** 2:
                    hp[a, b] = tuple(face) + (255,)
    cv = img.info["pbr"]
    px = img.load()
    # 镶嵌
    inlay_px, inlay_area = [], 0.0
    em = G.MODEL_EMBLEM.get(m["id"], st.get("emblem"))
    for poly_n in G.INLAY_SHAPES.get(em, []):
        poly = [(cx + xf * width, y1 - yf * length) for xf, yf in poly_n]
        inlay_area += abs(sum(poly[i][0] * poly[(i + 1) % len(poly)][1] - poly[(i + 1) % len(poly)][0] * poly[i][1]
                              for i in range(len(poly)))) / 2
        for y in range(int(min(p[1] for p in poly)), int(max(p[1] for p in poly)) + 1):
            for x in range(int(min(p[0] for p in poly)), int(max(p[0] for p in poly)) + 1):
                if inside(x, y) and _in_poly(x + 0.5, y + 0.5, poly):
                    px[x, y] = (236, 232, 214, 255)
                    cv.set(x, y, "plastic", 160)
                    inlay_pt = (x, y)
                    inlay_px.append(inlay_pt)
    # 品牌名：找第一个放得下的位置（横排从顶往下、居中；竖排在弦柱另一侧、从顶往下），放不下就截短
    name = m["brand"]["en_us"]
    style = "script" if name.lower() in G.SCRIPT_BRANDS else "block"
    text = name if style == "script" else name.upper()
    prefer_vertical = st["orient"] in ("along", "pixel") and inline
    taken = post_px | set(inlay_px)

    # 品牌名放在"空白区"的正中：单排琴头 = 弦柱另一侧那片琴头面的重心；3+3 = 中线上、离琴头顶约 1/4 处
    free = [(x, y) for y in range(y0, y1) for x in range(x0, x1) if inside(x, y)]
    if inline and post_px:
        # 弦柱连线（按行插值）右侧那片琴头面的重心
        cents = []
        for j in tuner_rows:
            reg = [p for c in post_cells(hcells, [j]) for p in [pxcell[c]]]
            if reg:
                cents.append((sum(p[0] for p in reg) / len(reg) + k, sum(p[1] for p in reg) / len(reg) + k))
        cents.sort(key=lambda p: p[1])
        def line_x_at(y):
            if len(cents) < 2:
                return max(p[0] for p in post_px)
            (xa, ya), (xb, yb) = cents[0], cents[-1]
            return xa + (xb - xa) * (y - ya) / ((yb - ya) or 1)
        side = [p for p in free if p[0] > line_x_at(p[1]) + 2 * k] or free
        target = (sum(p[0] for p in side) / len(side), sum(p[1] for p in side) / len(side))
    else:
        target = (cx, y0 + 0.24 * length)
    margin = 1                                         # 字离琴头边缘至少 1 像素

    def ok(a, b):
        return all(inside(a + i, b + j) for i in (-margin, 0, margin) for j in (-margin, 0, margin)) and (a, b) not in taken

    def try_place(text, vertical, gap):
        rel = PF.pixels(text, 1, style, gap)
        tw = PF.text_width(text, 1, style, gap)
        if tw > max(x1 - x0, y1 - y0):
            return None
        if vertical:
            cands = [(x, y) for y in range(y0 + tw - 1, y1) for x in range(x1 - 5, x0 - 1, -1)]
            pts = lambda x, y: [(x + dy, y - dx) for dx, dy in rel]
        else:
            cands = [(x, y) for y in range(y0, y1 - 4) for x in range(x0, x1 - tw + 1)]
            pts = lambda x, y: [(x + dx, y + dy) for dx, dy in rel]
        best, best_d = None, None
        for x, y in cands:
            ps = pts(x, y)
            mx = sum(a for a, _ in ps) / len(ps)
            my = sum(b for _, b in ps) / len(ps)
            d = (mx - target[0]) ** 2 + (my - target[1]) ** 2
            if best_d is not None and d >= best_d:
                continue
            if all(ok(a, b) for a, b in ps):
                best, best_d = ps, d
        return best

    # 放不下时依次退：字间距压到 0 → 换方向 → 才截短
    placed = None
    full = text
    while text and placed is None:
        for cand in ((text,) if style == "script" else (text, full[:1] + full[1:].lower() if len(text) == len(full) else text)):
            for vertical in (prefer_vertical, not prefer_vertical):
                for gap in (1, 0):
                    placed = try_place(cand, vertical, gap)
                    if placed:
                        text = cand
                        break
                if placed:
                    break
            if placed:
                break
        if placed is None:
            text = text[:-1]
    brand_px = placed or []
    for a, b in brand_px:
        px[a, b] = tuple(ink) + (255,)
        cv.set(a, b, "plastic", 150)
    img.info["layout"] = {"ink": tuple(ink), "face": tuple(face), "inside": inside, "post_px": post_px, "brand_px": brand_px, "inlay_px": inlay_px,
                          "inlay_area": inlay_area, "bbox": (x0, y0, x1, y1), "text": text}
    return img


# ------------------------------------------------------------------ 模型
def build(m, color):
    body_name = m["body"]
    meta = O.BODY_META[body_name]
    acoustic = meta["acoustic"]
    T = meta["thickness"]
    z0, z1 = 8 - T / 2, 8 + T / 2
    hw = G.METAL[G.hardware(m)]
    hw_mat = {"chrome": "chrome", "nickel": "chrome", "gold": "gold", "black": "black_metal"}.get(G.hardware(m), "chrome")
    finish = "matte" if any(k in G._en(m, "body").lower() for k in ("matte", "satin")) else "gloss"
    els, tex = [], {}

    # ---- 琴身：一块厚板，正面贴图里画好颜色、护板与边缘
    cmap = {}
    if body_name in O.CELL_MAPS:
        rows = O.CELL_MAPS[body_name]
        for r, line in enumerate(rows):
            for c_, ch in enumerate(line):
                if ch != ".":
                    cmap[(c_ + 5, len(rows) - 1 - r)] = ch
        bcells = set(cmap)
    else:
        poly = [G.mm(x, y) for x, y in O.body(body_name)]
        bcells = clean(cells_of(poly))
    ox = cell_x0(min(c[0] for c in bcells))
    origin = (ox, 16.0)
    base = G._rgb(color["rgb"])
    burst = any(k in color["id"] for k in ("burst", "sunburst", "fireglo"))
    second = G._rgb(color.get("second")) if burst else None
    natural = color["id"] in ("natural", "butterscotch", "mapleglo", "honey_burst")
    body_spec = G._en(m, "body").lower()
    wood_edge = "natural-wood" in body_spec     # 只在侧面露原木色（如 Modern-T Eco），正面不画包边
    binding = ("binding" in body_spec and not wood_edge) or body_name == "lp"
    xs = [c[0] for c in bcells]
    ys = [c[1] for c in bcells]
    cx, cy = (min(xs) + max(xs)) / 2, min(ys) + (max(ys) - min(ys)) * 0.42
    rx, ry = (max(xs) - min(xs)) / 2 + 0.5, (max(ys) - min(ys)) / 2 + 0.5

    guard_rgb = G._rgb(color.get("guard")) or G.GUARD_DEFAULT.get(body_name)
    gcells = set()
    if guard_rgb and body_name in G.GUARD_MM:
        gcells = clean(cells_of([G.mm(x, y) for x, y in G.GUARD_MM[body_name]])) & bcells
    light_guard = guard_rgb is not None and G._lum(guard_rgb) > 150
    tortoise = guard_rgb is not None and G._lum(guard_rgb) < 90 and guard_rgb[0] > 1.8 * guard_rgb[1]
    pcells = set()
    fcells = set()
    for line in G.FHOLES_MM.get(body_name, []):
        pts = [G.mm(x, y) for x, y in line]
        for (ax, ay), (bx, by_) in zip(pts, pts[1:]):
            n = int(max(abs(bx - ax), abs(by_ - ay)) / (C / 3)) + 1
            for t in range(n + 1):
                px_, py_ = ax + (bx - ax) * t / n, ay + (by_ - ay) * t / n
                fcells.add((int(math.floor((px_ - GX) / C)), int(math.floor(py_ / C))))
    fcells &= bcells
    for plate in G.PLATES_MM.get(body_name, []):
        pcells |= cells_of([G.mm(x, y) for x, y in plate]) & bcells

    # 木吉他：音孔与音孔花
    hole = set()
    rosette = set()
    if acoustic:
        # 音孔上沿正好碰到指板末端（20 品）：圆心 = 指板末端 − 半径
        fb_mm = meta["bridge_y_mm"] + meta["scale_mm"] * 2 ** (-20 / 12)
        hx, hy = G.mm(0, fb_mm - 50)
        for c in bcells:
            px_, py_ = cell_x0(c[0]) + C / 2, cell_y0(c[1]) + C / 2
            r = math.hypot(px_ - hx, py_ - hy) * U
            if r < 48:
                hole.add(c)
            elif r < 62:
                rosette.add(c)

    rim = {c for c in bcells if any(n not in bcells for n in neighbours4(c))}

    def map_at(c):
        ch = cmap[c]
        face = G._rgb(color.get("second")) or (240, 236, 226)
        if ch == "K":
            return guard_rgb or (25, 25, 27)
        if ch == "S":
            return (25, 25, 27)
        if c in rim:
            return base
        if any(n in rim for n in neighbours4(c)):
            return G._mix(face, base, 0.25)       # 内圈浅色台阶
        return face

    def body_at(c):
        if cmap:
            return map_at(c)
        edge = any(n not in bcells for n in neighbours4(c))
        if edge:
            return G.CREAM if binding else shade(base if not second else second, 0.85)
        if c in hole:
            return (24, 18, 14)
        if c in rosette:
            return (60, 40, 26) if (c[0] + c[1]) % 2 else G.CREAM
        if c in fcells:
            return (24, 18, 14)
        if c in pcells:
            pedge = any(n not in pcells for n in neighbours4(c))
            return shade(hw, 0.78) if pedge else hw
        if c in gcells:
            if tortoise and (c[0] * 3 + c[1] * 5) % 7 == 0:
                return shade(guard_rgb, 0.6)     # 玳瑁：零星的深色斑
            gedge = any(n not in gcells for n in neighbours4(c))
            return shade(guard_rgb, 0.82) if (gedge and light_guard) else guard_rgb
        col = base
        if second:
            r = math.hypot((c[0] - cx) / rx, (c[1] - cy) / ry)
            col = base if r < 0.68 else G._mix(base, second, 0.5) if r < 0.88 else second
        if natural and c[0] % 3 == 0:
            col = shade(col, 0.94)    # 木纹：每三列一条略暗
        return col

    def body_pbr(c):
        if cmap:
            ch = cmap[c]
            if ch in ("K", "S"):
                return ("plastic", 160 if ch == "K" else 150)
            return (finish, 96 if c in rim else 128)
        if c in fcells or c in hole:
            return ("wood", 40)
        if c in rosette:
            return ("wood", 110)
        if c in pcells:
            return (hw_mat, 150)
        if c in gcells:
            return ("tortoise" if tortoise else "plastic", 160)
        if c in rim:
            return ("plastic" if binding else finish, 96)
        wood_finish = "gloss_wood" if (natural or burst) and finish == "gloss" else finish
        if natural and c[0] % 3 == 0:
            return (wood_finish, 120)
        return (wood_finish, 128)

    tex["body"] = paint_front(bcells, origin, body_at, body_pbr)
    edge_rgb = G._rgb(color.get("second")) or shade(base, 0.82)
    if wood_edge:
        edge_rgb = (214, 176, 120)
    if cmap:
        edge_rgb = base
    # 侧面：包边只是靠正面的一像素，其余是琴身侧面的颜色
    band = G.CREAM if binding else edge_rgb
    if wood_edge:
        # 侧面只有靠正面的一半露原木（Modern-T Eco），靠背面的一半是琴身的哑光黑
        half = max(1, int(T * TPU / 2))
        tex["edge_u"] = part(lambda i, j: edge_rgb if i < half else None, 32, 32, base)
        tex["edge_v"] = part(lambda i, j: edge_rgb if j < half else None, 32, 32, base)
        for k, front_of in (("edge_u", lambda x, y: x), ("edge_v", lambda x, y: y)):
            cv = PBR.PbrCanvas((N, N))
            for y in range(N):
                for x in range(N):
                    cv.set(x, y, "wood" if front_of(x, y) < half else finish, 128)
            tex[k].info["pbr"] = cv
    else:
        tex["edge_u"] = part(lambda i, j: band if i == 0 else None, 32, 32, edge_rgb)
        tex["edge_v"] = part(lambda i, j: band if j == 0 else None, 32, 32, edge_rgb)
    # 背面：单色（日落色取外圈深色，其余取琴身色）
    back_rgb = G._rgb(color.get("second")) if cmap else (second if burst and second else base)
    # 背面：琴颈固定板、摇把盖板、穿弦孔
    bplate = {}
    pocket = O._top_center(body_name) if body_name in O._BODIES else None
    plates_y = []
    for entry in G.BACK_PLATES.get(body_name, []):
        kind, (x0_, y0_, x1_, y1_) = entry[0], entry[1]
        if len(entry) > 2 and entry[2] == "bridge":
            y0_, y1_ = meta["bridge_y_mm"] + y0_, meta["bridge_y_mm"] + y1_
        elif y0_ < 0 and pocket:
            y0_, y1_ = pocket - 62, pocket - 8
        plates_y.append((y0_, y1_))
        colr = {"hw": hw, "guard": guard_rgb or (236, 232, 214), "dark": (30, 30, 32), "dots": hw}[kind]
        rect = cells_of([G.mm(x0_, y0_), G.mm(x1_, y0_), G.mm(x1_, y1_), G.mm(x0_, y1_)]) & bcells
        for c in rect:
            bplate[c] = colr if kind != "dots" or c[0] % 2 == 1 else back_rgb
    if cmap:
        # 魔捷尼尔：背面和正面一样分层（外圈主题色、内圈浅色台阶、面板色），只是没有护板和控制条
        face_rgb = G._rgb(color.get("second")) or (240, 236, 226)
        back_at = lambda c: base if c in rim else (G._mix(face_rgb, base, 0.25) if any(n in rim for n in neighbours4(c)) else face_rgb)
    else:
        back_at = lambda c: back_rgb
    tex["body_back"] = paint_front(bcells, origin, lambda c: bplate.get(c, back_at(c)),
                                   lambda c: (hw_mat if bplate.get(c) == hw else "plastic", 150) if c in bplate and bplate[c] != back_rgb
                                   else (finish, 128))
    # 人体工学切削：落在切削区里的格子正面/背面各薄一格
    cut = G.CONTOURS.get(body_name, {})
    fcut, bcut = set(), set()
    if cut.get("ring"):
        fcut = bcut = set(rim)
    for poly_ in cut.get("front", []):
        fcut |= cells_of([G.mm(x, y) for x, y in poly_]) & bcells
    for poly_ in cut.get("back", []):
        bcut |= cells_of([G.mm(x, y) for x, y in poly_]) & bcells
    fcut -= gcells
    groups = {}
    for c in bcells:
        groups.setdefault((z0 + (C if c in bcut else 0), z1 - (C if c in fcut else 0)), set()).add(c)
    for (za, zb), cs in groups.items():
        for e in boxes_from_cells(cs, za, zb, "body", "edge_u", origin, back="body_back"):
            f = e["faces"]
            (u0, v0, u1, v1) = f["east"]["uv"]
            f["west"]["uv"] = [u1, v0, u0, v1]               # 西面 u 方向相反，翻过来让第 0 列朝正面
            f["up"]["texture"] = f["down"]["texture"] = "#edge_v"
            (u0, v0, u1, v1) = f["up"]["uv"]
            f["up"]["uv"] = [u0, v1, u1, v0]                 # 顶面 v 从背面开始，翻过来
            els.append(e)

    # ---- 五金（全部吸附到格子上）
    by = meta["bridge_y_mm"]
    gz = z1
    layout = G.pickup_layout(m) if not acoustic else ""
    offsets = {"SSS": [40, 99, 159], "SS": [45, 155], "HH": [42, 146], "HSS": [40, 99, 159], "HSH": [40, 99, 159],
               "HS": [42, 155], "SH": [45, 155]}.get(layout, [42, 150][:len(layout)])
    if meta.get("pickups_mm"):
        offsets = [y - by for y in meta["pickups_mm"]]
    hwname = G.hardware(m)
    all_single = layout and layout.count("S") == len(layout)
    s_cover = G.METAL["gold"] if hwname == "gold" else ((236, 232, 214) if hwname in ("chrome", "nickel") and all_single else (25, 25, 27))
    h_cover = G.METAL["gold"] if hwname == "gold" and "H" in layout and body_name not in ("t_type", "stage_t") else (25, 25, 27)
    tele = body_name in ("t_type", "stage_t")
    tele_metal = body_name == "t_type"     # Stage-T 的控制条和琴颈拾音器都是黑色的，已画在像素图里

    def pickup_tex(kind, cover):
        if kind == "H":
            pole = (90, 90, 94) if G._lum(cover) < 80 else shade(cover, 0.8)
            return part(lambda i, j: pole if i in (1, 3) else None, 5, 2, cover)
        end = shade(cover, 0.8)
        return part(lambda i, j: end if i in (0, 4) else None, 5, 1, cover)

    tex["pickup_S"] = pickup_tex("S", s_cover)
    if body_name == "offset_jg":      # Jaguar：单线圈两侧的金属爪
        tex["pickup_S"] = part(lambda i, j: hw if i in (0, 4) else None, 5, 1, s_cover)
    wide_s = body_name == "offset_jm"   # Jazzmaster：宽扁的单线圈，5×2
    if wide_s:
        tex["pickup_S"] = part(lambda i, j: shade(s_cover, 0.72) if (j == 0 and i in (1, 3)) else None, 5, 2, s_cover)
    tex["pickup_H"] = pickup_tex("H", h_cover)
    tex["metal"] = flat(hw)
    tex["metal_dark"] = flat(shade(hw, 0.7))

    def centered(wpx, hpx, ymm, z_lo, z_hi, front, side=None, name=None):
        w, h = wpx * C, hpx * C
        yc = snap_cy(ymm / U) if hpx % 2 else round(ymm / U * 2) / 2
        y0 = yc - h / 2
        return G.box(8 - w / 2, y0, z_lo, 8 + w / 2, y0 + h, z_hi, front, side or front, name=name)

    # 琴桥
    bridge = meta["bridge"]
    if bridge == "tele":
        if cmap:   # Stage-T：黑色琴桥板，下方一排黄铜弦鞍
            tex["tele_plate"] = part(lambda i, j: (200, 160, 80) if j == 3 and i in (0, 2, 4) else None, 5, 5, hw)
        else:
            tex["tele_plate"] = part(lambda i, j: shade(hw, 0.75) if j == 2 else None, 5, 5, hw)
        els.append(centered(5, 5, by + 10, z1, z1 + 0.25, "tele_plate", "metal", name="bridge_plate"))
    elif bridge == "tom":
        els.append(centered(5, 1, by, z1, z1 + 0.5, "metal", name="tom"))
        els.append(centered(5, 1, meta.get("stopbar_mm", by - 40), z1, z1 + 0.5, "metal", name="stopbar"))
    elif bridge == "offset":
        # 浮动琴桥（凸起一条）；摇把底板已画在琴身贴图上，再加一条尾部压弦杆
        els.append(centered(5, 1, by, z1, z1 + 0.5, "metal", name="bridge"))
        els.append(centered(5, 1, 70, z1, z1 + 0.25, "metal_dark", name="tailbar"))
    elif bridge in ("acoustic", "moustache"):
        tex["abridge"] = part(lambda i, j: G.CREAM if j == 0 and 1 <= i <= 5 else None, 7 if bridge == "moustache" else 5, 2,
                              (40, 26, 20))
        els.append(centered(7 if bridge == "moustache" else 5, 2, by - 8, z1, z1 + 0.25, "abridge", name="bridge"))
    else:
        tex["trem"] = part(lambda i, j: shade(hw, 0.72) if j == 0 else None, 5, 2, hw)
        els.append(centered(5, 2, by - 8, gz, gz + 0.25, "trem", "metal", name="trem"))

    # 拾音器
    if tele:
        tex["pickup_chrome"] = flat(G.METAL["gold"] if hwname == "gold" else G.METAL["chrome"])
    for idx, (kind, off) in enumerate(zip(layout, offsets)):
        if tele_metal and kind == "S" and idx == len(layout) - 1:
            els.append(centered(5, 1, by + off, gz, gz + 0.25, "pickup_chrome", name="neck_cover"))
            continue
        z_lo = z1 + 0.25 if (tele and idx == 0) else gz
        els.append(centered(5, 2 if (kind == "H" or wide_s) else 1, by + off, z_lo, z_lo + 0.25, "pickup_" + kind, name="pickup"))

    # 旋钮、开关、控制板（1 像素见方，凸起）
    knob_rgb = (190, 140, 60) if body_name in ("lp", "es_semi", "sg") and hwname != "gold" else (
        (196, 186, 150) if body_name in ("s_type", "superstrat") and hwname != "gold" else
        shade(hw, 0.72) if tele else hw)   # Strat 的旧白旋钮放在白护板上要深一点；Tele 的滚花旋钮比控制板暗
    tex["knob"] = flat(knob_rgb)
    tex["knob_side"] = flat(shade(knob_rgb, 0.7))
    if tele_metal:
        px0 = snap_cx(G.mm(80, 0)[0])
        ya, yb = snap_cy(58 / U) - C / 2, snap_cy(199 / U) + C / 2
        els.append(G.box(px0 - C / 2, ya, z1, px0 + C / 2, yb, z1 + 0.12, "metal", name="control_plate"))
    if cmap:
        tex["knob_red"] = flat((220, 30, 36))
    for k_i, (kx, ky) in enumerate(meta["knobs_mm"]):
        x, y = G.mm(kx, ky)
        x, y = snap_cx(x), snap_cy(y)
        kt = "knob_red" if (cmap and k_i == 0) else "knob"
        els.append(G.box(x - C / 2, y - C / 2, gz, x + C / 2, y + C / 2, gz + 0.5, kt, "knob_side", name="knob"))
    if meta["switch"] in ("toggle", "blade"):
        x, y = G.mm(*meta["switch_mm"])
        x, y = snap_cx(x), snap_cy(y)
        high = 0.75 if meta["switch"] == "toggle" else 0.35
        els.append(G.box(x - C / 2, y - C / 2, z1, x + C / 2, y + C / 2, z1 + high, "knob", "metal_dark", name="switch"))

    # ---- 琴颈 + 指板：3 像素宽，从指板末端到上弦枕
    scale_u = meta["scale_mm"] / U
    nut_y = round((by + meta["scale_mm"]) / U * 2) / 2
    fb_end_y = round((by + meta["scale_mm"] * 2 ** (-22 / 12)) / U * 2) / 2
    if acoustic:
        fb_end_y = round((by + meta["scale_mm"] * 2 ** (-20 / 12)) / U * 2) / 2
    if meta.get("fb_end_mm"):
        fb_end_y = round(meta["fb_end_mm"] / U * 2) / 2
    wood = G.fretboard_wood(m)
    neck_rgb = G.WOOD["maple"] if wood in ("maple", "rosewood") and body_name not in ("lp", "sg", "es_semi", "explorer",
                                                                                     "flying_v", "pr24", "ecl") else (
        G.WOOD["roasted_maple"] if wood == "roasted_maple" else (120, 62, 36))
    if acoustic:
        neck_rgb = (120, 62, 36)
    tex["neck"] = flat(neck_rgb)
    inlay_style = "dots" if cmap else G.inlays(m)
    tex["fretboard"] = paint_fretboard(wood, scale_u, fb_end_y, nut_y, inlay_style, G._en(m, "fretboard").lower())
    tex["fb_side"] = flat(G.WOOD[wood] if not binding else G.CREAM)
    els.append(G.box(8 - 0.75, fb_end_y, z1 - 0.5, 8 + 0.75, nut_y, z1, "neck", name="neck"))
    els.append(G.box(8 - 0.75, fb_end_y, z1, 8 + 0.75, nut_y, z1 + 0.25, "fretboard", "fb_side",
                     front_uv=G._uv(0, 0, 1.5, nut_y - fb_end_y), name="fretboard"))
    tex["fret"] = flat(FRET_RGB)
    for n in range(1, fret_count(m) + 1):
        fy = nut_y - scale_u * (1 - 2 ** (-n / 12))
        if fy <= fb_end_y + 0.04:
            break
        els.append(G.box(8 - 0.75, round(fy - 0.03125, 4), z1 + 0.25, 8 + 0.75, round(fy + 0.03125, 4), z1 + 0.3125,
                         "fret", name="fret"))

    # ---- 琴头
    hname = O.headstock_for(m)
    hpoly = [(8 + x / U, nut_y + y / U) for x, y in O.headstock(hname)]
    if hname in O.HEAD_CELLS:
        # 逐格采样的台阶琴头（0.5 单位一格）→ 每格拆成 2×2 个 0.25 格，形状不变
        jn = int(math.ceil(nut_y / C - 1e-6))
        half = {(c_ + 5, jn + k) for k, a, b in O.HEAD_CELLS[hname] for c_ in range(a, b + 1)}
        sub = round(C / HC)               # 粗格 i 的 x0 = GX + i·C = GX + (i·sub)·HC，正好对齐
        hcells = {(i * sub + di, j * sub + dj) for i, j in half for di in range(sub) for dj in range(sub)}
    else:
        hcells = head_accent(hname, clean(cells_of(hpoly, HC)))
        hcells = {c for c in hcells if cell_y0(c[1], HC) >= nut_y - 1e-6}
    hox = cell_x0(min(c[0] for c in hcells), HC)
    hoy = cell_y0(max(c[1] for c in hcells), HC) + HC
    horigin = (hox, hoy)
    inline = hname in G.INLINE_HEADS
    hj0 = min(c[1] for c in hcells)
    hj1 = max(c[1] for c in hcells)
    rows = hj1 - hj0 + 1
    # 弦钮（调音旋钮）：单排 6 个，按实物间距（约 24 mm）排；3+3 每侧 3 个。每个占 2 行（0.5 单位）
    if inline:
        pitch = TUNER_PITCH_MM / U / HC
        s0 = hj0 + 2
        if hname in TUNER_FIRST_MM:                # 照片实测的第一个弦柱高度（弦柱中心离上弦枕）
            s0 = hj0 + int(round((TUNER_FIRST_MM[hname] / U - 0.25) / HC))
        last_ok = hj1 - 2                        # 最上面一个也要整个在琴头里
        # 用整数格间距（≈2.7 格四舍五入会出现 3、3、2、3、3 这种不齐），放不下才缩到 2 格
        pitch = max(2, min(int(round(pitch)), (last_ok - s0) // 5))
        trows = [s0 + k_ * pitch for k_ in range(6)]
    else:
        trows = [hj0 + round(rows * f) - 1 for f in (0.3, 0.52, 0.74)]
    POST_COLS.clear()
    line_x = straight_tuner_line(hcells, trows) if inline else {}
    if line_x and all(v is not None for v in line_x.values()):
        # 弦柱列也按直线等步长（首尾两个按边缘往里一格，中间线性插值后取整），间距、斜度都整齐
        def col_at(ex):
            return int(math.floor((ex - GX) / HC + 0.5)) + 1
        a_first, a_last = col_at(line_x[trows[0]]), col_at(line_x[trows[-1]])
        for k_, j in enumerate(trows):
            a = int(round(a_first + (a_last - a_first) * k_ / max(1, len(trows) - 1)))
            rowc = {c[0] for c in hcells if c[1] in (j, j + 1)}
            while rowc and a not in rowc and a < max(rowc):
                a += 1                                         # 直线落在琴头外（边缘凹进去处）就往里挪
            POST_COLS[(id(hcells), j)] = a
    tex["head"] = paint_head(m, color, hcells, horigin, neck_rgb, trows, inline)
    tex["head_back"] = flat(neck_rgb)
    hz0, hz1 = z1 - 0.5, z1
    els += boxes_from_cells(hcells, hz0, hz1, "head", "head_back", horigin, back="head_back", c=HC)
    tex["tuner"] = flat(hw)
    for j in trows:
        r = [c[0] for c in hcells if c[1] in (j, j + 1)]
        if not r:
            continue
        sides = (-1,) if inline else (-1, 1)
        for s in sides:
            if s < 0 and inline and line_x.get(j) is not None:
                x0 = line_x[j] - 0.5                           # 弦钮也沿直线排列
            else:
                x0 = cell_x0(min(r), HC) - 0.5 if s < 0 else cell_x0(max(r) + 1, HC)
            y0 = cell_y0(j, HC)
            els.append(G.box(x0, y0, hz0 + 0.1, x0 + 0.5, y0 + 0.5, hz1 - 0.1, "tuner", name="tuner"))

    # 光影材质：逐像素画过的贴图已带 info["pbr"]，其余按用途整张指定
    cover_mat = lambda rgb: "gold" if rgb == G.METAL["gold"] else "plastic"
    side_mat = "wood" if wood_edge else ("plastic" if binding else finish)
    for k, mat in (("edge_u", side_mat), ("edge_v", side_mat), ("pickup_S", cover_mat(s_cover)), ("pickup_H", cover_mat(h_cover)),
                   ("metal", hw_mat), ("metal_dark", hw_mat), ("tele_plate", hw_mat), ("trem", hw_mat), ("tuner", hw_mat),
                   ("pickup_chrome", hw_mat if hwname != "gold" else "gold"), ("abridge", "wood"),
                   ("knob", "gold" if knob_rgb == hw and hw_mat == "gold" else "plastic"), ("knob_side", "plastic"),
                   ("knob_red", "plastic"), ("neck", "gloss_wood"), ("fb_side", "plastic" if binding else "wood"),
                   ("head", finish), ("head_back", "wood"), ("fret", "chrome")):
        if k in tex:
            give_pbr(tex[k], mat)
    fb = tex["fretboard"]
    if "pbr" not in fb.info:
        fpx = fb.load()
        base_c = fpx[1, fb.height - 1]
        cv = PBR.flat_canvas(fb, "wood")
        for y in range(fb.height):
            for x in range(fb.width):
                if fpx[x, y][3] and fpx[x, y] != base_c:
                    cv.set(x, y, "plastic", 160)      # 品位标记、上弦枕微凸
        fb.info["pbr"] = cv
    for k, img in tex.items():
        give_pbr(img, "plastic")
    # 质感细节：每格细分 4×4，按材质画淡淡的木纹/光泽/拉丝，并细化光影贴图
    tex = {k: DETAIL.refine(img) for k, img in tex.items()}
    tex["body_back"].info["plates_y_mm"] = plates_y
    tex["head"] = decorate_head(tex["head"], m, color, hcells, horigin, trows, inline, neck_rgb)
    add_inlays(tex["fretboard"], inlay_style, inlay_rgb(wood, G._en(m, "fretboard").lower()), scale_u, nut_y - fb_end_y, fret_count(m))
    add_frets(tex["fretboard"], fret_count(m), scale_u, nut_y - fb_end_y)
    # 弦钮之间留一道细缝（细节层顶上一行暗色），连续排列也数得清是 6 个
    tpx = tex["tuner"].load()
    for x in range(tex["tuner"].width):
        r, g, b, a = tpx[x, 0]
        tpx[x, 0] = (r * 45 // 100, g * 45 // 100, b * 45 // 100, a)

    # 琴弦与背带：单独的部件（gen_guitars 按"有弦/有背带"组合成 4 个物品模型）
    strings_els, strap_els = strings_and_strap(m, tex, by / U, nut_y, z0, z1, hz1, hcells, trows, inline)

    item_tex = {k: f"{G.MOD}:item/guitar/{m['id']}/{color['id']}/{k}" for k in tex}
    item_tex["particle"] = item_tex["body"]
    model = {"render_type": "minecraft:cutout", "textures": item_tex,
             "display": G.display(hoy), "elements": els, "_strings": strings_els, "_strap": strap_els}
    return model, tex


STRING_RGB = [(150, 146, 136), (158, 154, 144), (166, 162, 152), (196, 196, 190), (206, 206, 200), (214, 214, 208)]   # 低音弦缠绕、偏暗


def _line(px, cv, x0, y0, x1, y1, rgb, w, h):
    """细节层上画 1 像素宽的线（琴弦）。"""
    n = int(max(abs(x1 - x0), abs(y1 - y0))) + 1
    for k in range(n + 1):
        t = k / n
        x, y = int(round(x0 + (x1 - x0) * t)), int(round(y0 + (y1 - y0) * t))
        if 0 <= x < w and 0 <= y < h:
            px[x, y] = tuple(rgb) + (255,)
            cv.set(x, y, "chrome", 190)


def strings_and_strap(m, tex, bridge_y, nut_y, z0, z1, hz1, hcells, trows, inline):
    """琴弦：两片透明薄片（琴桥→上弦枕、上弦枕→各弦柱），弦画在贴图上（每单位 8 像素，1 像素宽）。
    背带：从琴尾背带钉经低音侧向外松松地兜一圈到上琴角背带钉，大部分在琴身背后，只有兜出来的那段露在外面；
    贴图是浅灰编织纹，面上 tintindex 0，游戏里按装上的背带颜色染色。"""
    ppu = TPU * DETAIL.F
    strings, strap = [], []
    # ---- 琴颈+琴身段
    hw_n, hw_b = 0.55, 0.74            # 上弦枕、琴桥处 6 弦的半宽（单位）
    W = 1.5
    img = Image.new("RGBA", (N * DETAIL.F, N * DETAIL.F), (0, 0, 0, 0))
    cv = PBR.PbrCanvas(img.size, "chrome", 128)
    px = img.load()
    L = nut_y - bridge_y
    sv = 16.0 / max(L, 16.0)           # 长于 16 单位时贴图纵向压一点（直线，压缩看不出来）
    for i in range(6):
        xb = (W / 2 - hw_b + i * 2 * hw_b / 5) * ppu
        xn = (W / 2 - hw_n + i * 2 * hw_n / 5) * ppu
        _line(px, cv, xb, L * sv * ppu - 1, xn, 0, STRING_RGB[i], img.width, img.height)
    img.info["pbr"] = cv
    tex["strings_neck"] = img
    zs = z1 + 0.45
    uv = G._uv(0, 0, W, min(L, 16.0))
    strings.append({"from": [8 - W / 2, round(bridge_y, 4), zs], "to": [8 + W / 2, nut_y, zs], "name": "strings",
                    "faces": {"south": {"texture": "#strings_neck", "uv": uv}, "north": {"texture": "#strings_neck", "uv": uv}}})
    # ---- 琴头段：上弦枕 → 各自的弦柱
    if hcells and trows:
        hx0 = cell_x0(min(c[0] for c in hcells), HC)
        hx1 = cell_x0(max(c[0] for c in hcells) + 1, HC)
        htop = cell_y0(max(c[1] for c in hcells) + 1, HC)
        posts = []
        if inline:
            for j in trows:
                a = POST_COLS.get((id(hcells), j))
                if a is None:
                    continue
                posts.append((cell_x0(a, HC) + 0.25, cell_y0(j, HC) + 0.25))
        else:
            left, right = [], []
            for j in trows:
                r = [c[0] for c in hcells if c[1] in (j, j + 1)]
                if r:
                    left.append((cell_x0(min(r), HC) + 0.5, cell_y0(j, HC) + 0.25))
                    right.append((cell_x0(max(r) + 1, HC) - 0.5, cell_y0(j, HC) + 0.25))
            posts = left + right[::-1]                     # 低音 E、A、D 在左（由近到远），G、B、高音 E 在右（由远到近）
        if len(posts) == 6:
            hw, hh = hx1 - hx0, htop - nut_y
            himg = Image.new("RGBA", (N * DETAIL.F, N * DETAIL.F), (0, 0, 0, 0))
            hcv = PBR.PbrCanvas(himg.size, "chrome", 128)
            hpx = himg.load()
            for i, (pxu, pyu) in enumerate(posts):
                xn = 8 - hw_n + i * 2 * hw_n / 5
                _line(hpx, hcv, (xn - hx0) * ppu, (htop - nut_y) * ppu - 1, (pxu - hx0) * ppu, (htop - pyu) * ppu,
                      STRING_RGB[i], himg.width, himg.height)
            himg.info["pbr"] = hcv
            tex["strings_head"] = himg
            zh = hz1 + 0.08
            huv = G._uv(0, 0, hw, hh)
            strings.append({"from": [round(hx0, 4), nut_y, zh], "to": [round(hx1, 4), round(htop, 4), zh], "name": "strings",
                            "faces": {"south": {"texture": "#strings_head", "uv": huv}, "north": {"texture": "#strings_head", "uv": huv}}})
    # ---- 背带
    pins = O.BODY_META.get(m["body"], {}).get("strap_pins_mm")
    if pins:
        (tx, ty), (hx, hy) = G.mm(*pins[0]), G.mm(*pins[1])
        # 弧线中段（t=0.5）正好兜到琴身低音侧最外缘再往外 1.2 单位：x(0.5) = (tx + 2cx + hx)/4
        body_min = 8 + min(p[0] for p in O.body(m["body"])) / U
        cx, cy = 2 * (body_min - 1.2) - (tx + hx) / 2, (ty + hy) / 2 - 2.0
        pts = []
        for k in range(121):
            t = k / 120
            pts.append(((1 - t) ** 2 * tx + 2 * (1 - t) * t * cx + t * t * hx, (1 - t) ** 2 * ty + 2 * (1 - t) * t * cy + t * t * hy))
        cells = set()
        half = 0.45                                             # 带宽约 0.9 单位（≈ 32 mm，在这个比例下看着像背带）
        for x, y in pts:
            for i in range(int((x - half - GX) / HC) - 1, int((x + half - GX) / HC) + 2):
                for j in range(int((y - half) / HC) - 1, int((y + half) / HC) + 2):
                    if (cell_x0(i, HC) + HC / 2 - x) ** 2 + (cell_y0(j, HC) + HC / 2 - y) ** 2 <= half ** 2:
                        cells.add((i, j))
        simg = Image.new("RGBA", (N, N), (0, 0, 0, 0))
        scv = PBR.PbrCanvas((N, N), "cloth", 120)
        spx = simg.load()
        for y in range(N):
            for x in range(N):
                spx[x, y] = (232, 232, 232, 255) if (x + y) % 2 else (214, 214, 214, 255)    # 编织纹（浅灰，染色后保留明暗）
        simg.info["pbr"] = scv
        tex["strap"] = DETAIL.refine(simg)
        tex["strap_end"] = DETAIL.refine(give_pbr(flat((70, 46, 30)), "matte"))
        zb0, zb1 = z0 - 0.3, z0 - 0.05
        for i0, j0, i1, j1 in _merge_idx(cells):
            x0_, x1_ = cell_x0(i0, HC), cell_x0(i1, HC)
            y0_, y1_ = cell_y0(j0, HC), cell_y0(j1, HC)
            e = G.box(x0_, y0_, zb0, x1_, y1_, zb1, "strap", name="strap")
            for f in e["faces"].values():
                f["tintindex"] = 0
            strap.append(e)
        for x, y in ((tx, ty), (hx, hy)):                       # 两头的皮革端片（扣在背带钉上，不染色）
            strap.append(G.box(round(x - 0.25, 4), round(y - 0.25, 4), z0 - 0.35, round(x + 0.25, 4), round(y + 0.25, 4), z0,
                               "strap_end", name="strap_end"))
    return strings, strap
