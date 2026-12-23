"""
吉他模型构建：轮廓 → 栅格合并成方块（外圈一层倒角）→ 摆放部件 → 画贴图。
坐标（模型单位）：x 以 8 为琴的中线；y 从琴身底端 0 向上（琴颈方向）；正面朝 +z（south）。
"""
import math
import os
import random
import re

from PIL import Image, ImageDraw, ImageFont

from . import outlines as O
from . import raster as R

MOD = os.environ.get("RIFF_MOD_ID", "riffcraft")   # 附属模组：生成到自己的命名空间
MAX_ELEMENTS = 400
BODY_CELL = 0.125      # 琴身栅格（约 4.4 mm），保留腰线与琴角的细微曲线
HEAD_CELL = 0.0625     # 琴头栅格（约 2.2 mm），保留琴头曲线
HEAD_PX = 32           # 琴头贴图每单位像素（logo 需要更高精度）
PX = 8            # 每模型单位像素（128 px = 16 单位）
TEX = 128
U = O.MM_PER_UNIT
SUP = "/System/Library/Fonts/Supplemental/"


def _font(names, size):
    for n in names:
        if os.path.exists(SUP + n):
            return ImageFont.truetype(SUP + n, size)
    return ImageFont.load_default()


# ------------------------------------------------------------------ 从目录参数文字推断部件
def _en(m, field):
    return m["specs"].get(field, {}).get("en_us", "")


def pickup_layout(m):
    """拾音器排布，从琴桥到琴颈：S=单线圈，H=双线圈。"""
    t = _en(m, "pickups")
    g = re.search(r"\((S{2,3}|H{2}|HSS|HSH|HS|SH)\)", t)
    if g:
        return g.group(1)
    n = re.search(r"(\d)\s*×", t)
    count = int(n.group(1)) if n else 2
    if "humbucker" in t.lower():
        return "H" * count
    if "piezo" in t.lower() or "magnetic pickup system" in t.lower():
        return ""
    return "S" * count


def fretboard_wood(m):
    t = _en(m, "fretboard").lower()
    if "ebony" in t:
        return "ebony"
    if "roasted maple" in t:
        return "roasted_maple"
    if "maple" in t:
        return "maple"
    return "rosewood"


def hardware(m):
    t = _en(m, "hardware").lower()
    for k in ("gold", "black", "nickel"):
        if k in t:
            return k
    return "chrome"


def inlays(m):
    t = _en(m, "fretboard").lower()
    for k, v in (("trapezoid", "trapezoid"), ("block", "blocks"), ("bird", "birds"), ("sharkfin", "sharkfin"),
                 ("crown", "crown"), ("vine", "vine"), ("shell", "dots")):
        if k in t:
            return v
    return "dots"


WOOD = {"rosewood": (70, 40, 28), "ebony": (28, 24, 22), "maple": (232, 200, 140), "roasted_maple": (196, 140, 80)}
METAL = {"chrome": (205, 208, 214), "nickel": (196, 190, 176), "gold": (214, 176, 80), "black": (40, 40, 44)}
CREAM = (236, 226, 196)


# ------------------------------------------------------------------ 元素工具
def _uv(a0, b0, a1, b1):
    return [round(max(0.0, min(16.0, v)), 4) for v in (a0, b0, a1, b1)]


def box(x0, y0, z0, x1, y1, z1, front, side=None, back=None, top=None, front_uv=None, name=None, rotation=None):
    side = side or front
    back = back or side
    top = top or side
    fu = front_uv or _uv(0, 0, x1 - x0, y1 - y0)
    e = {"from": [round(x0, 4), round(y0, 4), round(z0, 4)], "to": [round(x1, 4), round(y1, 4), round(z1, 4)],
         "faces": {
             "south": {"texture": "#" + front, "uv": fu},
             "north": {"texture": "#" + back, "uv": fu},
             "east": {"texture": "#" + side, "uv": _uv(0, 0, z1 - z0, y1 - y0)},
             "west": {"texture": "#" + side, "uv": _uv(0, 0, z1 - z0, y1 - y0)},
             "up": {"texture": "#" + top, "uv": _uv(0, 0, x1 - x0, z1 - z0)},
             "down": {"texture": "#" + top, "uv": _uv(0, 0, x1 - x0, z1 - z0)},
         }}
    if name:
        e["name"] = name
    if rotation:
        e["rotation"] = rotation
    return e


def mm(x, y):
    """琴身毫米坐标 → 模型单位。"""
    return 8 + x / U, y / U


def boxes_from_poly(poly_units, z0, z1, front, side, uv_origin, back=None, inset_n=0, cell=R.CELL):
    cells = R.rasterize(poly_units, cell)
    if inset_n:
        cells = R.inset(cells, inset_n)
    ox, oy = uv_origin   # 正面贴图：u = x − ox，v = oy − y
    out = []
    for x0, y0, x1, y1 in R.merge(cells, cell):
        out.append(box(x0, y0, z0, x1, y1, z1, front, side, back, front_uv=_uv(x0 - ox, oy - y1, x1 - ox, oy - y0)))
    return out


# ------------------------------------------------------------------ 贴图
def _mix(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def _rgb(v):
    return tuple(v) if v else None


def paint_body(color, poly_units, uv_origin, natural=False, metallic=False):
    """琴身正面：纯色 / 日落（中心主色 → 边缘第二色）/ 透明木纹 / 金属漆。"""
    rnd = random.Random(hash(color["id"]) & 0xffff)
    base = _rgb(color["rgb"])
    # 只有日落色（id 里带 burst / sunburst / fireglo）才画渐变；第二色在其他配色里表示包边或像素描边
    burst = any(k in color["id"] for k in ("burst", "sunburst", "fireglo"))
    second = _rgb(color.get("second")) if burst else None
    xs = [p[0] for p in poly_units]
    ys = [p[1] for p in poly_units]
    cx, cy = (min(xs) + max(xs)) / 2, min(ys) + (max(ys) - min(ys)) * 0.42
    rx, ry = (max(xs) - min(xs)) / 2, (max(ys) - min(ys)) / 2
    img = Image.new("RGBA", (TEX, TEX))
    px = img.load()
    ox, oy = uv_origin
    grain = [rnd.randint(-10, 10) for _ in range(TEX)]
    for j in range(TEX):
        for i in range(TEX):
            x, y = ox + (i + 0.5) / PX, oy - (j + 0.5) / PX
            c = base
            if second:
                r = math.hypot((x - cx) / rx, (y - cy) / ry)
                t = max(0.0, min(1.0, (r - 0.45) / 0.55))
                c = _mix(base, second, t ** 1.4)
            n = 0
            if natural:
                n = grain[i] + int(4 * math.sin(j * 0.25 + i * 0.05))
            elif metallic:
                n = rnd.randint(-14, 14) if rnd.random() < 0.3 else 0
            else:
                n = int(6 * (1 - (j / TEX))) - 3   # 轻微的上亮下暗，增加立体感
            px[i, j] = tuple(max(0, min(255, v + n)) for v in c) + (255,)
    return img


def _avg_rgb(img):
    px = list(img.getdata())
    return tuple(sum(p[i] for p in px) // len(px) for i in range(3))


def solid(rgb, size=16, amp=4, seed=1):
    rnd = random.Random(seed)
    img = Image.new("RGBA", (size, size))
    px = img.load()
    for j in range(size):
        for i in range(size):
            n = rnd.randint(-amp, amp)
            px[i, j] = tuple(max(0, min(255, v + n)) for v in rgb) + (255,)
    return img


def paint_guard(rgb):
    if rgb == (90, 40, 20):   # 玳瑁
        img = Image.new("RGBA", (64, 64), (70, 30, 14, 255))
        px = img.load()
        for j in range(64):
            for i in range(64):
                v = math.sin(i * 0.35 + math.sin(j * 0.2) * 2.5) + math.sin(j * 0.27 - i * 0.1)
                if v > 0.9:
                    px[i, j] = (150, 78, 26, 255)
                elif v > 0.2:
                    px[i, j] = (98, 44, 18, 255)
        return img
    return solid(rgb, 64, 3, seed=7)


def paint_fretboard(wood, scale_units, length_units, inlay, width_px=24):
    """指板（上弦枕在 v=0，向下延伸）：品丝按十二平均律，品位标记按类型。"""
    img = Image.new("RGBA", (256, 256), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    w = width_px
    d.rectangle([0, 0, w - 1, int(length_units * 16)], fill=WOOD[wood] + (255,))
    dot = (238, 232, 214, 255) if wood not in ("maple", "roasted_maple") else (30, 26, 24, 255)
    prev = 0.0
    for n in range(1, 25):
        pos = scale_units * (1 - 2 ** (-n / 12))
        if pos > length_units:
            break
        y = pos * 16
        d.line([0, y, w, y], fill=(205, 205, 210, 255), width=1)
        mid = (prev + pos) / 2 * 16
        if n in (3, 5, 7, 9, 15, 17, 19, 21) or n == 12:
            if inlay == "dots":
                if n == 12:
                    for xx in (w * 0.3, w * 0.7):
                        d.ellipse([xx - 2, mid - 2, xx + 2, mid + 2], fill=dot)
                else:
                    d.ellipse([w / 2 - 2, mid - 2, w / 2 + 2, mid + 2], fill=dot)
            elif inlay in ("trapezoid", "blocks", "sharkfin", "crown", "birds", "vine"):
                h = (pos - prev) * 16 * 0.55
                if inlay == "trapezoid":
                    d.polygon([(4, mid - h / 2), (w - 4, mid - h / 2 + 1), (w - 4, mid + h / 2 - 1), (4, mid + h / 2)], fill=(236, 230, 210, 255))
                elif inlay == "sharkfin":
                    d.polygon([(3, mid + h / 2), (w - 3, mid - h / 2), (w - 3, mid + h / 2)], fill=(236, 236, 236, 255))
                else:
                    d.rectangle([4, mid - h / 2, w - 4, mid + h / 2], fill=(236, 230, 210, 255))
        prev = pos
    return img


INLINE_HEADS = {"fendrix_s", "fendrix_t", "fendrix_offset", "explorer_hs", "pointy", "jaxon_pointy", "yamahaa", "mjolnyr_pixel", "gilmoore_modern_t"}

# 各品牌琴头的设计语言：面板颜色、logo 字体与摆放（along = 顺着琴头长度方向；across = 横排）、位置与大小、附加图案
# 琴头镶嵌：照维基共享实物照片描的轮廓（装饰图形），坐标是相对琴头宽、琴头长的比例（x 以中线为 0，y 从上弦枕起）
#   皇冠：1960 Gibson ES-335TD 照片（按弦柱间距定比例）；分菱：Gibson LP Custom 正面琴头照片（按琴头宽 89 mm）
INLAY_SHAPES = {
    # 皇冠按实物只有约 4×7 个细节像素，三个尖出不来：以中心 (0, 0.61) 放大 1.5 倍（缩小后认不出的特征单独加大）
    "crown": [[(round(x * 1.5, 3), round(0.61 + (y - 0.61) * 1.5, 3)) for x, y in
               [(0.0, 0.698), (0.04, 0.659), (0.105, 0.675), (0.089, 0.616), (0.121, 0.585), (0.0, 0.522),
                (-0.121, 0.585), (-0.089, 0.616), (-0.113, 0.675), (-0.04, 0.659)]]],
    "split_diamond": [[(-0.038, 0.844), (-0.043, 0.666), (-0.153, 0.666)],
                      [(0.045, 0.844), (0.036, 0.672), (0.173, 0.625)],
                      [(-0.171, 0.658), (0.178, 0.603), (0.16, 0.551), (-0.181, 0.584)],
                      [(-0.181, 0.575), (-0.061, 0.54), (-0.038, 0.365)],
                      [(0.021, 0.545), (0.127, 0.531), (0.021, 0.377)]],
}
# 手写体风格的品牌（首字母大写 + 小写）；其余用直立大写
SCRIPT_BRANDS = {"fendrix", "gibsen", "gilmoore", "gretch", "rickenbaker", "prz", "jaxon", "marlowe"}

HEAD_STYLE = {
    "fendrix": {"face": "neck", "font": ["SnellRoundhand.ttc", "Snell Roundhand.ttc", "Brush Script.ttf"], "orient": "along",
                "pos": 0.7, "size": 0.12, "logo": (20, 18, 16), "sub": True},
    "gibsen": {"face": (18, 16, 15), "font": ["Georgia Bold Italic.ttf"], "orient": "across", "pos": 0.84, "size": 0.10,
               "logo": (232, 214, 170)},
    "ibanex": {"face": "body", "font": ["Futura.ttc", "Arial Bold.ttf"], "orient": "along", "pos": 0.55, "size": 0.18,
               "logo": None},
    "prz": {"face": (40, 26, 18), "font": ["SnellRoundhand.ttc", "Snell Roundhand.ttc"], "orient": "across", "pos": 0.8,
            "size": 0.16, "logo": (220, 210, 190), "emblem": "eagle"},
    "esb": {"face": (18, 18, 20), "font": ["Arial Black.ttf", "Arial Bold.ttf"], "orient": "across", "pos": 0.8, "size": 0.14,
            "logo": (230, 230, 230)},
    "jaxon": {"face": "body", "font": ["Arial Black.ttf"], "orient": "along", "pos": 0.55, "size": 0.18, "logo": (200, 200, 206)},
    "gretch": {"face": (18, 16, 16), "font": ["Georgia Bold.ttf"], "orient": "across", "pos": 0.72, "size": 0.14,
               "logo": (214, 176, 80), "emblem": "falcon"},
    "rickenbaker": {"face": "body", "font": ["Georgia Bold Italic.ttf"], "orient": "across", "pos": 0.6, "size": 0.14,
                    "logo": (240, 240, 236)},
    "yamahaa": {"face": "neck", "font": ["Futura.ttc", "Arial Bold.ttf"], "orient": "along", "pos": 0.6, "size": 0.16,
                "logo": (24, 22, 20), "emblem": "forks"},
    "mjolnyr": {"face": "body", "font": None, "orient": "pixel", "pos": 0.6, "size": 0.3, "logo": None},
    "gilmoore": {"face": (22, 22, 24), "font": ["SnellRoundhand.ttc", "Snell Roundhand.ttc", "Georgia Bold Italic.ttf"],
                 "orient": "along", "pos": 0.66, "size": 0.12, "logo": (238, 230, 205), "sub": True},
    "marlowe": {"face": (20, 18, 16), "font": ["Georgia Bold.ttf"], "orient": "across", "pos": 0.82, "size": 0.12,
                "logo": (225, 200, 130)},
    "talon": {"face": (36, 22, 16), "font": ["Futura.ttc"], "orient": "across", "pos": 0.82, "size": 0.12, "logo": (230, 225, 215),
              "emblem": "shell"},
}


# 同品牌不同型号的琴头镶嵌不一样（照实物）：LP 标准只有丝印，Custom 是分裂菱形，SG/ES/J-200 是皇冠
MODEL_EMBLEM = {"lespole_std": "script_model", "lespole_custom": "split_diamond", "sj": "crown", "es353": "crown",
                "gj200": "crown", "exploder": None, "flyingvee": None}


def _lum(rgb):
    return 0.3 * rgb[0] + 0.59 * rgb[1] + 0.11 * rgb[2]


def paint_headstock(m, color, hname, hpoly, origin, neck_rgb):
    """琴头正面：按品牌的设计语言画面板、logo（小而有造型）与附加图案。贴图每单位 HEAD_PX 像素。"""
    st = HEAD_STYLE.get(m["brand"]["en_us"].lower(), HEAD_STYLE["fendrix"])
    face = neck_rgb if st["face"] == "neck" else _rgb(color["rgb"]) if st["face"] == "body" else st["face"]
    size = 16 * HEAD_PX
    img = Image.new("RGBA", (size, size), face + (255,))
    d = ImageDraw.Draw(img)
    ox, oy = origin
    xs = [p[0] for p in hpoly]
    ys = [p[1] for p in hpoly]
    # 琴头在贴图上的像素范围（u = x − ox，v = oy − y）
    x0, x1 = (min(xs) - ox) * HEAD_PX, (max(xs) - ox) * HEAD_PX
    y_top, y_nut = 0, (max(ys) - min(ys)) * HEAD_PX
    hlen, hwid = y_nut - y_top, x1 - x0
    logo_rgb = st["logo"] or ((245, 245, 242) if _lum(face) < 110 else (18, 18, 20))
    brand = m["brand"]["en_us"]
    cy = y_nut - hlen * st["pos"]          # logo 中心（从上弦枕往琴头方向）
    if st["orient"] == "pixel":
        # 像素 logo：用小方块拼出品牌首字母，外框一圈
        cell = max(3, int(hwid / 10))
        glyph = ["1...1", "11.11", "1.1.1", "1...1", "1...1"]
        gx = (x0 + x1) / 2 - 2.5 * cell
        for r, row in enumerate(glyph):
            for c, ch in enumerate(row):
                if ch == "1":
                    d.rectangle([gx + c * cell, cy + r * cell, gx + (c + 1) * cell - 1, cy + (r + 1) * cell - 1], fill=logo_rgb + (255,))
        return img
    fsize = max(10, int(hlen * st["size"] if st["orient"] == "along" else hwid * st["size"] * 1.6))
    f = _font(st["font"], fsize)
    tw = Image.new("RGBA", (int(hlen), int(fsize * 1.6)), (0, 0, 0, 0))
    td = ImageDraw.Draw(tw)
    bb = td.textbbox((0, 0), brand, font=f)
    tx = (tw.width - (bb[2] - bb[0])) / 2 - bb[0]
    td.text((tx, (tw.height - (bb[3] - bb[1])) / 2 - bb[1]), brand, font=f, fill=logo_rgb + (255,))
    if st.get("sub"):
        sf = _font(["Arial.ttf"], max(6, fsize // 4))
        sub = m["model"]["en_us"].upper()
        sb = td.textbbox((0, 0), sub, font=sf)
        td.text((tx + (bb[2] - bb[0]) * 0.55, (tw.height + (bb[3] - bb[1])) / 2 - 1), sub, font=sf, fill=logo_rgb + (255,))
    if st["orient"] == "along":
        rot = tw.rotate(90, expand=True)
        img.alpha_composite(rot, (int((x0 + x1) / 2 - rot.width / 2), int(cy - rot.height / 2)))
    else:
        tw2 = tw.crop(tw.getbbox()) if tw.getbbox() else tw
        if tw2.width > hwid * 0.8:
            tw2 = tw2.resize((int(hwid * 0.8), max(1, int(tw2.height * hwid * 0.8 / tw2.width))), Image.LANCZOS)
        img.alpha_composite(tw2, (int((x0 + x1) / 2 - tw2.width / 2), int(cy - tw2.height / 2)))
    em = MODEL_EMBLEM.get(m["id"], st.get("emblem"))
    ec = (x0 + x1) / 2
    ey = cy + hlen * 0.17
    if em == "crown":       # 三尖皇冠镶嵌
        w = hwid * 0.16
        pts = [(ec - w, ey + w * 0.5), (ec - w, ey - w * 0.2), (ec - w * 0.5, ey + w * 0.1), (ec, ey - w * 0.55),
               (ec + w * 0.5, ey + w * 0.1), (ec + w, ey - w * 0.2), (ec + w, ey + w * 0.5)]
        d.polygon(pts, fill=(236, 226, 200, 255))
    elif em == "split_diamond":   # 左右两半、中间断开的菱形
        w = hwid * 0.2
        g = w * 0.12
        for sgn in (-1, 1):
            d.polygon([(ec + sgn * g, ey - w * 0.55), (ec + sgn * w, ey), (ec + sgn * g, ey + w * 0.55),
                       (ec + sgn * w * 0.45, ey)], fill=(236, 226, 200, 255))
    elif em == "script_model":    # 丝印的小字型号
        sf = _font(["SnellRoundhand.ttc", "Snell Roundhand.ttc", "Georgia Italic.ttf"], max(8, int(hwid * 0.09)))
        txt = "Les Pole Model"
        bb = d.textbbox((0, 0), txt, font=sf)
        d.text((ec - (bb[2] - bb[0]) / 2 - bb[0], ey - hlen * 0.08), txt, font=sf, fill=(232, 214, 170, 255))
    elif em == "flowerpot":   # 花瓶形镶嵌
        w = hwid * 0.12
        d.polygon([(ec - w, ey + w), (ec + w, ey + w), (ec + w * 0.6, ey + w * 2.2), (ec - w * 0.6, ey + w * 2.2)], fill=(236, 226, 200, 255))
        d.ellipse([ec - w * 1.6, ey - w * 0.8, ec - w * 0.2, ey + w * 0.8], fill=(236, 226, 200, 255))
        d.ellipse([ec + w * 0.2, ey - w * 0.8, ec + w * 1.6, ey + w * 0.8], fill=(236, 226, 200, 255))
    elif em == "eagle":
        w = hwid * 0.18
        d.polygon([(ec - w, ey), (ec, ey + w * 0.6), (ec + w, ey), (ec, ey + w * 0.25)], fill=(220, 210, 190, 255))
    elif em == "falcon":
        w = hwid * 0.2
        d.polygon([(ec - w, ey + w * 0.5), (ec, ey - w * 0.4), (ec + w, ey + w * 0.5), (ec, ey + w * 0.1)], fill=(214, 176, 80, 255))
    elif em == "shell":
        w = hwid * 0.08
        d.polygon([(ec, ey - w * 1.5), (ec + w, ey), (ec, ey + w * 1.5), (ec - w, ey)], fill=(110, 190, 180, 255))
    elif em == "forks":   # 三支交叉的音叉
        w = hwid * 0.14
        for a in (0, 60, 120):
            r = math.radians(a)
            d.line([ec - w * math.cos(r), ey - w * math.sin(r), ec + w * math.cos(r), ey + w * math.sin(r)], fill=logo_rgb + (255,), width=2)
        d.ellipse([ec - w * 1.1, ey - w * 1.1, ec + w * 1.1, ey + w * 1.1], outline=logo_rgb + (255,), width=2)
    return img


def paint_head(face_rgb, brand, w_units, h_units, logo_rgb, script=False):
    img = Image.new("RGBA", (TEX, TEX), face_rgb + (255,))
    d = ImageDraw.Draw(img)
    size = max(8, int(min(w_units * PX * 0.5, 14)))
    f = _font(["Georgia Bold Italic.ttf", "Snell Roundhand.ttc"] if script else ["Futura.ttc", "Arial Bold.ttf"], size)
    txt = Image.new("RGBA", (int(h_units * PX), int(w_units * PX)), (0, 0, 0, 0))
    td = ImageDraw.Draw(txt)
    bb = td.textbbox((0, 0), brand, font=f)
    td.text(((txt.width - (bb[2] - bb[0])) / 2 - bb[0], (txt.height - (bb[3] - bb[1])) / 2 - bb[1]), brand, font=f, fill=logo_rgb + (255,))
    img.alpha_composite(txt.rotate(90, expand=True), (0, 0))
    return img


def paint_knob(rgb):
    """旋钮顶面：深色外圈（裙边阴影）+ 顶面 + 指示线，放在同色护板上也看得清。"""
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    dark = tuple(int(v * 0.55) for v in rgb)
    d.ellipse([0, 0, 15, 15], fill=dark + (255,))
    d.ellipse([2, 2, 13, 13], fill=rgb + (255,))
    d.line([8, 3, 8, 7], fill=dark + (255,), width=1)
    return img


def paint_pickup(kind, cover):
    img = Image.new("RGBA", (32, 32), cover + (255,))
    d = ImageDraw.Draw(img)
    pole = (210, 210, 214, 255) if cover != (210, 210, 214) else (120, 120, 124, 255)
    if _lum(cover) > 150:   # 浅色罩子加一圈暗边，放在白护板上也能分出来
        pole = (150, 150, 150, 255)
        d.rectangle([0, 0, 31, 31], outline=tuple(int(v * 0.7) for v in cover) + (255,), width=2)
    rows = 2 if kind == "H" else 1
    for r in range(rows):
        for k in range(6):
            x = 3 + k * 4.5
            y = 8 + r * 12 if rows == 2 else 14
            d.ellipse([x, y, x + 2.4, y + 2.4], fill=pole)
    return img


def strings_tex():
    img = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for i in range(6):
        x = 5 + i * 10.6
        d.line([x, 0, x, 64], fill=(215, 215, 222, 255), width=1 if i < 3 else 2)
    return img


# ------------------------------------------------------------------ 模型
GUARD_MM = {
    # 照片抠图实测（Strat 白色 11 孔护板、Tele 黑色单层护板）；LP 照片无护板，按实物尺寸（约 190×76 mm 泪滴形）
    "s_type": [(-45, 352), (-35, 352), (-25, 345), (-25, 316), (-12, 313), (14, 313), (28, 316), (30, 329), (37, 329),
               (48, 324), (57, 322), (71, 322), (81, 324), (94, 330), (105, 340), (109, 346), (115, 361), (117, 379),
               (121, 386), (126, 388), (134, 386), (141, 376), (144, 367), (146, 353), (142, 325), (133, 299), (121, 272),
               (118, 250), (120, 236), (126, 215), (136, 193), (146, 172), (151, 155), (155, 135), (156, 116), (154, 104),
               (148, 99), (139, 100), (103, 125), (88, 132), (70, 135), (55, 135), (55, 129), (48, 130), (48, 146),
               (-28, 147), (-32, 143), (-32, 134), (-46, 136), (-55, 141), (-61, 149), (-65, 159), (-67, 170), (-68, 184),
               (-67, 193), (-63, 208), (-46, 252), (-41, 282), (-42, 310), (-46, 328), (-49, 342)],
    "t_type": [(113, 387), (122, 386), (129, 376), (133, 362), (133, 342), (129, 320), (113, 280), (106, 256), (108, 233),
               (118, 200), (-80, 198), (-83, 202), (-87, 219), (-88, 251), (-83, 283), (-73, 320), (-61, 342), (-52, 355),
               (-44, 362), (-30, 367), (-30, 324), (-27, 320), (27, 320), (30, 328), (39, 321), (54, 319), (71, 325),
               (84, 335), (94, 352), (103, 381), (108, 386)],
    # Jaguar（照片描）：左上角金属板压在护板上；Jazzmaster（照片描，上半部按 Jaguar 琴身对齐）
    "offset_jg": [(27, 369), (47, 373), (77, 367), (105, 358), (128, 355), (137, 341), (134, 312), (122, 274), (111, 240),
                  (105, 210), (70, 205), (56, 210), (-45, 205), (-54, 228), (-65, 262), (-77, 291), (-56, 297), (-56, 401),
                  (-47, 410), (-28, 386), (-27, 352), (27, 352)],
    "offset_jm": [(28, 350), (74, 346), (112, 346), (122, 341), (129, 323), (125, 295), (116, 273), (109, 255), (106, 236),
                  (108, 215), (121, 199), (137, 164), (157, 124), (164, 108), (158, 100), (147, 104), (121, 128), (95, 150),
                  (75, 167), (60, 177), (-50, 177), (-57, 199), (-60, 226), (-65, 252), (-72, 279), (-82, 306), (-92, 338),
                  (-99, 366), (-102, 387), (-99, 399), (-88, 402), (-28, 399)],
    "sg": [(-26, 406), (-14, 407), (25, 406), (36, 404), (54, 382), (70, 373), (81, 373), (92, 378), (99, 386), (104, 399),
           (113, 368), (115, 348), (112, 324), (99, 279), (99, 262), (105, 241), (116, 224), (106, 215), (89, 206), (72, 218),
           (52, 233), (31, 239), (-43, 239), (-38, 262), (-38, 282), (-41, 339), (-42, 354), (-38, 373), (-26, 391)],
    "es_semi": [(29, 428), (48, 423), (65, 411), (73, 393), (79, 363), (96, 323), (113, 291), (115, 271), (108, 255),
                (94, 251), (67, 261), (47, 263), (47, 309), (29, 309), (29, 371), (47, 371), (47, 405), (29, 405)],
    "explorer": [(-25, 424), (-27, 283), (80, 287), (171, 531), (107, 489), (52, 478), (41, 466), (41, 424)],
    "flying_v": [(-54, 473), (54, 473), (174, 113), (150, 105), (52, 189), (0, 235), (-52, 189), (-150, 105), (-174, 113)],
    "rick": [(29, 326), (44, 326), (74, 306), (108, 270), (137, 230), (157, 191), (168, 147), (165, 108), (147, 74),
             (108, 46), (83, 69), (64, 103), (52, 147), (48, 186), (48, 230), (29, 245)],
    "falcon": [(30, 433), (40, 424), (65, 416), (78, 404), (85, 379), (92, 349), (110, 314), (122, 284), (127, 259),
               (122, 239), (110, 224), (95, 222), (75, 232), (52, 244), (52, 330), (30, 340), (30, 380), (30, 410)],
    # 马丁式泪滴护板：贴着音孔右下
    "d_type": [(48, 404), (65, 402), (90, 385), (110, 355), (122, 310), (127, 265), (118, 240), (95, 234), (60, 237),
               (42, 250), (33, 275), (35, 310), (55, 318), (68, 345), (65, 380)],
    "ga_cut": [(28, 408), (46, 401), (60, 384), (66, 362), (64, 335), (66, 308), (84, 275), (97, 248), (93, 230),
               (65, 236), (28, 239), (8, 252), (6, 282), (18, 292), (40, 304), (58, 324), (62, 356), (52, 386), (36, 400)],
    "lp": [(46, 346), (54, 345), (59, 335), (66, 310), (74, 280), (85, 248), (100, 219), (108, 207), (109, 200), (106, 194), (100, 191), (90, 191), (47, 195)],
}
GUARD_MM["pacifica"] = [(x * 0.98, y * 0.98) for x, y in GUARD_MM["s_type"]]   # Pacifica 112 的护板与 Strat 同类
GUARD_DEFAULT = {"lp": CREAM, "es_semi": (25, 25, 25), "falcon": METAL["gold"]}
# 琴身上的 f 孔（折线，毫米）：沿线的格子画成深色
FHOLES_MM = {
    "falcon": [[(66, 300), (80, 306), (93, 285), (98, 235), (110, 170), (130, 146), (144, 156)],
               [(-66, 300), (-80, 306), (-93, 285), (-98, 235), (-110, 170), (-130, 146), (-144, 156)]],
    "rick": [[(-70, 276), (-100, 235), (-124, 185), (-144, 128)]],
    "es_semi": [[(74, 290), (88, 294), (99, 275), (104, 235), (116, 180), (136, 156), (150, 164)],
                [(-74, 290), (-88, 294), (-99, 275), (-104, 235), (-116, 180), (-136, 156), (-150, 164)]],
}
# 人体工学切削（毫米多边形）：front = 正面小臂切角，back = 背面腹部切角；落在里面的格子薄一格。"ring" = 整圈边缘倒角（SG）
_STRAT_CUT = {"front": [[(-230, 40), (-118, 60), (-112, 150), (-118, 260), (-230, 260)]],
              "back": [[(-230, 290), (-75, 300), (-65, 380), (-75, 520), (-230, 520)]]}
CONTOURS = {
    "s_type": _STRAT_CUT, "superstrat": _STRAT_CUT, "soloist": _STRAT_CUT, "pacifica": _STRAT_CUT,
    "offset_jg": {"front": [[(-230, 30), (-125, 40), (-120, 200), (-230, 200)]],
                  "back": [[(-230, 250), (-85, 260), (-80, 500), (-230, 500)]]},
    "offset_jm": {"front": [[(-230, 30), (-125, 40), (-120, 200), (-230, 200)]],
                  "back": [[(-230, 250), (-85, 260), (-80, 500), (-230, 500)]]},
    "pr24": {"front": [[(-230, 30), (-120, 50), (-115, 190), (-230, 190)]]},
    # 现代 Tele（含 Gilmore Modern-T Eco）：小臂切角 + 腹部切角
    "t_type": {"front": [[(-230, 40), (-128, 50), (-124, 170), (-230, 170)]],
               "back": [[(-230, 280), (-80, 290), (-75, 420), (-230, 420)]]},
    "sg": {"ring": True},
}
# 背面的板（毫米矩形 x0, y0, x1, y1；"hw" = 五金色金属板，"guard" = 护板色塑料盖板，"dots" = 穿弦孔一排）
_NECKPLATE = ("hw", (-32, -1, 32, -1))       # y 由琴颈槽口推算：槽口往下 10–60 mm
# 第三项 "bridge"：y 是相对琴桥弦鞍的毫米偏移（盖板在琴桥正后方）。
#   Strat 摇把盖板约 152×86 mm：尾端在弦鞍后约 30 mm，往琴颈方向伸 120 mm；Tele 穿弦孔一排在弦鞍后约 25 mm。
BACK_PLATES = {
    "s_type": [_NECKPLATE, ("guard", (-43, -30, 43, 122), "bridge")],
    "superstrat": [_NECKPLATE, ("dark", (-40, -30, 40, 110), "bridge")],
    "pacifica": [_NECKPLATE, ("guard", (-43, -30, 43, 122), "bridge")],
    "t_type": [_NECKPLATE, ("dots", (-26, -30, 26, -20), "bridge")],
    "offset_jg": [_NECKPLATE], "offset_jm": [_NECKPLATE],
}
# 画在琴身正面上的金属板（五金色）：控制板、摇把底板
PLATES_MM = {
    "offset_jg": [[(-108, 427), (-65, 415), (-54, 399), (-54, 302), (-65, 297), (-103, 308)],
                  [(79, 338), (117, 338), (117, 271), (79, 271)],
                  [(56, 183), (105, 211), (142, 183), (147, 108), (124, 103)],
                  [(-47, 127), (-38, 145), (41, 145), (51, 127), (51, 63), (-47, 63)]],
    "offset_jm": [[(-44, 127), (-36, 144), (44, 144), (52, 127), (52, 47), (-44, 47)]],
}


def _edge_x(poly, y, side):
    """多边形在高度 y 处最左（side=-1）或最右（side=1）的边界 x。"""
    xs = []
    n = len(poly)
    for i in range(n):
        (x0, y0), (x1, y1) = poly[i], poly[(i + 1) % n]
        if (y0 > y) != (y1 > y):
            xs.append(x0 + (x1 - x0) * (y - y0) / (y1 - y0))
    if not xs:
        return 8.0
    return min(xs) if side < 0 else max(xs)


def build_hd(m, color):
    """旧的高精度版本（已弃用：比玩家皮肤精细 8–32 倍，和方块世界不协调）。"""
    body_name = m["body"]
    meta = O.BODY_META[body_name]
    T = meta["thickness"]
    z0, z1 = 8 - T / 2, 8 + T / 2
    hw = METAL[hardware(m)]
    poly = [mm(x, y) for x, y in O.body(body_name)]
    xs = [p[0] for p in poly]
    uv_origin = (min(xs) - 0.5, 16.0)    # 琴身正面贴图：u = x − ox，v = 16 − y
    els, tex = [], {}

    natural = color["id"] in ("natural", "butterscotch", "mapleglo", "honey_burst")
    metallic = color["id"] in ("goldtop",)
    tex["body"] = paint_body(color, poly, uv_origin, natural, metallic)
    edge_rgb = _rgb(color.get("second")) or tuple(max(0, v - 25) for v in color["rgb"])
    tex["edge"] = solid(edge_rgb, 16, 3, 2)
    binding = "binding" in _en(m, "body").lower() or body_name == "lp"
    tex["bevel_side"] = solid(CREAM, 16, 2, 3) if binding else tex["edge"]

    # 琴身：主体 + 正面一层内缩倒角
    els += boxes_from_poly(poly, z0, z1 - 0.25, "body", "edge", uv_origin, cell=BODY_CELL)
    els += boxes_from_poly(poly, z1 - 0.25, z1, "body", "bevel_side", uv_origin, inset_n=2, cell=BODY_CELL)

    # 护板
    guard_rgb = _rgb(color.get("guard")) or GUARD_DEFAULT.get(body_name)
    gz = z1
    if guard_rgb and body_name in GUARD_MM:
        tex["guard"] = paint_guard(guard_rgb)
        gpoly = [mm(x, y) for x, y in GUARD_MM[body_name]]
        els += boxes_from_poly(gpoly, z1, z1 + 0.1, "guard", "guard", uv_origin, cell=BODY_CELL)
        gz = z1 + 0.1

    # 拾音器（从琴桥到琴颈）
    by = meta["bridge_y_mm"]
    layout = pickup_layout(m)
    offsets = {"SSS": [40, 99, 159], "SS": [45, 155], "HH": [42, 146], "HSS": [40, 99, 159], "HSH": [40, 99, 159],
               "HS": [42, 155], "SH": [45, 155]}.get(layout, [40, 165][:len(layout)])
    cover = (236, 232, 214) if hardware(m) in ("chrome", "nickel") and layout.count("S") == len(layout) else (25, 25, 27)
    if hardware(m) == "gold" and "H" in layout:
        cover = METAL["gold"]
    s_cover = METAL["gold"] if hardware(m) == "gold" else (cover if layout.count("S") == len(layout) else (25, 25, 27))
    tex["pickup_S"] = paint_pickup("S", s_cover)
    tex["pickup_H"] = paint_pickup("H", cover)
    tele = body_name in ("t_type", "stage_t")
    if tele:
        tex["pickup_chrome"] = solid(METAL["chrome"] if hardware(m) != "gold" else METAL["gold"], 16, 3, 12)
    for idx, (kind, off) in enumerate(zip(layout, offsets)):
        x, y = mm(0, by + off)
        if tele and kind == "S" and idx == len(layout) - 1:
            # Tele 琴颈单线圈是整块金属罩，看不到极柱
            els.append(box(x - 0.98, y - 0.32, gz, x + 0.98, y + 0.32, gz + 0.3, "pickup_chrome", "pickup_chrome", name="neck_cover"))
            continue
        hw_w, hw_h = (1.1, 0.42) if kind == "H" else (1.18, 0.3)
        els.append(box(x - hw_w, y - hw_h, gz, x + hw_w, y + hw_h, gz + 0.28, "pickup_" + kind, "pickup_" + kind,
                       front_uv=[0, 0, 16, 16]))

    # 琴桥
    tex["metal"] = solid(hw, 16, 6, 4)
    bx, byu = mm(0, by)
    bridge = meta["bridge"]
    if bridge == "tele":
        els.append(box(bx - 1.2, byu - 0.9, z1, bx + 1.2, byu + 1.7, z1 + 0.12, "metal", name="bridge_plate"))
        els.append(box(bx - 1.05, byu - 0.15, z1 + 0.12, bx + 1.05, byu + 0.15, z1 + 0.4, "metal", name="saddles"))
    elif bridge == "tom":
        els.append(box(bx - 1.15, byu - 0.12, z1, bx + 1.15, byu + 0.12, z1 + 0.45, "metal", name="tom"))
        sx, sy = mm(0, by - 40)
        els.append(box(sx - 1.25, sy - 0.15, z1, sx + 1.25, sy + 0.15, z1 + 0.4, "metal", name="stopbar"))
    else:
        els.append(box(bx - 1.1, byu - 0.35, gz, bx + 1.1, byu + 0.55, gz + 0.14, "metal", name="trem"))
        els.append(box(bx - 1.0, byu - 0.1, gz + 0.14, bx + 1.0, byu + 0.12, gz + 0.36, "metal", name="saddles"))

    # 旋钮与开关
    tex["knob"] = solid(hw if hardware(m) != "chrome" else (236, 232, 214) if body_name in ("s_type", "superstrat") else METAL["chrome"], 16, 3, 5)
    knob_mm = meta["knobs_mm"]
    if body_name in ("t_type", "stage_t"):
        # 控制板：实测从 y≈58 到 y≈199、宽约 25 mm，几乎平行于琴弦
        cx0, cy0 = mm(80 - 12.5, 58)
        cx1, cy1 = mm(80 + 12.5, 199)
        els.append(box(cx0, cy0, z1, cx1, cy1, z1 + 0.08, "metal", name="control_plate"))
    for kx, ky in knob_mm:
        x, y = mm(kx, ky)
        els.append(box(x - 0.36, y - 0.36, gz, x + 0.36, y + 0.36, gz + 0.38, "knob_top", "knob", front_uv=[0, 0, 16, 16],
                       name="knob"))
    # LP 系列：琥珀色礼帽旋钮（金属五金时）
    knob_rgb = (190, 140, 60) if body_name in ("lp", "es_semi", "sg") and hardware(m) != "gold" else _avg_rgb(tex["knob"])
    tex["knob_top"] = paint_knob(knob_rgb)
    sw = meta["switch_mm"]
    if meta["switch"] == "toggle":
        x, y = mm(*sw)
        els.append(box(x - 0.08, y - 0.08, z1, x + 0.08, y + 0.08, z1 + 0.6, "metal", name="toggle"))
    elif meta["switch"] == "blade":
        x, y = mm(*sw)
        tex["slot"] = solid((20, 20, 22), 16, 2, 11)
        els.append(box(x - 0.08, y - 0.4, gz, x + 0.08, y + 0.4, gz + 0.02, "slot", name="switch_slot"))
        els.append(box(x - 0.1, y - 0.16, gz, x + 0.1, y + 0.16, gz + 0.3, "knob", name="switch"))

    # 琴颈 + 指板（上弦枕到琴颈根部，分三段收窄）
    scale_u = meta["scale_mm"] / U
    nut_y = (by + meta["scale_mm"]) / U
    heel_y = (meta["neck_y_mm"] - 70) / U
    fb_end_y = (by + meta["scale_mm"] * 2 ** (-22 / 12)) / U    # 第 22 品
    wood = fretboard_wood(m)
    neck_rgb = WOOD["maple"] if wood in ("maple", "rosewood") and body_name != "lp" else (
        WOOD["roasted_maple"] if wood == "roasted_maple" else (120, 62, 36))
    tex["neck"] = solid(neck_rgb, 16, 5, 6)
    fb_len = nut_y - fb_end_y
    tex["fretboard"] = paint_fretboard(wood, scale_u, fb_len + 0.2, inlays(m))
    segs = 3
    for k in range(segs):
        ya, yb = heel_y + (nut_y - heel_y) * k / segs, heel_y + (nut_y - heel_y) * (k + 1) / segs
        w = (56 - 14 * (k + 0.5) / segs) / U / 2
        els.append(box(8 - w, ya, z1 - 0.55, 8 + w, yb, z1 + 0.05, "neck", name="neck"))
    fb_top = z1 + 0.3
    for k in range(segs):
        ya, yb = fb_end_y + fb_len * k / segs, fb_end_y + fb_len * (k + 1) / segs
        w = (56 - 14 * (k + 0.5) / segs) / U / 2
        v0, v1 = (nut_y - yb) , (nut_y - ya)
        els.append(box(8 - w, ya, z1 + 0.05, 8 + w, yb, fb_top, "fretboard", "neck",
                       front_uv=_uv(0, v0, 1.5, v1), name="fretboard"))
    tex["nut"] = solid(CREAM, 16, 2, 8)
    els.append(box(8 - 0.62, nut_y - 0.08, z1 - 0.1, 8 + 0.62, nut_y + 0.08, fb_top + 0.12, "nut", name="nut"))

    # 琴头
    hname = O.headstock_for(m)
    hpoly = [(8 + x / U, nut_y + y / U) for x, y in O.headstock(hname)]
    hx = [p[0] for p in hpoly]
    hy = [p[1] for p in hpoly]
    head_origin = (min(hx), max(hy))
    tex["head"] = paint_headstock(m, color, hname, hpoly, head_origin, neck_rgb)
    tex["head_back"] = solid(neck_rgb, 16, 4, 9)
    hz0, hz1 = z1 - 0.5, z1
    els += boxes_from_poly(hpoly, hz0, hz1, "head", "head_back", (head_origin[0], head_origin[1]), back="head_back", cell=HEAD_CELL)
    # 弦钮：单排在低音侧，或 3+3
    tex["tuner"] = solid(hw, 16, 6, 10)
    if hname in INLINE_HEADS:
        for k in range(6):
            ty = nut_y + (max(hy) - nut_y) * (0.22 + k * 0.128)
            lx = _edge_x(hpoly, ty, -1)
            els.append(box(lx + 0.3, ty - 0.1, hz1, lx + 0.55, ty + 0.1, hz1 + 0.35, "tuner", name="post"))
            els.append(box(lx - 0.45, ty - 0.18, hz0 + 0.05, lx + 0.05, ty + 0.18, hz0 + 0.3, "tuner", name="button"))
    else:
        for side in (-1, 1):
            for k in range(3):
                ty = nut_y + (max(hy) - nut_y) * (0.3 + k * 0.22)
                edge = _edge_x(hpoly, ty, side) - side * 0.35
                els.append(box(edge - 0.12, ty - 0.12, hz1, edge + 0.12, ty + 0.12, hz1 + 0.35, "tuner", name="post"))
                bx0 = edge + side * 0.25
                els.append(box(min(bx0, bx0 + side * 0.5), ty - 0.2, hz0 + 0.05, max(bx0, bx0 + side * 0.5), ty + 0.2, hz0 + 0.3,
                               "tuner", name="button"))

    # 琴弦
    tex["strings"] = strings_tex()
    els.append({"from": [round(8 - 0.66, 4), round(byu, 4), round(fb_top + 0.18, 4)],
                "to": [round(8 + 0.66, 4), round(nut_y, 4), round(fb_top + 0.18, 4)],
                "faces": {"south": {"texture": "#strings", "uv": [0, 0, 16, 16]},
                          "north": {"texture": "#strings", "uv": [0, 0, 16, 16]}}, "name": "strings"})

    item_id = f"guitar_{m['id']}_{color['id']}"
    tex_refs = {k: f"{MOD}:item/guitar/{m['id']}/{color['id']}/{k}" for k in tex}
    tex_refs["particle"] = tex_refs["body"]
    model = {
        "render_type": "minecraft:cutout",
        "textures": tex_refs,
        "display": display(max(hy)),
        "elements": els,
    }
    return model, tex


def display(length):
    hidden = {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0, 0, 0]}
    fp = {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.85, 0.85, 0.85]}
    s = round(0.5 * 26.5 / max(20.0, length), 3)
    t = round(-1.9 * length / 26.5, 2)
    return {
        "gui": {"rotation": [0, 0, -45], "translation": [t, t, 0], "scale": [s, s, s]},
        "fixed": {"rotation": [0, 0, -45], "translation": [t, t, 0], "scale": [s, s, s]},
        # 掉在地上：接近真实大小（与手持同缩放），正面朝上平躺
        "ground": {"rotation": [-90, 0, 0], "translation": [0, 1, round(0.9 * (length / 2 - 8), 2)], "scale": [0.9, 0.9, 0.9]},
        "thirdperson_righthand": hidden, "thirdperson_lefthand": hidden,
        # 第一人称：画面里的位置由 GuitarArmPoses.GUITAR.applyForgeHandTransform 决定，这里只给缩放
        "firstperson_righthand": fp, "firstperson_lefthand": fp,
    }


VALID_ANGLES = (-45, -22.5, 0, 22.5, 45)


def validate(model):
    errs = []
    if len(model["elements"]) > MAX_ELEMENTS:
        errs.append(f"too many elements: {len(model['elements'])}")
    keys = set(model["textures"])
    for i, e in enumerate(model["elements"]):
        for v in e["from"] + e["to"]:
            if not -16 <= v <= 32:
                errs.append(f"element {i} out of range: {v}")
        for a, b in zip(e["from"], e["to"]):
            if a > b:
                errs.append(f"element {i} inverted")
        for f in e["faces"].values():
            if f["texture"][1:] not in keys:
                errs.append(f"element {i} missing texture {f['texture']}")
            if any(not 0 <= u <= 16 for u in f["uv"]):
                errs.append(f"element {i} uv out of range {f['uv']}")
        r = e.get("rotation")
        if r and r["angle"] not in VALID_ANGLES:
            errs.append(f"element {i} bad rotation {r}")
    return errs


def build(m, color):
    """当前版本：半像素 2:1（见 models/pixel.py）。"""
    from . import pixel
    return pixel.build(m, color)
