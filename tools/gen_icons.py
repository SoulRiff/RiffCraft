#!/usr/bin/env python3
"""
物品栏图标：32×32 平面小图，逐像素构造（不是把模型截图缩小：缩小会把旋钮、弦钮平均成一团灰）。
吉他：轮廓取自每把琴自己的 3D 模型、配色取自 catalog/guitars.json，按真实比例斜 45° 放；拾音器、琴桥、旋钮、弦钮一格一格摆。
设备：统一的 2:1 等距盒子（和原版方块图标同一个角度），面板、网面、旋钮按像素画。
光都从左上来，亮部偏暖、暗部偏冷，外面一圈由本身颜色压暗的描边。
吉他两张：<物品> 是没上弦（露出指板，弦枕边翘起一截断弦），<物品>_strung 是上了弦（从弦枕到琴桥一道银弦）。
输出 textures/item/icon/<物品>.png 和 models/icon/<物品>.json；游戏里只有界面用它（ItemIcons），手里和世界里仍是 3D 模型。
吉他模型改了轮廓要重跑：python3 tools/gen_icons.py [资源根目录（含 assets/）] [输出根目录]
"""
import glob
import json
import math
import os
import sys

from PIL import Image, ImageFilter

import gen_straps

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources"))
NS = os.path.join("assets", "riffcraft")
K = 16                 # 模型正面图：每单位 16 像素
SIZE = 32


class Assets:
    """按顺序在几个资源根目录里找文件（测试还没合并的模型时，前面的盖住后面的）。"""

    def __init__(self, *roots):
        self.roots = roots
        self.cache = {}

    def find(self, rel):
        for r in self.roots:
            p = os.path.join(r, NS, rel)
            if os.path.exists(p):
                return p
        return None

    def texture(self, ref):
        if ref not in self.cache:
            p = self.find("textures/" + ref.split(":")[-1] + ".png") if ref.startswith("riffcraft:") else None
            self.cache[ref] = Image.open(p).convert("RGBA") if p else Image.new("RGBA", (16, 16), (120, 120, 120, 255))
        return self.cache[ref]


def front(model, assets, x0=-2, x1=18, y1=33):
    """模型正面（+Z）的正投影，不带光照。斜放的小零件按没转的画：图标上只有几个像素。"""
    img = Image.new("RGBA", ((x1 - x0) * K, y1 * K), (0, 0, 0, 0))
    faces = []
    for e in model["elements"]:
        f = e["faces"].get("south")
        if f:
            faces.append((e["to"][2], e, f))
    for _, e, f in sorted(faces, key=lambda t: t[0]):
        ref = f["texture"]
        while ref.startswith("#"):
            ref = model["textures"][ref[1:]]
        tex = assets.texture(ref)
        u0, v0, u1, v1 = f.get("uv", (e["from"][0], 16 - e["to"][1], e["to"][0], 16 - e["from"][1]))
        w, h = max(1, round((e["to"][0] - e["from"][0]) * K)), max(1, round((e["to"][1] - e["from"][1]) * K))
        sx, sy = tex.width / 16, tex.height / 16
        part = tex.transform((w, h), Image.AFFINE,
                             ((u1 - u0) * sx / w, 0, u0 * sx, 0, (v1 - v0) * sy / h, v0 * sy), Image.NEAREST)
        img.alpha_composite(part, (max(0, round((e["from"][0] - x0) * K)), max(0, round((y1 - e["to"][1]) * K))))
    return img


def width_at(img, row):
    box = img.crop((0, row, img.width, row + 1)).getbbox()
    return (box[0], box[2]) if box else (0, 0)


def landmarks(img):
    """从轮廓找：琴身顶（最高的琴角）和琴头底（琴颈变宽处），像素行。"""
    top, bottom = img.getbbox()[1], img.getbbox()[3]
    widths = [width_at(img, y)[1] - width_at(img, y)[0] for y in range(img.height)]
    mid = [w for w in widths[top + (bottom - top) // 4: top + (bottom - top) // 2] if w]
    neck = sorted(mid)[len(mid) // 2]
    centre = top + (bottom - top) // 3
    body = next(y for y in range(centre, bottom) if widths[y] > neck * 1.45)
    head = next((y for y in range(centre, top, -1) if widths[y] > neck * 1.25), top + K * 4)
    return top, head, body, bottom


def lum(c):
    return c[0] * .3 + c[1] * .59 + c[2] * .11


def tone(c, k):
    """色阶：k<0 变暗并偏冷紫，k>0 变亮并偏暖。每级约 18%。"""
    t = (30, 18, 58) if k < 0 else (255, 244, 208)
    a = min(.92, abs(k) * .2)
    return tuple(round(x * (1 - a) + y * a) for x, y in zip(c[:3], t))

class Px:
    """像素画布：坐标可以略微出界，出图时按画面范围居中。"""

    def __init__(self):
        self.p = {}

    def set(self, x, y, c):
        if c:
            self.p[x, y] = tuple(c[:3])

    def outline(self):
        """外圈一像素描边：取相邻像素的平均色压暗。"""
        o = {}
        for x0, y0 in self.p:
            for q in ((x0 + 1, y0), (x0 - 1, y0), (x0, y0 + 1), (x0, y0 - 1)):
                if q in self.p or q in o:
                    continue
                x, y = q
                n = [self.p[r] for r in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)) if r in self.p]
                o[q] = tuple(round(sum(c[i] for c in n) / len(n) * .2 + t) for i, t in enumerate((14, 9, 22)))
        self.p.update(o)

    def image(self, ref=None):
        """ref：按这些像素的范围居中（默认按全部像素）。"""
        im = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
        xs, ys = [q[0] for q in ref or self.p], [q[1] for q in ref or self.p]
        dx, dy = (SIZE - 1 - min(xs) - max(xs)) // 2, (SIZE - 1 - min(ys) - max(ys)) // 2
        for (x, y), c in self.p.items():
            if 0 <= x + dx < SIZE and 0 <= y + dy < SIZE:
                im.putpixel((x + dx, y + dy), c + (255,))
        return im


# ---------- 吉他 ----------
CH, GO, BK, NI = (206, 214, 226), (236, 186, 78), (36, 34, 42), (208, 208, 204)
CRM, BRS = (240, 226, 188), (206, 158, 74)
RW, EB, MP = (98, 58, 42), (58, 48, 54), (222, 172, 100)
#  pu 拾音器 (种类 + 离琴角的比例)：S 单线圈 W 宽单线圈 H 双线圈 O 音孔；br 琴桥；tp 尾件；kn 旋钮 (离中线单位, 比例)
#  hw 五金；pc 拾音器颜色；fb 指板；hs 琴头 (None = 和琴身同色)；side 弦钮在一边还是两边
MODELS = {
    "stratoblaster": dict(pu="S.38 S.50 S.62", br=.76, kn=[(3.2, .72), (4.2, .84)], hw=CH, pc=CRM, fb=RW, hs=MP, side=1, trem=1),
    "telecastor": dict(pu="S.32 S.64", br=.72, kn=[(3.8, .66), (3.8, .80)], hw=CH, pc=CH, fb=MP, hs=MP, side=1),
    "modern_t_eco": dict(pu="S.32 H.58", br=.70, kn=[(3.8, .62), (3.8, .76)], hw=GO, pc=GO, fb=MP, hs=BK, side=1),
    "jazzmeister": dict(pu="W.36 W.54", br=.66, tp=.82, kn=[(3.4, .62), (4.2, .74)], hw=CH, pc=CRM, fb=RW, hs=MP, side=1),
    "jagwire": dict(pu="S.36 S.54", br=.65, tp=.82, kn=[(3.6, .64), (4.2, .76)], hw=CH, pc=CRM, fb=RW, hs=MP, side=1, ctl=1),
    "pacifico": dict(pu="S.36 S.48 H.60", br=.74, kn=[(3.4, .70), (4.2, .82)], hw=CH, pc=BK, fb=RW, hs=MP, side=1, trem=1),
    "rx": dict(pu="H.36 S.48 H.60", br=.74, kn=[(3.8, .74), (3.6, .88)], hw=BK, pc=BK, fb=RW, hs=None, side=1, trem=1),
    "jemm": dict(pu="H.36 S.48 H.60", br=.74, kn=[(3.8, .74), (3.6, .88)], hw=CH, pc=BK, fb=RW, hs=None, side=1, trem=1, grip=1),
    "soloest": dict(pu="H.34 H.58", br=.72, kn=[(3.8, .72), (3.6, .86)], hw=BK, pc=BK, fb=EB, hs=None, side=1, trem=1),
    "custom24": dict(pu="H.32 H.56", br=.70, kn=[(3.8, .70), (3.4, .84)], hw=NI, pc=BK, fb=RW, hs=(62, 40, 32), side=2, trem=1),
    "lespole_std": dict(pu="H.26 H.50", br=.64, tp=.76, kn=[(4, .70), (4.4, .84)], hw=NI, pc=NI, fb=RW, hs=BK, side=2, bind=1),
    "lespole_custom": dict(pu="H.26 H.50", br=.64, tp=.76, kn=[(4, .70), (4.4, .84)], hw=GO, pc=GO, fb=EB, hs=BK, side=2, bind=1),
    "eclipse": dict(pu="H.26 H.50", br=.64, tp=.76, kn=[(4, .70), (4.4, .84)], hw=CH, pc=BK, fb=EB, hs=BK, side=2),
    "sj": dict(pu="H.26 H.48", br=.62, tp=.76, kn=[(3.6, .72), (4, .86)], hw=CH, pc=CH, fb=RW, hs=BK, side=2),
    "es353": dict(pu="H.28 H.50", br=.63, tp=.76, kn=[(4.4, .72), (4, .86)], hw=NI, pc=NI, fb=RW, hs=BK, side=2, bind=1, f=1),
    "whitefalkon": dict(pu="H.28 H.52", br=.66, tp=.84, kn=[(4.4, .70), (4.6, .84)], hw=GO, pc=GO, fb=EB, hs=None, side=2, bind=1, f=1),
    "rick33": dict(pu="S.34 S.58", br=.68, tp=.84, kn=[(3.8, .72), (4, .86)], hw=CH, pc=CH, fb=RW, hs=None, side=2),
    "flyingvee": dict(pu="H.24 H.42", br=.54, kn=[(2.8, .62), (3.8, .74)], hw=CH, pc=BK, fb=RW, hs=BK, side=2),
    "exploder": dict(pu="H.34 H.52", br=.63, tp=.72, kn=[(2.6, .72), (1.2, .84)], hw=CH, pc=BK, fb=RW, hs=BK, side=1),
    "stage_t": dict(pu="S.34 S.58", br=.70, kn=[(3.8, .62), (3.8, .76)], hw=BRS, pc=BK, fb=RW, hs=None, side=1),
    "md28": dict(pu="O.30", br=.62, kn=[], hw=NI, pc=BK, fb=EB, hs=BK, side=2, bind=1),
    "gj200": dict(pu="O.32", br=.62, kn=[], hw=GO, pc=BK, fb=RW, hs=BK, side=2, bind=1),
    "t814ce": dict(pu="O.32", br=.64, kn=[], hw=GO, pc=BK, fb=EB, hs=(62, 40, 32), side=2, bind=1),
}


def lift(c):
    """纯黑的漆在 32 像素里看不出明暗：最暗也抬到能分出两三级。"""
    m = max(c)
    return tuple(c) if m >= 44 else tuple(round(v * .5 + t) for v, t in zip(c, (30, 28, 36)))


def catalog():
    """guitar id → (琴型参数, 漆色由外到内, 护板色)。"""
    with open(os.path.join(HERE, "catalog", "guitars.json"), encoding="utf-8") as f:
        data = json.load(f)
    out = {}
    for m in data:
        for c in m["colors"]:
            base, second, guard = lift(c["rgb"]), c.get("second"), c.get("guard")
            if m["id"] == "stage_t":                         # 像素描边：外圈主色，里面第二色
                paint = [base, tuple(second)]
            elif second and any(k in c["id"] for k in ("burst", "fireglo")) or m["id"] == "custom24":
                sec = lift(second)
                paint = [sec, tuple(round(a * .5 + b * .5) for a, b in zip(sec, base)), base]
            else:
                paint = [base]
            out[f"guitar_{m['id']}_{c['id']}"] = (m["id"], paint, lift(guard) if guard else None)
    return out


# 断弦：从弦枕左上边起，往左翘起再垂下、末端回钩（相对弦枕的格子）。不能收成圈，收成圈像钥匙扣
LOOSE = [(-1, -2), (-2, -3), (-3, -4), (-4, -4), (-5, -4), (-6, -3), (-7, -2), (-7, -1), (-8, 0), (-9, 0), (-10, -1)]
SILVER = (232, 238, 248)


def mix(a, b, k):
    return tuple(round(x * (1 - k) + y * k) for x, y in zip(a, b))


def guitar(name, assets, spec, strung=False, fit=1.0):
    model, pt, gd = spec
    sp = MODELS[model]
    if ("front", name) not in assets.cache:                  # 两种状态共用同一张正面图
        with open(assets.find(f"models/item/{name}.json"), encoding="utf-8") as f:
            assets.cache["front", name] = front(json.load(f), assets)
    col = assets.cache["front", name]
    a = col.getchannel('A').point(lambda v: 255 if v > 60 else 0)
    top, head, body, bottom = landmarks(col); l, r = width_at(col, (head + body) // 2); cx = (l + r) / 2
    small = col.convert('RGB').resize((col.width // 4, col.height // 4), Image.BOX).filter(ImageFilter.MedianFilter(7))
    am = a.filter(ImageFilter.GaussianBlur(7)); ap = am.load(); sm = small.load()
    # q：每个模型单位沿斜线走几格。真实比例，不放大琴身
    L = bottom - top; wide = a.crop((0, body, col.width, bottom)).getbbox(); W = wide[2] - wide[0]
    q = 29.0 / (L + W * .55) * fit
    P = Px(); OX, OY = 8, 23                                   # 轴线过整数格；最后统一居中
    y0 = body + (bottom - body) * .6
    def inv(x, y): dx, dy = x - OX, y - OY; return cx + (dx + dy) / 2 / q, y0 - (dx - dy) / 2 / q
    def fwd(mx, my): u = (y0 - my) * q; v = (mx - cx) * q; return OX + u + v, OY - u + v
    R = range(-14, 48); rot = {}
    for x in R:
        for y in R:
            mx, my = inv(x, y)
            if body <= my < bottom and 0 <= mx < col.width and ap[int(mx), int(my)] > 128: rot[x, y] = sm[min(small.width - 1, int(mx / 4)), min(small.height - 1, int(my / 4))]
    PX = {}
    def put(x, y, c): PX[int(x), int(y)] = tuple(c[:3])
    # 侧板：右下方露出一格厚度
    base = sorted(rot.values(), key=sum)[len(rot) // 2]
    for (x, y) in rot:
        for d in ((0, 1), (1, 1), (1, 0)):
            if (x + d[0], y + d[1]) not in rot: put(x + d[0], y + d[1], tone(rot[x, y], -2.6))
    # 面板：按离边缘的距离分级上色
    def edge(x, y, dx, dy):
        for n in range(1, 4):
            if (x + dx * n, y + dy * n) not in rot: return n
        return 4
    for (x, y), c in list(rot.items()):
        if True:
            n = min(edge(x, y, *d) for d in ((-1, 0), (0, -1), (1, 0), (0, 1)))
            dist = lambda u: sum((p - w) ** 2 for p, w in zip(c, u))
            if gd and dist(gd) < min(dist(w) for w in pt) and n > 1: rot[x, y] = gd; continue
            rot[x, y] = pt[min(n, len(pt)) - 1]
    for (x, y), c in list(rot.items()):
        if gd and c == gd and (rot.get((x + 1, y)) not in (gd, None) or rot.get((x, y + 1)) not in (gd, None)): rot[x, y] = tone(gd, -1.5)
    for (x, y), c in rot.items():
        li, sh = min(edge(x, y, -1, 0), edge(x, y, 0, -1)), min(edge(x, y, 1, 0), edge(x, y, 0, 1))
        k = 0
        if li == 1: k = 2.0
        elif sh == 1: k = -1.3
        elif li == 2: k = .6
        elif sh == 2: k = -.6
        if sp.get('bind') and (li == 1 or sh == 1): c, k = (222, 200, 152), (.5 if li == 1 else -1.7)
        put(x, y, tone(c, k))
    B = bottom - body
    def at(t, off=0): mx = cx + off * K; return tuple(round(v) for v in fwd(mx, body + B * t))
    def bar(t, half, c, c2=None):
        """横跨琴弦的一条（沿右下方向的规整斜线）；c2 = 靠左上一侧的第二排。"""
        u = round((y0 - (body + B * t)) * q)
        for v in range(-half, half + 1):
            put(OX + u + v, OY - u + v, tone(c, .8 if v == -half else -.8 if v == half else 0))
            if v < half: put(OX + u + v + 1, OY - u + v, tone(c2 or c, -.4))
    # 高光：漆面上一小簇，边缘清楚
    gx, gy = at(.80, -3.4)
    if model not in ('flyingvee', 'exploder'):
        for i, k in ((0, 2.6), (1, 3.4), (2, 2.6)):
            if (gx + i, gy - i) in rot: put(gx + i, gy - i, tone(PX[gx + i, gy - i], k))
    # 琴颈：左上亮边、中间指板（品位点）、右下暗边，三条规整斜线
    first = sp['pu'].split()[0]; tn = float(first[1:])
    u0 = round((y0 - (body + B * tn)) * q) + (3 if first[0] == 'O' else 2); u1 = round((y0 - head) * q)
    fb = sp['fb']
    for i, u in enumerate(range(u0, u1 + 1)):
        put(OX + u, OY - u, tone(fb, 0)); put(OX + u + 1, OY - u, tone(fb, -1.1)); put(OX + u, OY - u - 1, tone(fb, 1.5))
        put(OX + u + 1, OY - u + 1, tone(MP if fb != EB else RW, -1.9)) if u > round((y0 - body) * q) + 1 else None
        if i % 3 == 1: put(OX + u, OY - u, (244, 236, 214) if fb != MP else (70, 50, 40))
    put(OX + u1, OY - u1, (244, 238, 220)); put(OX + u1 + 1, OY - u1, (214, 206, 188)); put(OX + u1, OY - u1 - 1, (255, 250, 236))    # 琴枕
    # 拾音器、琴桥、尾件
    for w in sp['pu'].split():
        k, t = w[0], float(w[1:])
        if k == 'O':
            x, y = at(t)
            for i in range(-2, 3):
                for j in range(-2, 3):
                    d = i * i + j * j
                    if d <= 5: put(x + i, y + j, (26, 16, 18) if d <= 2 else tone(CRM, .4 if i + j < 0 else -.8))
        elif k == 'S': bar(t, 1, sp['pc'] if sp['pc'] != CRM else (104, 96, 104), (150, 142, 146) if sp['pc'] == CRM else None)
        elif k == 'W': bar(t, 2, sp['pc'], tone(sp['pc'], -1))
        else:
            u = round((y0 - (body + B * t)) * q); pc = sp['pc']
            for v in range(-1, 2):
                put(OX + u + v, OY - u + v, tone(pc, 1.4 if v < 0 else 0)); put(OX + u + v + 1, OY - u + v, tone(pc, .2 if v < 0 else -1)) if v < 1 else None
                put(OX + u + v + 1, OY - u + v - 1, tone(pc, .9 if v < 0 else -.4))
                put(OX + u + v, OY - u + v + 1, tone(base, -2.6))        # 下沿投影
    wood = first[0] == 'O'
    bar(sp['br'], 2, (58, 34, 28) if wood else sp['hw'], None if wood else tone(sp['hw'], -1.4))
    if sp.get('tp'): bar(sp['tp'], 1, sp['hw'])
    if sp.get('trem'):
        x, y = at(sp['br'], 1.8)
        for i in range(3): put(x + i, y - (i + 1) // 2 + 1, tone(sp['hw'], 1 - i * .5))
    if sp.get('f'):
        x, y = at(.62, -4.2)
        for i in range(3): put(x + i, y - i, (28, 14, 20))
    if sp.get('grip'):                                       # 琴身上的提手洞
        x, y = at(.42, -4)
        for i in range(3): put(x + i, y - i, (24, 16, 30))
    if sp.get('ctl'):                                        # 上角的镀铬开关板
        x, y = at(.26, -3.6)
        for i in range(3): put(x + i, y - i, tone(CH, .6 - i * .6))
    for off, t in sp['kn']:
        x, y = at(t, off)
        if (x, y) in rot: put(x, y, tone(sp['hw'], 1.8)); put(x + 1, y, tone(sp['hw'], -1)); put(x, y + 1, tone(sp['hw'], -1.8)); put(x + 1, y + 1, tone(base, -3))
    if strung:
        # 弦：一道亮线拉到琴桥。斜排的单格只有角相碰，看着像虚线，所以左上再补一格半透明的
        pale = lum(base) > 185 and first[0] != 'O'           # 浅色漆面上银弦看不见：漆面上改深灰，拾音器上仍是亮的
        for u in range(round((y0 - (body + B * sp['br'])) * q), u1):
            p, e = (OX + u, OY - u), (OX + u, OY - u - 1); old, side = PX.get(p, base), PX.get(e, base)
            if u >= u0:
                put(*p, SILVER)
                if fb == MP: put(*e, mix(side, (150, 108, 62), .5)); put(p[0] + 1, p[1], tone(fb, -2.8))     # 枫木指板颜色浅：两边压深
                else: put(*e, mix(side, SILVER, .5))
            elif lum(old) < 40 and first[0] == 'O': put(*p, (176, 172, 176)); put(*e, mix(side, (176, 172, 176), .45))     # 音孔里暗一级
            elif pale and lum(old) >= 200: put(*p, (122, 118, 138))
            else: put(*p, (255, 252, 236) if pale else SILVER); put(*e, side if pale else mix(side, SILVER, .4))
    # 琴头：用这把琴自己的轮廓；弦钮一格一颗
    hm = a.crop((0, top, col.width, head))
    for f in (ImageFilter.MinFilter, ImageFilter.MaxFilter):
        for _ in range(2): hm = hm.filter(f(9))
    hm = hm.filter(ImageFilter.GaussianBlur(5)); hp = hm.load(); H = {}
    fc = sp['hs'] or pt[-1 if model != 'stage_t' else 0]
    for x in R:
        for y in R:
            mx, my = inv(x, y); mx = cx + (mx - cx) / 1.12
            if top <= my < head - 4 and 0 <= mx < col.width and hp[int(mx), int(my - top)] > 118: H[x, y] = 1
    for x, y in H:
        k = 1.7 if (x - 1, y) not in H or (x, y - 1) not in H else -1.4 if (x + 1, y) not in H or (x, y + 1) not in H else 0
        put(x, y, tone(fc, k))
    for x, y in list(H):
        if (x + 1, y) not in H and (x + 1, y) not in PX: put(x + 1, y, tone(fc, -3))
    us = range(u1 + 2, 40, 2)
    for u in us:
        line = [v for v in range(-6, 7) if (OX + u + v, OY - u + v) in H]
        if not line: continue
        put(OX + u + line[0] - 1, OY - u + line[0] - 1, tone(sp['hw'], 1.6))
        if sp['side'] == 2: put(OX + u + line[-1] + 1, OY - u + line[-1] + 1, tone(sp['hw'], .2))
        if len(line) > 2: put(OX + u + line[len(line) // 2], OY - u + line[len(line) // 2], tone(CH, .5) if fc == MP else GO)
    xs, ys = [p[0] for p in PX], [p[1] for p in PX]; dx, dy = 15 - (min(xs) + max(xs)) // 2, 15 - (min(ys) + max(ys)) // 2
    for (x, y), c in PX.items(): P.set(x + dx, y + dy, c)
    P.outline(); core = dict(P.p)
    big = max(max(v) - min(v) + 1 for v in zip(*core))
    if big > SIZE: return guitar(name, assets, spec, strung, fit * (SIZE - .5) / big)     # 琴头长的（Explorer 型）整体略缩，不能裁掉
    if not strung:                                           # 断弦只压右下的影子：整圈描边像锁链。居中只看琴，两种状态才不会跳
        loose = [(OX + u1 + dx + x, OY - u1 + dy + y) for x, y in LOOSE]
        for x, y in loose:
            for q in ((x, y + 1), (x + 1, y)):
                if q not in core: P.set(*q, (52, 48, 62))
        for i, q in enumerate(loose): P.set(*q, SILVER if i % 3 else (255, 255, 255))
    return P.image(core)

# ---------- 等距盒子（2:1 线，和原版方块图标同角度）----------
def box(A, L, H, top, right, front):
    """a 朝右下、l 朝右上、z 朝下。top(a,l) right(l,z) front(a,z) 返回颜色。返回画布和 (a,l)→像素。"""
    P = Px(); ox, oy = 1, 1 + L // 2
    for X in range(A + L):
        for Y in range(-L // 2 - 1, A // 2 + H + 2):
            a, l = X / 2 + Y, X / 2 - Y; c = None
            if 0 <= a < A and 0 <= l < L: c = top(a, l)
            elif X < A:
                z = Y - X // 2
                if 0 <= z < H: c = front(X, z)
            else:
                z = Y - (A - (X - A)) // 2
                if 0 <= z < H: c = right(X - A, z)
            if c: P.set(ox + X, oy + Y, c)
    return P, lambda a, l: (ox + round(a + l), oy + round((a - l) / 2))

def stamp(P, x, y, rows, pal):
    for j, row in enumerate(rows):
        for i, ch in enumerate(row):
            if ch != '.': P.set(x + i - len(row) // 2, y + j - len(rows) + 1, pal[ch])

def pal(c): return {'0': tone(c, 3), '1': tone(c, 1.5), '2': tone(c, 0), '3': tone(c, -1.3), '4': tone(c, -2.6), 'w': (250, 246, 232), 'k': (20, 16, 26)}
KNOB = [".122.", "12w23", "12223", "43334", ".444."]
NUT = [".011.", "01123", "31133", "43334", ".444."]

def pedal(body, panel, ink, knob, n, style, deco, on, screen=False):
    A, L, H = 13, 17, 8; b = body
    def top(a, l):
        c = b
        if l >= 10.5: c = panel
        if screen and 11.4 <= l < 15.6 and 2 <= a < A - 2:       # 调音表显示窗：绿灯条，中间最亮
            m = abs(a - A / 2)
            if on and 12.4 <= l < 14.6 and int(m) % 2 == 0: return (150, 255, 150) if m < 1 else (40, 190, 80)
            return (12, 26, 20) if l < 15 else (50, 70, 62)
        if 10 <= l < 11: return tone(ink, 0) if panel == b else tone(panel, -1.2)
        if style == 'tread' and 1.2 <= l < 8.4 and 1.4 <= a < A - 1.4:
            if l < 2 or l >= 7.6 or a < 2.2 or a >= A - 2.2: return tone(CH, .6 if a < 2.2 or l >= 7.6 else -1)
            return tone((46, 44, 52), .9 if int(l * 1.0) % 2 else -.6)
        if a < 1 or l >= L - 1: return tone(c, 1.1)
        if l < 1: return tone(c, 2.4)
        if a >= A - 1: return tone(c, 1.8)
        d = deco(a - A / 2, l - 7.4) if style != 'tread' else None
        return tone(ink, 0) if d else tone(c, .25 if a < A / 2 else 0)
    def side(k):
        def f(i, z):
            if z >= H - 1: return tone((40, 38, 46), 0 if i % 5 else -2)
            if z == H - 2: return tone(b, k - 1)
            return tone(b, k)
        return f
    P, at = box(A, L, H, top, side(-2), side(-.9))
    # 侧面插孔：镀铬垫圈、黑孔
    x, y = at(A, 11); 
    for i, j, c in ((0, 3, CH), (1, 3, tone(CH, -1)), (0, 4, BK), (1, 4, tone(CH, -1.6)), (0, 5, tone(CH, -2))): P.set(x + i, y + j, c)
    for a, l in ((1.5, .8), (A - 1.6, .8)) if style != 'tread' else (): x, y = at(a, l + .6); P.set(x, y, tone(CH, -.6))
    for i in range(n):
        a = A * (i + .5) / n; x, y = at(a, 13.4); stamp(P, x, y + 1, KNOB, pal(knob))
    if style != 'tread': x, y = at(A * .40, 3.2); stamp(P, x, y + 1, NUT, pal(CH))
    x, y = at(A * .80, 4.6) if style != 'tread' else at(A * .5, 9.4)
    lamp = [(255, 220, 200), (255, 96, 80), (255, 80, 66), (214, 24, 36)] if on else [(150, 60, 60), (104, 26, 34), (92, 22, 30), (62, 14, 24)]
    for (i, j), c in zip(((0, -1), (1, -1), (0, 0), (1, 0)), lamp): P.set(x + i, y + j, c)
    P.outline()
    return P.image()


def amp(tolex, panel, grille, pipe, knob, corner, H=13, L=20, A=9, cab=False):
    def top(a, l):
        if a >= A - 1: return tone(tolex, 1.8)
        if l < 1: return tone(tolex, 1.4)
        return tone(tolex, .7 + (.25 if (int(a) + int(l)) % 2 else 0))
    def right(l, z):
        if l in (0, L - 1) or z in (0, H - 1): return tone(tolex, -.2 if z else .8)
        if l in (1, L - 2) or z in (1, H - 2): return tone(pipe, .4 if z == 1 else -.6)
        if cab: return tone(grille, .6 if (l + z) % 2 else -.7)
        if z >= H - 6:
            if z == H - 6: return tone(panel, 1.6)
            if l == L - 4: return (255, 70, 50) if z == H - 4 else (150, 20, 30) if z == H - 3 else tone(panel, -.4)
            if 2 < l < L - 5 and l % 2: 
                if z == H - 5: return tone(panel, -1.4)
                if z == H - 4: return tone(knob, 1.4)
                if z == H - 3: return tone(knob, -1.2)
            return tone(panel, 0 if z < H - 3 else -.8)
        if z == 3 and 5 <= l <= 13: return (250, 244, 226) if l not in (7, 11) else tone((250, 244, 226), -1)
        if z == 4 and l in (5, 9): return tone((250, 244, 226), -.6)
        return tone(grille, .5 if (l + z) % 2 else -.6)
    def front(a, z): return tone(tolex, -1.6 - (.3 if (a + z) % 2 else 0))
    P, at = box(A, L, H, top, right, front)
    ox, oy = 1, 1 + L // 2
    for l, z in ((0, 0), (1, 0), (0, 1), (L - 2, 0), (L - 1, 0), (L - 1, 1), (0, H - 1), (1, H - 1), (0, H - 2), (L - 2, H - 1), (L - 1, H - 1), (L - 1, H - 2)):
        P.set(ox + A + l, oy + (A - l) // 2 + z, tone(corner, 1.2 if z == 0 else -.4))
    # 提手：两端金属扣
    for i in range(9):
        x, y = at(A * .45, L * .26 + i); P.set(x, y - 1, tone(CH, .8) if i in (0, 8) else tone((58, 50, 56), .8)); P.set(x, y, tone((30, 26, 34), 0))
    P.outline(); return P.image()


def bars(a, l):
    """延迟：一声比一声小的回声。"""
    return any(abs(a - x) < .7 and abs(l) < h for x, h in ((-3.6, 2.4), (-.6, 1.6), (2.2, .9)))


def planet(a, l):
    return math.hypot(a, l) < 2.1 or (abs(l) < .6 and 2.9 < abs(a) < 5.2)


def claw(a, l):
    return abs(l) < 2.3 and (a + l * .5 + 6) % 3 < 1.1 and abs(a) < 4.6


def wave(a, l):
    return abs(l - 1.5 * math.sin(a * 1.25)) < .8 and abs(a) < 5


def halo(a, l):
    return 1.5 < math.hypot(a * .8, l) < 2.6


def squeeze(a, l):
    return abs(l) < 2.2 and .6 < abs(a) - abs(l) * .9 < 2.0 or (abs(a) < .5 and abs(l) < 2.2)


def stripes(a, l):
    return abs(l) < 2.4 and (a - l + 8) % 3.2 < 1.4 and abs(a) < 5


def teeth(a, l):
    return abs(a) < 5 and -2 < l < 2.2 and l > -1.8 + abs((a + 5) % 3.4 - 1.7) * 2.2


def gate(a, l):
    """降噪：左边大波形，过了门之后是一条平线。"""
    return (abs(l) < (2.4, 1.5, 2.2)[int(a + 5) // 2 % 3] and int(a + 5) % 2 == 0) if a < 0 else abs(l) < .6 and a < 5


#  机身, 面板, 图案色, 旋钮, 旋钮数, 踏板样式, 图案。机身颜色和游戏里的实物一致（gen_gear.PEDALS）
PEDALS = {
    "verdant_od": ((46, 156, 78), (46, 156, 78), (196, 244, 150), BK, 3, "tread", None),
    "ember_ds": ((238, 112, 26), (238, 112, 26), (120, 30, 20), BK, 3, "tread", None),
    "echolane_dl": ((236, 232, 220), (52, 112, 206), (52, 112, 206), (240, 240, 244), 3, "stomp", bars),
    "halo_rv": ((44, 98, 186), (30, 52, 116), (206, 228, 255), (222, 224, 232), 3, "stomp", halo),
    "squeeze_cp": ((204, 36, 42), (244, 234, 214), (250, 238, 218), BK, 3, "stomp", squeeze),
    "shimmer_ch": ((112, 184, 230), (246, 246, 250), (246, 246, 250), (44, 84, 150), 3, "stomp", wave),
    "orbit_ph": ((240, 118, 24), (60, 34, 84), (60, 34, 84), CRM, 3, "stomp", planet),
    "funkline_aw": ((108, 60, 160), (244, 192, 66), (244, 192, 66), BK, 3, "stomp", stripes),
    "gnawer_ds": ((52, 50, 58), (52, 50, 58), (244, 242, 234), (222, 222, 228), 3, "stomp", teeth),
    "grizzly_fz": ((232, 228, 216), (196, 36, 42), (196, 36, 42), BK, 3, "stomp", claw),
    "quietus_ng": ((240, 239, 232), (70, 76, 92), (70, 76, 92), BK, 3, "stomp", gate),
    "truenote_tu": ((54, 53, 62), (54, 53, 62), (54, 53, 62), BK, 0, "tread", None),
}


def grille_box(A, L, H, tolex, face, corner=None, handle=True):
    """箱体类：皮革盒子 + 自定义正面 face(l, z)。"""
    def top(a, l):
        if a >= A - 1:
            return tone(tolex, 1.8)
        return tone(tolex, 1.4 if l < 1 else .95 if (int(a) + int(l)) % 2 else .7)

    def right(l, z):
        if l in (0, L - 1) or z in (0, H - 1):
            return tone(tolex, -.2 if z else .8)
        return face(l, z)
    P, at = box(A, L, H, top, right, lambda a, z: tone(tolex, -1.9 if (a + z) % 2 else -1.6))
    if corner:
        for l, z in ((0, 0), (1, 0), (0, 1), (L - 2, 0), (L - 1, 0), (L - 1, 1), (0, H - 1), (1, H - 1), (0, H - 2), (L - 2, H - 1), (L - 1, H - 1), (L - 1, H - 2)):
            P.set(1 + A + l, 1 + L // 2 + (A - l) // 2 + z, tone(corner, 1.2 if z == 0 else -.4))
    if handle:
        for i in range(8):
            x, y = at(A * .45, L * .26 + i)
            P.set(x, y - 1, tone(CH, .8) if i in (0, 7) else tone((58, 50, 56), .8))
            P.set(x, y, tone((30, 26, 34), 0))
    return P


def done(P):
    P.outline()
    return P.image()


def cabinet(tolex, grille, pipe, corner):
    """4×12：四个喇叭隐约透过网面，上方一条商标。"""
    A, L, H = 11, 19, 15

    def face(l, z):
        if l in (1, L - 2) or z in (1, H - 2):
            return tone(pipe, .4 if z == 1 else -.6)
        if z == 3 and 7 <= l <= 11:
            return (250, 244, 226)
        u, v = (l - 2) % 7.5 - 3.4, (z - 2.5) % 5.5 - 2.6
        d = math.hypot(u, v * 1.25)
        return tone(grille, -1.7 if 2.2 < d < 3.3 else -1 if d < 1.2 else .5 if (l + z) % 2 else -.3)
    return done(grille_box(A, L, H, tolex, face, corner))


def combo(tolex, panel, grille, pipe, knob, weave):
    """二合一：上面一条控制面板，下面网面，斜角商标。"""
    A, L, H = 10, 20, 15

    def face(l, z):
        if 1 <= z <= 4:
            if z == 1:
                return tone(panel, 1.5)
            if l == L - 3:
                return (255, 70, 50) if z == 2 else (150, 20, 30) if z == 3 else tone(panel, -1)
            if 1 < l < L - 4 and l % 2 == 0 and z in (2, 3):
                return tone(knob, 1.4 if z == 2 else -1.2)
            return tone(panel, 0 if z < 4 else -1)
        if z in (5, H - 2) or l in (1, L - 2):
            return tone(pipe, .3 if z == 5 else -.6)
        if z == 7 and 3 <= l <= 7:
            return (250, 244, 226)
        d = math.hypot(l - L / 2, (z - 9.5) * 1.3)
        k = .7 if weave(l, z) else -.5
        return tone(grille, k - (.7 if 4.2 < d < 5.6 else 0))
    return done(grille_box(A, L, H, tolex, face))


def wood(k):
    """胡桃木面：横纹里夹几条深色木线。"""
    return lambda i, z: tone(WAL, k - (.9 if (i * 5 + z * 7) % 11 == 0 else .35 if (z + i // 4) % 3 == 0 else 0))


WAL = (142, 84, 50)


def monitor():
    """监听音箱：胡桃木侧板，石墨面板，银圈高音、奶白纸盆低音，蓝色电源灯。"""
    A, L, H = 11, 11, 18
    body = (58, 58, 68)

    def face(l, z):
        l, t, w = int(l), math.hypot(l - 5, z - 4), math.hypot(l - 5, z - 11)
        if l in (0, L - 1) or z in (0, H - 1):
            return tone((38, 37, 45), .6 if z == 0 or l == 0 else -.4)
        if t < 2.6:
            return tone(CH, 1 if z < 4 else -.3) if t > 1.5 else (30, 29, 36) if t > .5 else (150, 154, 166)
        if w < 4.4:
            if w > 3.4:
                return tone((104, 106, 118), .8 if z < 11 else -.8)
            return (52, 54, 66) if w < 1.5 else tone((224, 218, 198), -.9 if z > 12 else .2)
        if l == L - 2 and z == 2:
            return (120, 226, 255)
        return tone(body, .1)
    P, _ = box(A, L, H, lambda a, l: tone((48, 47, 56), 1.2 if a >= A - 1 or l < 1 else .5 if (int(a) + int(l) * 2) % 4 else 0), face, wood(-1.3))
    return done(P)


def receiver():
    """无线接收器：扁盒子，前面显示窗和信号灯，后面一根天线。"""
    A, L, H = 11, 17, 7
    body = (70, 73, 84)

    def face(l, z):
        if 2 <= z <= 4 and 2 <= l <= 7:
            return (96, 255, 150) if z == 3 and l in (3, 4, 6) else (14, 34, 26)
        if z == 3 and l in (9, 11):
            return (90, 255, 130) if l == 9 else (255, 176, 60)
        if 2 <= z <= 4 and l in (13, 14):
            return tone(CH, 1 if z == 2 else -.8)
        return tone(body, .2)
    P = grille_box(A, L, H, body, face, handle=False)
    x, y = 1 + 3 + 15, 1 + L // 2 + (3 - 15) // 2
    for i in range(13):                                     # 天线：底座镀铬，杆子深色，顶上一颗圆头
        P.set(x, y - i, tone(CH, .6) if i < 2 else tone((60, 60, 70), 1.4))
        P.set(x + 1, y - i, tone(CH, -1.2) if i < 2 else tone((60, 60, 70), -.8))
    return done(P)


def desk():
    """四轨录音台：胡桃木侧板夹着石墨面板，后排电平表、中间旋钮、前排彩色推子，后面立着 REC / PLAY 灯箱。"""
    A, L, H = 14, 16, 5
    body = (72, 74, 88)
    fader = ((232, 76, 62), (244, 196, 60), (76, 196, 108), (80, 150, 236), (240, 240, 234))

    def top(a, l):
        a, l = int(a), int(l)
        if l < 2 or l >= L - 2:
            return tone(WAL, 1.5 if l in (0, L - 2) else .5)
        if a <= 1:
            return tone(CH, .3 if a else 1)
        if a <= 3:                                          # 电平表：绿、黄、红
            return tone((22, 24, 32), 0) if a == 2 or l % 2 == 0 else (96, 244, 130) if l < 8 else (252, 214, 74) if l < 11 else (255, 84, 70)
        # 2:1 斜排里只有 a、l 同奇偶的格子会被取到：旋钮放奇数格，推子放偶数格
        if a in (5, 7) and l < 11:
            return ((240, 240, 244) if a == 5 else (84, 160, 244)) if l % 4 == a % 4 else tone(body, -.3)
        if a >= 9 and l < 12:                               # 推子槽和推杆
            k = l // 2 - 1
            return tone(body, 0) if l % 2 else fader[k] if a == 10 + 2 * (k % 2) else (22, 20, 28)
        if a in (5, 6, 7) and l >= 11:                      # 卡带窗
            return tone((168, 112, 66), 0) if a == 6 and l in (11, 13) else (36, 36, 46)
        return tone(body, .2)
    P, at = box(A, L, H, top, lambda l, z: wood(-.6)(l, z) if l < 2 or l >= L - 2 else tone((82, 58, 44), .6 if z == 0 else -.8 if z < H - 1 else -2),
                lambda a, z: wood(-1.6)(a, z))
    x, y = at(11.5, L - 4)
    for i, j in ((0, 0), (1, 0), (0, 1), (1, 1)):
        P.set(x + i, y + j, (255, 82, 70) if j == 0 else (170, 24, 34))
    for i in range(L):                                      # 灯箱：左红右绿，下面一根短杆
        x, y = at(0, i)
        for z in range(7):
            edge = z in (0, 6) or i in (0, L // 2, L - 1)
            lit = (255, 76, 62) if i < L // 2 else (70, 226, 118)
            text = z == 3 and i % 2 == 1
            P.set(x, y - 4 - (6 - z), tone(CH, 1 if z == 0 else -1.2) if edge else (255, 244, 236) if text else lit)
    for j in range(4):
        x, y = at(0, L // 2)
        P.set(x, y - j, tone(CH, -.4))
        P.set(x + 1, y - j, tone(CH, -1.8))
    return done(P)


def disc_pixel(a, l, r, label):
    """躺着的唱片：纹路一圈亮一圈暗，左上到右下一道反光。"""
    d = math.hypot(a, l)
    if d > r:
        return None
    if d < 1:
        return (240, 236, 220)
    if d < r * .38:
        return label
    return tone((40, 38, 46), (1.7 if a * l < -r * .8 and abs(a + l) < 2.2 else .8 if int(d * 1.4) % 2 else 0))


def player():
    A, L, H = 15, 15, 6
    plinth = (176, 180, 190)

    def top(a, l):
        c = disc_pixel(a - 7.6, l - 6.4, 5.8, (214, 48, 48))
        if c:
            return c
        if math.hypot(a - 7.6, l - 6.4) < 6.5:
            return tone(CH, 1.2)
        return tone(plinth, 1.4 if a >= A - 1 or l < 1 else .5)

    def side(k, print_=False):                               # 石墨底座；正面一行浅字、一段金字
        def fn(i, z):
            if print_ and z == 2 and 2 <= i < 13:
                return (226, 226, 220) if i < 9 and i % 2 == 0 else (240, 196, 84) if i > 9 else tone((74, 74, 86), k)
            return tone((74, 74, 86), k + (.35 if (i + z * 3) % 5 == 0 else 0)) if z < H - 1 else tone(BK, -1)
        return fn
    P, at = box(A, L, H, top, side(-.3, True), side(-1.4))
    x, y = at(A - 2, 1)                                     # 频闪灯
    P.set(x, y - 1, tone(CH, 1))
    P.set(x, y, (255, 196, 96))
    P.set(x + 1, y, (255, 160, 70))
    x0, y0 = at(2, L - 2.2)                                 # 唱臂：转轴在远角，斜着搭到唱片上
    for i, (dx, dy) in enumerate(((0, 0), (0, 1), (0, 2), (0, 3), (-1, 4), (-1, 5), (-2, 6))):
        P.set(x0 + dx, y0 + dy - 1, tone(CH, 1.4) if i < 6 else (40, 38, 46))
        P.set(x0 + dx + 1, y0 + dy - 1, tone(CH, -1.6))
    for i, j in ((0, -1), (1, -1), (0, 0), (1, 0), (-1, 0), (2, 0)):
        P.set(x0 + i, y0 + j - 1, tone(BK, 1.4 if j < 0 else .2))
    return done(P)


def burner():
    """刻录机：左边一座电子机架（电平表、进度灯、顶上红灯），右边刻纹车床，同垫一块胡桃木台面。"""
    A, L, H = 11, 19, 3
    deck, rack = (150, 168, 160), (60, 62, 74)

    def top(a, l):
        c = disc_pixel(a - 5.6, l - 14, 4.6, (214, 220, 232))
        if c:
            return c
        if math.hypot(a - 5.6, l - 13.4) < 5.5:
            return tone(CH, 1)
        return tone(deck, .8 if a >= A - 1 else .2) if l > 8 else (232, 226, 206) if 8 <= a < 10 and 2 <= l < 6 else tone(rack, .4)
    P, at = box(A, L, H, top, lambda l, z: (226, 184, 84) if z == 1 and 11 < l < 17 else wood(-.4)(l, z), lambda a, z: wood(-1.4)(a, z))
    for i in range(9):                                      # 刻纹桥：顺着 a 方向横过唱片
        x, y = at(1 + i, 14)
        P.set(x, y - 3, tone(CH, 1.4))
        P.set(x, y - 2, tone(CH, -1.2))
        if i in (0, 8):
            P.set(x, y - 1, tone(CH, -1.6))
            P.set(x, y, tone(CH, -2))
    x, y = at(5, 14)
    for i, j, c in ((0, -4, (84, 110, 160)), (1, -4, (52, 74, 120)), (0, -3, (52, 74, 120)), (1, -3, (36, 50, 90)), (0, -2, GO), (0, -1, CH)):
        P.set(x + i, y + j, c)
    a1, l1, h1 = 6, 8, 14

    def front(l, z):
        l = int(l)
        if l in (0, l1 - 1):
            return tone(CH, -.6)
        if 1 <= z <= 4:                                     # 两块电平表
            return tone(rack, -1.6) if z == 4 or l == 4 else (200, 56, 44) if (l, z) in ((3, 2), (6, 2)) else (255, 236, 176)
        if z == 6:
            return (255, 190, 60) if l in (1, 3) else (120, 78, 32) if l in (5,) else tone(rack, -1)
        if z in (8, 9):
            return tone(CH, .6 if z == 8 else -1) if l in (1, 3, 5) else tone((58, 72, 104), .2)
        return tone(rack, -.8 if z == 11 and l % 2 else .1)
    Q, at2 = box(a1, l1, h1, lambda a, l: tone(rack, 1.6 if a >= a1 - 1 or l < 1 else .2 if int(a) % 2 else .9), front, lambda a, z: tone(rack, -1.5 if z % 3 else -2.1))
    (x, y), (x2, y2) = at(.5, .5), at2(0, 0)
    paint(P, Q.p, x - x2, y - y2 - h1)
    x, y = at(.5 + a1 / 2, .5 + l1 / 2)
    y -= h1
    for i, j, c in ((-1, 0, CH), (0, 0, CH), (1, 0, tone(CH, -1)), (0, -1, (220, 44, 40)), (1, -1, (160, 24, 34)), (0, -2, (255, 110, 90)), (1, -2, (220, 44, 40))):
        P.set(x + i, y + j, c)
    return done(P)


def board(cells, A, L):
    """效果器板：铝框 + 横条，上面摆着立体的小效果器（cells：a, l, 颜色）。"""
    metal = (128, 132, 146)

    def top(a, l):
        if a < 1 or l >= L - 1 or l < 1 or a >= A - 1:
            return tone(metal, 1.8 if l < 1 or a >= A - 1 else .8)
        return tone((44, 42, 50), .5 if (int(a) + int(l)) % 2 else 0)          # 魔术贴绒面
    P, at = box(A, L, 3, top, lambda l, z: tone(metal, -.9) if z < 2 else tone(BK, -1), lambda a, z: tone(metal, -1.9) if z < 2 else tone(BK, -2))
    for a0, l0, c in sorted(cells, key=lambda q: q[0] - q[1]):
        x0, y0 = at(a0, l0)
        for l in range(3):                                  # 盒子：长 5（a 方向）宽 3（l 方向）高 2
            for a in range(5):
                x, y = x0 + a + l, y0 + (a - l) // 2
                P.set(x, y - 2, tone(BK, 1.8 if l == 1 else .2) if a == 1 else tone(CH, .8) if a == 3 and l == 1 else tone(c, .9 if l == 0 else .3))
                if l == 0:
                    P.set(x, y - 1, tone(c, -1.6))
                    P.set(x, y, tone(c, -2.4))
                if a == 4:
                    P.set(x, y - 1, tone(c, -.9))
                    P.set(x, y, tone(c, -1.8))
    return done(P)


RED, ORG, GRN, BLU, WHT, PUR = (214, 44, 48), (240, 124, 32), (52, 164, 84), (76, 150, 226), (238, 234, 222), (128, 74, 186)
BOARDS = {
    "pedalboard_small": lambda: board([(1.5, 1.5, GRN), (1.5, 6, WHT)], 8, 11),
    "pedalboard_medium": lambda: board([(1.5, 1.5, ORG), (1.5, 6, BLU), (1.5, 10.5, WHT), (1.5, 15, GRN)], 8, 20),
    "pedalboard_large": lambda: board([(a, l, c) for a, row in ((1.2, (RED, ORG, PUR, WHT)), (7.4, (GRN, BLU, WHT, ORG))) for l, c in zip((1, 4.6, 8.2, 11.8), row)], 14, 16),
}


def curve(points, wide, fn):
    """沿折线铺一条带子：fn(到中心的有符号距离 / 半宽, 走过的长度) → 颜色。返回 {(x, y): 颜色}。"""
    out = {}
    for y in range(SIZE):
        for x in range(SIZE):
            best, run = None, 0
            for (x0, y0), (x1, y1) in zip(points, points[1:]):
                n = math.hypot(x1 - x0, y1 - y0) or 1e-6
                t = min(1, max(0, ((x - x0) * (x1 - x0) + (y - y0) * (y1 - y0)) / n / n))
                px, py = x0 + (x1 - x0) * t, y0 + (y1 - y0) * t
                d = math.hypot(x - px, y - py)
                if best is None or d < best[0]:
                    best = (d, ((x - px) + (y - py)) / 1.414, run + n * t)      # 朝右下为正 → 暗
                run += n
            if best[0] <= wide:
                c = fn(best[1] / wide, best[2])
                if c:
                    out[x, y] = c
    return out


def ring(cx, cy, r, a0=0, a1=360, ry=None):
    return [(cx + r * math.cos(math.radians(a)), cy + (ry or r) * math.sin(math.radians(a))) for a in range(a0, a1 + 1, 8)]


def rope(c):
    """圆截面的线：左上亮、右下暗，亮线断断续续像编织皮。"""
    return lambda v, run: tone(c, 2.2 if -.75 < v < -.2 and int(run) % 4 else 1 if v < -.2 else -1.4 if v > .5 else 0)


def plug(P, x, y, sx, ring_c=None):
    """斜 45° 的直插头：黑尾套、银杆、金尖。"""
    for i in range(7):
        c = tone(BK, .6) if i < 3 else tone(CH, .6) if i < 6 else GO
        if i == 2 and ring_c:
            c = ring_c
        P.set(x + sx * i, y + i, tone(c, .8))
        if i < 6:
            P.set(x + sx * i + 1, y + i, tone(c, -1.2))
        if i < 3:
            P.set(x + sx * i, y + i + 1, tone(c, -1.6))
            P.set(x + sx * i - 1, y + i, tone(c, .2))


def paint(P, px, dx=0, dy=0):
    for (x, y), c in px.items():
        P.set(x + dx, y + dy, c)


def cable(kind):
    P = Px()
    dark, grey = (58, 58, 70), (142, 148, 160)
    if kind == "patch_cable":                               # 跳线：短短一段，两头直角插头
        paint(P, curve(ring(15.5, 13, 9, 180, 360), 1.9, rope((66, 150, 228))))
        for x in (6, 24):
            for i in range(-2, 3):                          # 黄色色环
                P.set(x + i, 12, tone((240, 196, 60), 1 if i == -2 else -1 if i == 2 else 0))
            for j in range(6):
                for i in range(-2, 3):
                    P.set(x + i, 13 + j, tone(CH, 1.6 if i == -2 or j == 0 else -1.6 if i == 2 or j == 5 else 0))
            for j in range(6):
                P.set(x, 19 + j, tone(CH, .8) if j < 4 else GO)
                if j < 5:
                    P.set(x + 1, 19 + j, tone(CH, -1.4))
        return done(P)
    c = grey if kind == "speaker_cable" else (190, 54, 60) if kind == "instrument_cable_6m" else dark
    if kind == "instrument_cable_6m":
        paint(P, curve(ring(15.5, 12.5, 11, 0, 360, 9.5), 1.7, rope(c)))
        paint(P, curve(ring(15.5, 13, 7, 0, 360, 5.6), 1.7, rope(c)))
    else:
        paint(P, curve(ring(15.5, 12.5, 9.8, 0, 360, 9), 2.4 if kind == "speaker_cable" else 1.8, rope(c)))
    tie = (240, 150, 44) if kind == "speaker_cable" else (240, 200, 96) if kind == "instrument_cable_6m" else (232, 232, 228)
    for j in range(-3, 4):                                  # 魔术贴扎带
        for i in range(3):
            if (14 + i, 4 + j) in P.p:
                P.set(14 + i, 4 + j, tone(tie, 1 if i == 0 else -1 if i == 2 else 0))
    ring_c = tie if kind == "speaker_cable" else (214, 60, 56) if kind == "instrument_cable_6m" else (232, 232, 228)
    plug(P, 11, 20, -1, ring_c)
    plug(P, 19, 20, 1, ring_c)
    return done(P)


CABLES = ("instrument_cable_3m", "instrument_cable_6m", "patch_cable", "speaker_cable")


def strap(colour):
    """背带：一圈盘好的织带，两边缝线，两头皮扣，中间金属调节扣。"""
    P = Px()
    c = lift(colour)
    leather = (134, 82, 48)

    def web(k):
        return lambda v, run: tone(c, k + (1.3 if v < -.65 else -1.3 if v > .65 else (.45 if int(run) % 2 else 0)))
    back = [(23, 4), (23.5, 12), (21, 19), (15.5, 24)]
    fore = [(8, 4), (7.5, 12), (10, 19), (15.5, 24)]
    paint(P, curve(back, 3.1, web(-1)))
    paint(P, curve(fore, 3.1, web(.2)))
    for cx in (8, 23):
        for y in range(1, 10):
            for i in range(-3, 4):
                if y == 1 and abs(i) == 3:
                    continue
                k = 1.5 if i == -3 or y == 1 else -1.4 if i == 3 or y == 9 else 0
                P.set(cx + i, y, tone(leather, k))
        for q in ((cx, 4), (cx, 5), (cx, 6)):
            P.set(*q, (30, 18, 18))
        for i in (-2, 0, 2):
            P.set(cx + i, 8, (226, 188, 128))
    for i in range(-4, 5):                                  # 调节扣
        for j in range(4):
            if abs(i) == 4 or j in (0, 3):
                P.set(8 + i, 13 + j, tone(CH, 1.4 if j == 0 or i == -4 else -1))
    return done(P)


DIGITS = {"0": "111101101101111", "1": "010110010010111", "3": "111001111001111", "4": "101101111001001", "5": "111100111001111",
          "6": "111100111101111", "7": "111001010010010", "8": "111101111101111"}


def pick(colour, gauge):
    """拨片：圆角三角形，斜面一圈，珠光斜纹；有厚度的写百分之一毫米数（073 → 73，114 → 114）。"""
    P = Px()
    circles = ((9.5, 9.5, 6.5), (21.5, 9.5, 6.5), (15.5, 24, 3.4))

    def inside(x, y, shrink):
        for i in range(3):
            (x0, y0, r0), (x1, y1, r1) = circles[i], circles[(i + 1) % 3]
            for t in range(25):
                t /= 24
                if math.hypot(x - x0 - (x1 - x0) * t, y - y0 - (y1 - y0) * t) <= r0 + (r1 - r0) * t - shrink:
                    return True
        return abs(x - 15.5) < 6 - (y - 9) * .4 and 7 < y < 24
    for y in range(SIZE):
        for x in range(SIZE):
            if not inside(x, y, 0):
                continue
            rim = 0 if inside(x, y, 1.5) else (1.8 if not inside(x - 1.2, y - 1.2, 0) or y < 6 else -1.6 if not inside(x + 1.2, y + 1.2, 0) else .4)
            pearl = 1.0 if (x + y) in (17, 18, 22) and rim == 0 else 0
            P.set(x, y, tone(colour, rim or pearl or (.2 if x + y < 30 else -.3)))
    text = gauge.lstrip("0")
    ink = (30, 24, 34) if lum(colour) > 130 else (252, 250, 244)
    x = 16 - (len(text) * 4 - 1) // 2 - (len(text) == 2 and 1)
    if text:
        for ch in text:
            for i, bit in enumerate(DIGITS[ch]):
                if bit == "1":
                    P.set(x + i % 3, 10 + i // 3, ink)
            x += 4
    else:                                                   # 没写厚度的：一颗星形压纹
        for i, j in ((0, -2), (-1, -1), (0, -1), (1, -1), (-2, 0), (-1, 0), (0, 0), (1, 0), (2, 0), (-1, 1), (0, 1), (1, 1), (0, 2)):
            P.set(15 + i, 12 + j, tone(colour, 2.6 if i + j < 0 else -1.6))
    return done(P)


def strings():
    """一包琴弦：立着的纸袋，圆窗里一卷弦露出亮圈，下面六个球头颜色。"""
    P = Px()
    navy, gold = (42, 64, 118), (240, 176, 62)
    for y in range(1, 31):
        for x in range(4, 28):
            k = 1.4 if x == 4 else -1.4 if x == 27 or y == 30 else 0
            c = gold if y < 7 else navy
            if y == 1:
                k = 1.8
            if y == 7:
                k = -1.8
            P.set(x, y, tone(c, k))
    for x in range(8, 24):                                  # 商标：一行像素字的节奏
        if x not in (11, 15, 18, 21):
            P.set(x, 3, (60, 34, 30))
            if x % 3:
                P.set(x, 4, (60, 34, 30))
    for y in range(8, 27):
        for x in range(5, 27):
            d = math.hypot(x - 15.5, y - 17)
            if d < 8.6:
                c = tone(navy, -2.4)
                for r, col in ((7.2, (238, 206, 130)), (5.4, (214, 222, 234)), (3.6, (238, 206, 130))):
                    if abs(d - r) < .62:
                        c = tone(col, 1 if x + y < 32 else -1.2)
                P.set(x, y, c)
            elif d < 9.4:
                P.set(x, y, tone(navy, -1.2 if x + y < 32 else 1))
    for i, c in enumerate(((214, 64, 56), (240, 200, 74), (92, 184, 104), (240, 240, 244), (150, 96, 200), (84, 158, 230))):
        P.set(7 + i * 3 + (i > 2), 28, c)
        P.set(8 + i * 3 + (i > 2), 28, tone(c, -1.2))
    return done(P)


def stand():
    """三脚架：真实比例的细管，逐像素画出锁紧环、托臂、琴颈叉和橡胶脚。"""
    P = Px()
    tube, foam = (86, 90, 104), (62, 60, 70)

    def v(x, y0, y1, c):
        for y in range(y0, y1 + 1):
            P.set(x, y, tone(c, 1.6)); P.set(x + 1, y, tone(c, -.6)); P.set(x + 2, y, tone(c, -1.8))

    def h(x0, x1, y, c):
        for x in range(x0, x1 + 1):
            P.set(x, y, tone(c, 1.4)); P.set(x, y + 1, tone(c, -1.2))

    def pad(x0, y0, x1, y1):
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                P.set(x, y, tone(foam, 1.5 if x == x0 or y == y0 else -1.4 if x == x1 or y == y1 else .2))
    v(15, 23, 28, tube)                                      # 后腿
    for s in (-1, 1):                                       # 前两条腿：2:1 斜线
        for i in range(11):
            x, y = 16 + s * (i + 1), 23 + i // 2
            P.set(x, y, tone(tube, 1.3)); P.set(x, y + 1, tone(tube, -.6)); P.set(x, y + 2, tone(tube, -1.8))
    for x in (3, 26):
        for i in range(4):
            for j in range(3): P.set(x + i, 28 + j, tone(BK, 1.2 if j == 0 else -.8))
    for i in range(3): P.set(15 + i, 29, tone(BK, .8)); P.set(15 + i, 30, tone(BK, -.8))
    v(15, 4, 13, CH)                                        # 镀铬上管
    v(15, 14, 23, tube)
    for x in range(14, 19):                                 # 锁紧环 + 旋钮
        for y in range(12, 15): P.set(x, y, tone(BK, 1.6 if y == 12 or x == 14 else 0))
    for x, y, k in ((19, 13, 1.2), (20, 12, 1.4), (20, 13, 0), (20, 14, -1.4), (21, 13, -.8)): P.set(x, y, tone(CH, k))
    h(9, 23, 19, tube)                                      # 托臂
    pad(6, 14, 9, 21)
    pad(23, 14, 26, 21)
    h(12, 20, 5, tube)                                      # 琴颈叉
    pad(10, 1, 12, 6)
    pad(20, 1, 22, 6)
    return done(P)


def hanger():
    """墙挂：胡桃木底板（两级倒角、两颗螺丝），伸出来的金属叉包着软垫。"""
    P = Px()
    wood, foam = (138, 84, 50), (62, 60, 70)
    for y in range(1, 31):
        for x in range(8, 24):
            if (x in (8, 23)) and (y in (1, 30)):
                continue
            edge = x == 8 or y == 1
            low = x == 23 or y == 30
            inner = x == 10 and 3 <= y <= 28 or y == 3 and 10 <= x <= 21
            inlow = x == 21 and 3 <= y <= 28 or y == 28 and 10 <= x <= 21
            grain = -.5 if (x * 5 + y // 5) % 4 == 0 else .15
            P.set(x, y, tone(wood, 1.7 if edge else -1.7 if low else -1 if inner else 1 if inlow else grain))
    for y in (6, 25):
        for i, j, k in ((0, 0, 2), (1, 0, .4), (0, 1, -.2), (1, 1, -1.8)):
            P.set(15 + i, y + j, tone(CH, k))
    for y in range(10, 18):                                 # 金属座
        for x in range(12, 20):
            P.set(x, y, tone((96, 100, 114), 1.5 if x == 12 or y == 10 else -1.5 if x == 19 or y == 17 else .1))
    for x in range(5, 27):                                  # 横杆
        P.set(x, 14, tone(CH, 1.2)); P.set(x, 15, tone(CH, -.4)); P.set(x, 16, tone(CH, -1.8))
    for x0 in (3, 24):                                      # 两根叉，朝外伸、头上翘
        for y in range(9, 21):
            for x in range(x0, x0 + 5):
                P.set(x, y, tone(foam, 1.6 if x == x0 or y == 9 else -1.6 if x == x0 + 4 or y == 20 else (.4 if (x + y) % 3 else -.2)))
        for x in range(x0 + 1, x0 + 4):
            P.set(x, 11, tone(foam, 1.8))
    return done(P)


def showcase():
    """展示柜：等距的高柜子，胡桃木顶和底，玻璃里一把琴，顶上灯条，铜铭牌。"""
    A, L, H = 11, 13, 18
    wood, felt = (138, 84, 50), (50, 60, 88)
    white = [".hh.", ".hh.", ".nn.", ".nn.", ".nn.", ".nn.", "bnnb", "bbbb", ".bb.", "bbbb", "bbbb", ".bb."]

    def right(l, z):
        if z < 2 or z >= H - 3:
            if z == H - 2 and 4 <= l <= 8:
                return GO
            return tone(wood, .3 if z in (0, H - 3) else -.7)
        if l in (0, L - 1):
            return tone((60, 62, 74), .6 if l == 0 else -.6)
        if z == 2:
            return (255, 242, 206)
        i, j = l - 4, z - 3
        if 0 <= j < len(white) and 0 <= i < 4 and white[j][i] != ".":
            return {"h": MP, "n": tone(RW, .8), "b": (226, 72, 58) if i < 2 else (176, 40, 44)}[white[j][i]]
        glint = l - z in (4, 5) or l + z == 21
        return tone(felt, 1.3 if glint else .9 - z * .09)

    def front(a, z):
        if z < 2 or z >= H - 3:
            return tone(wood, -1.6)
        if a in (0, A - 1):
            return tone((60, 62, 74), -.8)
        return tone(felt, .4 if a - z in (-6, -5) else -1)
    P, _ = box(A, L, H, lambda a, l: tone(wood, 1.9 if a >= A - 1 or l < 1 else .9 + (.3 if int(a) % 3 == 0 else 0)), right, front)
    return done(P)


def disc(label, rim):
    """斜着看的唱片：椭圆盘面、纹路、两道反光、标签和中孔，下沿露出厚度。"""
    P = Px()
    for y in range(-11, 12):
        for x in range(-15, 16):
            d = math.hypot(x / 14.6, y / 9.4)
            if d > 1:
                if math.hypot(x / 14.6, (y - 2) / 9.4) <= 1 and y > 0:
                    P.set(x, y, tone(rim, -.4 if x < 2 else -1.8))
                continue
            if d < .1:
                c = (24, 18, 30)
            elif d < .36:
                c = tone(label, 1.4 if y < -1 else -1 if y > 1 else .2)
            elif d < .42:
                c = tone((40, 38, 46), -1)
            elif d > .93:
                c = tone(rim, 1.8 if y < 0 else .6)
            else:
                shine = abs(x * .55 - y) < 1.6 or abs(x * .55 - y + 3.4) < .6
                c = tone((42, 40, 50), 2.6 if shine and int(d * 14) % 2 else 1.7 if shine else .7 if int(d * 14) % 2 else -.2)
            P.set(x, y, c)
    return done(P)


GEAR = {
    "blank_disc": lambda: disc((226, 212, 176), (58, 56, 68)), "master_disc": lambda: disc((214, 44, 48), GO),
    "amp_head_brit": lambda: amp((44, 41, 50), (218, 172, 86), (66, 58, 60), (230, 206, 140), (40, 34, 38), GO),
    "amp_head_recto": lambda: amp((44, 43, 52), (150, 154, 166), (34, 33, 42), (120, 122, 134), (30, 28, 36), CH),
    "amp_head_rockvault": lambda: amp((226, 100, 30), (238, 232, 216), (122, 78, 46), (70, 44, 34), BK, CH),
    "cabinet_brit_412": lambda: cabinet((44, 41, 50), (98, 84, 66), (230, 206, 140), GO),
    "cabinet_recto_412": lambda: cabinet((44, 43, 52), (62, 61, 72), (120, 122, 134), CH),
    "amp_combo_twin": lambda: combo((48, 46, 54), (40, 42, 56), (150, 154, 164), (206, 210, 220), (226, 226, 232), lambda l, z: (l + z) % 2),
    "amp_combo_ac": lambda: combo((52, 44, 46), (150, 60, 44), (142, 92, 54), (226, 196, 128), (244, 232, 206), lambda l, z: (l + z) % 4 == 0 or (l - z) % 4 == 0),
    "monitor_speaker": monitor, "wireless_receiver": receiver, "recording_desk": desk, "record_player": player, "disc_burner": burner,
    "guitar_stand": stand, "guitar_wall_hanger": hanger, "guitar_display_case": showcase, "guitar_strings": strings,
}


def dominant(img):
    """贴图里最常见的不透明颜色：背带、拨片图标跟着贴图的颜色走。"""
    px = [c for c in img.convert("RGBA").getdata() if c[3] > 200]
    return max(sorted(set(px)), key=px.count)[:3]


def write_icon(out, name, img):
    t = os.path.join(out, NS, "textures", "item", "icon", name + ".png")
    m = os.path.join(out, NS, "models", "icon", name + ".json")
    for p in (t, m):
        os.makedirs(os.path.dirname(p), exist_ok=True)
    img.save(t)
    with open(m, "w", encoding="utf-8") as f:
        json.dump({"parent": "minecraft:item/generated", "textures": {"layer0": "riffcraft:item/icon/" + name}}, f, indent=1)


def icons(assets):
    """所有图标：名字 → 图。"""
    out = {}
    for n, spec in catalog().items():
        out[n], out[n + "_strung"] = guitar(n, assets, spec), guitar(n, assets, spec, True)
    for n, spec in PEDALS.items():
        for on in (False, True):                             # 开着的（_on）灯是亮的，单独一张
            out[f"pedal_{n}" + ("_on" if on else "")] = pedal(*spec, on, n == "truenote_tu")
    for n, fn in {**BOARDS, **GEAR}.items():
        out[n] = fn()
    for n in CABLES:
        out[n] = cable(n)
    names = {os.path.basename(p)[:-5] for r in assets.roots for pat in ("strap_*", "pick*")
             for p in glob.glob(os.path.join(r, NS, "models", "item", pat + ".json"))}
    dyes = {c: rgb for c, _, _, rgb in gen_straps.COLORS}
    for n in sorted(names):
        if n.startswith("strap_"):
            out[n] = strap(dyes.get(n[6:]) or dominant(assets.texture("riffcraft:item/strap/" + n[6:])))
        else:
            out[n] = pick(dominant(assets.texture("riffcraft:item/accessory/" + n)), n[5:])
    return out


def main(argv):
    roots = [argv[0]] if argv else []
    out = argv[1] if len(argv) > 1 else RES
    made = icons(Assets(*roots, RES))
    for n, img in made.items():
        write_icon(out, n, img)
    print("icons:", len(made))


if __name__ == "__main__":
    main(sys.argv[1:])
