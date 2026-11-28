#!/usr/bin/env python3
"""
RiffCraft 木吉他资源生成器（只写木吉他相关的贴图和模型，不会覆盖其他资源）。

用法：python3 tools/gen_acoustic.py
复用 gen_assets.py 的工具函数；字体优先用 macOS 自带字体，找不到时回退到 gen_assets 的字体。
"""
import math
import os
import random
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_assets as G  # noqa: E402
from guitar_display import HIDDEN_THIRD_PERSON  # noqa: E402
from PIL import Image, ImageDraw  # noqa: E402

MOD = G.MOD
random.seed(1833)


def pick_font(cands, fallback):
    for p in cands:
        if os.path.exists(p):
            return p
    return fallback


SUP = "/System/Library/Fonts/Supplemental/"
F_SERIF = pick_font([SUP + "Times New Roman Bold.ttf", SUP + "Georgia Bold.ttf"], G.F_BOLD)
F_ITALIC = pick_font([SUP + "Georgia Bold Italic.ttf", SUP + "Times New Roman Bold Italic.ttf"], G.F_SCRIPT)
F_SANS = pick_font([SUP + "Arial Bold.ttf", SUP + "Trebuchet MS Bold.ttf"], G.F_BOLD)

PPU = 16  # 每单位像素（256 贴图 = 16 单位）


# ------------------------------------------------------------------ 规格

GUITARS = [
    {
        # 致敬经典 D 型大桶：云杉面板、玫瑰木背侧、玳瑁护板、黑色琴头
        "id": "guitar_md28", "brand": "Marlowe", "logo_font": "serif",
        "rows": [(0.0, 0.5, 4.4), (0.5, 1.4, 5.7), (1.4, 4.6, 6.3), (4.6, 5.8, 5.9), (5.8, 6.8, 5.5),
                 (6.8, 8.8, 5.7), (8.8, 10.2, 5.3), (10.2, 11.0, 4.3)],
        "top": "natural", "top_rgb": (226, 192, 132),
        "side_rgb": (78, 38, 26), "neck_rgb": (122, 64, 38), "head_rgb": (26, 22, 20),
        "guard": "tortoise", "guard_poly": [(9.1, 4.6), (10.9, 5.0), (11.5, 6.6), (10.9, 8.2), (9.9, 8.4), (9.5, 6.8)],
        "soundhole": (8.0, 7.6, 1.55), "rosette": [((235, 225, 200), 0.18), ((30, 26, 22), 0.12), ((235, 225, 200), 0.1)],
        "bridge": "straight", "bridge_y": 3.0, "logo_rgb": (235, 225, 200), "inlay": None, "cutaway": False,
    },
    {
        # 致敬大号 Jumbo：日落色面板、火焰枫木背侧、雕花大护板、八字胡琴桥、皇冠琴头
        "id": "guitar_gj200", "brand": "Gideon", "logo_font": "italic",
        "rows": [(0.0, 0.5, 4.6), (0.5, 1.3, 6.2), (1.3, 4.4, 7.0), (4.4, 5.4, 6.6), (5.4, 6.2, 5.4),
                 (6.2, 7.0, 4.8), (7.0, 8.6, 5.4), (8.6, 10.2, 5.4), (10.2, 11.2, 4.4)],
        "top": "sunburst", "top_rgb": (232, 186, 96),
        "side_rgb": (196, 132, 66), "neck_rgb": (206, 160, 98), "head_rgb": (20, 18, 16),
        "guard": "flower", "guard_poly": [(10.0, 4.1), (12.2, 3.7), (13.4, 5.0), (13.0, 6.8), (11.6, 7.5),
                                          (10.8, 8.6), (10.1, 7.8), (10.3, 6.0)],
        "soundhole": (8.0, 7.9, 1.5), "rosette": [((235, 225, 200), 0.14), ((25, 22, 20), 0.2), ((235, 225, 200), 0.1)],
        "bridge": "moustache", "bridge_y": 2.7, "logo_rgb": (225, 205, 150), "inlay": "crown", "cutaway": False,
    },
    {
        # 致敬大音乐厅缺角电箱：云杉面板、玫瑰木背侧、贝母音孔镶嵌、侧面拾音器前级
        "id": "guitar_t814ce", "brand": "Talon", "logo_font": "sans",
        "rows": [(0.0, 0.5, 4.2), (0.5, 1.4, 5.5), (1.4, 4.4, 6.1), (4.4, 5.4, 5.6), (5.4, 6.4, 4.7),
                 (6.4, 8.4, 5.0), (8.4, 9.8, 4.8), (9.8, 10.8, 3.9)],
        "top": "natural", "top_rgb": (234, 206, 150),
        "side_rgb": (72, 36, 28), "neck_rgb": (128, 70, 42), "head_rgb": (60, 30, 22),
        "guard": "tortoise", "guard_poly": [(9.0, 4.4), (10.6, 4.6), (11.0, 6.0), (10.2, 7.4), (9.4, 6.6)],
        "soundhole": (8.0, 7.3, 1.45), "rosette": [((70, 150, 140), 0.22), ((30, 26, 22), 0.08)],
        "bridge": "straight", "bridge_y": 3.0, "logo_rgb": (225, 215, 195), "inlay": "shell", "cutaway": True,
        # 缺角：高音侧（观众右侧）上琴肩，从 y=6.4 起切掉
        "cut_from_y": 6.4, "cut_halfwidth": 2.2,
    },
]

Z0, Z1 = 6.6, 9.0          # 琴箱背板、面板
NECK_Y0, NECK_Y1 = 10.4, 24.0
HEAD_Y1 = 28.0


def body_rows(g):
    """返回 [(y0, y1, x0, x1)]，缺角吉他在高音侧（x 大的一侧）上琴肩被切掉。"""
    out = []
    for y0, y1, hw in g["rows"]:
        x0, x1 = 8.0 - hw, 8.0 + hw
        if g["cutaway"] and y0 >= g["cut_from_y"]:
            x1 = min(x1, 8.0 + g["cut_halfwidth"])
        out.append((y0, y1, x0, x1))
    return out


def inside_body(g, ux, uy):
    for y0, y1, x0, x1 in body_rows(g):
        if y0 <= uy < y1 and x0 <= ux < x1:
            return True
    return False


def to_px(ux, uy):
    return ux * PPU, (16 - uy) * PPU


# ------------------------------------------------------------------ 贴图

def tex_top(g):
    s = 256
    img = Image.new("RGBA", (s, s))
    px = img.load()
    base = g["top_rgb"]
    lines = [random.randint(-14, 14) for _ in range(s)]
    for y in range(s):
        for x in range(s):
            ux, uy = x / PPU, 16 - y / PPU
            # 云杉竖纹
            n = lines[x] + int(5 * math.sin(y * 0.08 + x * 0.6)) + random.randint(-2, 2)
            c = [base[0] + n, base[1] + n, base[2] + n // 2]
            if g["top"] == "sunburst":
                r = math.hypot((ux - 8.0) / 7.0, (uy - 4.6) / 6.4)
                t = max(0.0, min(1.0, (r - 0.45) / 0.55))
                dark = (40, 18, 8)
                mid = (176, 70, 24)
                if t < 0.5:
                    a = t / 0.5
                    c = [int(c[i] * (1 - a) + mid[i] * a) for i in range(3)]
                else:
                    a = (t - 0.5) / 0.5
                    c = [int(mid[i] * (1 - a) + dark[i] * a) + n // 3 for i in range(3)]
            px[x, y] = tuple(max(0, min(255, v)) for v in c) + (255,)
    d = ImageDraw.Draw(img)

    # 护板
    poly = [to_px(x, y) for x, y in g["guard_poly"]]
    if g["guard"] == "tortoise":
        guard = Image.new("RGBA", (s, s), (0, 0, 0, 0))
        gd = ImageDraw.Draw(guard)
        gd.polygon(poly, fill=(70, 30, 14, 255))
        gp = guard.load()
        for y in range(s):
            for x in range(s):
                if gp[x, y][3]:
                    v = math.sin(x * 0.35 + math.sin(y * 0.2) * 2.5) + math.sin(y * 0.27 - x * 0.1)
                    if v > 0.9:
                        gp[x, y] = (150, 78, 26, 255)
                    elif v > 0.2:
                        gp[x, y] = (98, 44, 18, 255)
        img.alpha_composite(guard)
    else:  # 雕花黑色大护板
        guard = Image.new("RGBA", (s, s), (0, 0, 0, 0))
        gd = ImageDraw.Draw(guard)
        gd.polygon(poly, fill=(18, 16, 15, 255))
        cx = sum(p[0] for p in poly) / len(poly)
        cy = sum(p[1] for p in poly) / len(poly)
        gd.arc([cx - 30, cy - 6, cx + 6, cy + 34], 200, 320, fill=(120, 160, 90, 255), width=2)
        gd.arc([cx - 6, cy - 30, cx + 26, cy + 4], 20, 140, fill=(120, 160, 90, 255), width=2)
        for i in range(5):  # 花朵
            a = i * 2 * math.pi / 5
            fx, fy = cx + 10 * math.cos(a), cy + 10 * math.sin(a)
            gd.ellipse([fx - 5, fy - 4, fx + 5, fy + 4], outline=(220, 190, 110, 255), width=1)
        gd.ellipse([cx - 3, cy - 3, cx + 3, cy + 3], fill=(200, 60, 50, 255))
        mask = Image.new("L", (s, s), 0)
        ImageDraw.Draw(mask).polygon(poly, fill=255)
        guard.putalpha(mask)
        img.alpha_composite(guard)

    # 音孔 + 音孔花
    sx, sy, sr = g["soundhole"]
    cx, cy = to_px(sx, sy)
    r = sr * PPU
    # 由外向内画：每圈覆盖下一圈
    edges = []
    acc = r
    for col, w in g["rosette"]:
        acc += w * PPU
        edges.append((acc, col))
    for rr, col in reversed(edges):
        if g["inlay"] == "shell" and col == (70, 150, 140):
            # 贝母：彩色斑块
            for k in range(360):
                a = math.radians(k)
                hue = (math.sin(k * 0.21) + 1) / 2
                c = (int(60 + 90 * hue), int(140 + 60 * (1 - hue)), int(150 + 60 * hue), 255)
                d.line([cx + (r + 1) * math.cos(a), cy + (r + 1) * math.sin(a),
                        cx + rr * math.cos(a), cy + rr * math.sin(a)], fill=c, width=2)
        else:
            d.ellipse([cx - rr, cy - rr, cx + rr, cy + rr], fill=col + (255,))
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(14, 10, 8, 255))
    # 音孔里能看到一点内部支撑木
    d.line([cx - r * 0.9, cy + r * 0.55, cx + r * 0.9, cy + r * 0.55], fill=(46, 32, 20, 255), width=2)
    return img


def tex_side(rgb):
    img = G.tex_brushed(rgb, s=64, horizontal=True, amp=12)
    px = img.load()
    for y in range(64):
        for x in range(64):
            if math.sin(y * 0.9 + math.sin(x * 0.15) * 2) > 0.85:
                r, gg, b, a = px[x, y]
                px[x, y] = (max(0, r - 22), max(0, gg - 14), max(0, b - 10), a)
    return img


def tex_flame_maple(rgb):
    img = Image.new("RGBA", (64, 64))
    px = img.load()
    for y in range(64):
        for x in range(64):
            v = math.sin(x * 0.55 + math.sin(y * 0.18) * 1.5)
            n = int(22 * v) + random.randint(-3, 3)
            px[x, y] = (max(0, min(255, rgb[0] + n)), max(0, min(255, rgb[1] + n)), max(0, min(255, rgb[2] + n // 2)), 255)
    return img


def tex_headstock(g):
    W, H = 3.0, 4.0

    def draw(img, d, w, h, k):
        base = G.tex_brushed(g["head_rgb"], s=256, horizontal=False, amp=6).crop((0, 0, int(w), int(h)))
        img.paste(base, (0, 0))
        f = G.font({"serif": F_SERIF, "italic": F_ITALIC, "sans": F_SANS}[g["logo_font"]],
                   int(k * (0.62 if len(g["brand"]) > 6 else 0.72)))
        G.center_text(d, w / 2, k * 0.75, g["brand"], f, g["logo_rgb"] + (255,))
        if g["inlay"] == "crown":
            cx, cy = w / 2, k * 1.75
            pts = [(cx - 14, cy + 8), (cx - 14, cy - 2), (cx - 7, cy + 3), (cx, cy - 9), (cx + 7, cy + 3),
                   (cx + 14, cy - 2), (cx + 14, cy + 8)]
            d.polygon(pts, fill=(232, 222, 196, 255))
        elif g["inlay"] == "shell":
            cx, cy = w / 2, k * 1.7
            d.polygon([(cx, cy - 8), (cx + 6, cy), (cx, cy + 8), (cx - 6, cy)], fill=(110, 190, 180, 255))
        # 弦钮孔
        for i in range(3):
            yy = k * (2.45 + i * 0.55)
            for xx in (k * 0.45, w - k * 0.45):
                d.ellipse([xx - 3, yy - 3, xx + 3, yy + 3], fill=(205, 205, 210, 255))

    return G.tex_label(W, H, draw, g["head_rgb"])


def tex_bridge(g):
    def draw(img, d, w, h, k):
        d.rectangle([0, 0, w, h], fill=(36, 22, 16, 255))
        # 白色骨质下弦枕
        d.rectangle([k * 0.4, k * 0.12, w - k * 0.4, k * 0.26], fill=(238, 232, 214, 255))
        # 6 个弦钉
        for i in range(6):
            x = k * 0.75 + i * (w - k * 1.5) / 5
            d.ellipse([x - 3, k * 0.55 - 3, x + 3, k * 0.55 + 3], fill=(236, 228, 206, 255))
            d.ellipse([x - 1, k * 0.55 - 1, x + 1, k * 0.55 + 1], fill=(170, 40, 40, 255))

    return G.tex_label(4, 1, draw, (36, 22, 16))


def tex_preamp():
    def draw(img, d, w, h, k):
        d.rectangle([0, 0, w, h], fill=(20, 20, 22, 255))
        for i in range(3):
            x = k * 0.4 + i * k * 0.45
            d.ellipse([x - 4, k * 0.5 - 4, x + 4, k * 0.5 + 4], fill=(160, 160, 165, 255))
        d.rectangle([w - k * 0.55, k * 0.3, w - k * 0.2, k * 0.7], fill=(40, 200, 80, 255))

    return G.tex_label(2, 1, draw, (20, 20, 22))


# ------------------------------------------------------------------ 模型

def gen(g):
    gid = g["id"]
    pre = f"item/acoustic/{gid}_"
    G.save(tex_top(g), pre + "top")
    G.save(tex_flame_maple(g["side_rgb"]) if g["inlay"] == "crown" else tex_side(g["side_rgb"]), pre + "side")
    G.save(G.tex_brushed(g["neck_rgb"], s=32, horizontal=False, amp=8), pre + "neck")
    G.save(tex_headstock(g), pre + "head")
    G.save(tex_bridge(g), pre + "bridge")

    els = []
    for i, (y0, y1, x0, x1) in enumerate(body_rows(g)):
        uv = [x0, 16 - y1, x1, 16 - y0]
        els.append(G.el([x0, y0, Z0], [x1, y1, Z1], {
            "south": ("top", uv, 0), "north": ("side", None, 0),
            "east": "side", "west": "side", "up": "side", "down": "side"},
            name="body" if i == 0 else None))

    # 琴桥
    by = g["bridge_y"]
    els.append(G.el([6.0, by, Z1], [10.0, by + 1.0, Z1 + 0.25],
                    {"south": ("bridge", [0, 0, 4, 1], 0), "east": "bridge", "west": "bridge",
                     "up": "bridge", "down": "bridge"}, name="bridge"))
    if g["bridge"] == "moustache":
        for x0, x1 in ((4.4, 6.0), (10.0, 11.6)):
            els.append(G.el([x0, by + 0.25, Z1], [x1, by + 0.75, Z1 + 0.15],
                            {"south": ("bridge", [0, 0.6, 1.6, 1], 0), "east": "bridge", "west": "bridge",
                             "up": "bridge", "down": "bridge"}, name="bridge_wing"))

    # 缺角电箱：侧面拾音器前级面板（低音侧上琴肩）
    if g["cutaway"]:
        hw = g["rows"][-3][2]
        x = 8.0 - hw
        els.append(G.el([x - 0.12, 7.0, Z0 + 0.6], [x, 9.0, Z0 + 1.8],
                        {"west": ("preamp", [0, 0, 2, 1], 0)}, name="preamp"))

    # 琴颈（琴跟嵌进琴箱）+ 指板（延伸到音孔上方）
    els.append(G.el([7.2, NECK_Y0, 8.1], [8.8, NECK_Y1, Z1],
                    {"north": ("neck", [0, 0, 1.6, 13.6], 0), "east": ("neck", [0, 0, 0.9, 13.6], 0),
                     "west": ("neck", [0, 0, 0.9, 13.6], 0)}, name="neck"))
    sx, sy, sr = g["soundhole"]
    fb_y0 = sy + sr + 0.35
    els.append(G.el([7.15, fb_y0, Z1], [8.85, NECK_Y1, Z1 + 0.35],
                    {"south": ("fret", [0, 0, 4, 16], 0), "east": ("fret", [0, 0, 0.5, 16], 0),
                     "west": ("fret", [0, 0, 0.5, 16], 0), "down": ("fret", [0, 15.5, 4, 16], 0)},
                    name="fretboard"))
    els.append(G.box([7.15, NECK_Y1, Z1 - 0.1], [8.85, NECK_Y1 + 0.25, Z1 + 0.45], "nut", name="nut"))

    # 琴头（3+3 弦钮）
    els.append(G.el([6.5, NECK_Y1, 8.25], [9.5, HEAD_Y1, 8.8],
                    {"south": ("head", [0, 0, 3, 4], 0), "north": ("neck", [0, 0, 3, 4], 0),
                     "east": ("neck", [0, 0, 0.55, 4], 0), "west": ("neck", [0, 0, 0.55, 4], 0),
                     "up": ("neck", [0, 0, 3, 0.55], 0)}, name="headstock"))
    for i in range(3):
        y = NECK_Y1 + 1.25 + i * 0.85
        for x0, x1 in ((5.75, 6.5), (9.5, 10.25)):
            els.append(G.el([x0, y, 8.3], [x1, y + 0.5, 8.75], G.all_faces("chrome")))

    # 琴弦（下弦枕 → 上弦枕）
    els.append(G.el([7.4, by + 0.2, Z1 + 0.42], [8.6, NECK_Y1 + 0.25, Z1 + 0.42],
                    {"south": ("strings", [0, 0, 16, 16], 0), "north": ("strings", [0, 0, 16, 16], 0)},
                    name="strings"))

    textures = {
        "particle": f"{MOD}:{pre}top", "top": f"{MOD}:{pre}top", "side": f"{MOD}:{pre}side",
        "neck": f"{MOD}:{pre}neck", "head": f"{MOD}:{pre}head", "bridge": f"{MOD}:{pre}bridge",
        "fret": f"{MOD}:item/guitar/fretboard", "strings": f"{MOD}:item/guitar/strings",
        "chrome": f"{MOD}:block/chrome", "nut": f"{MOD}:item/guitar/pickup",
    }
    if g["cutaway"]:
        textures["preamp"] = f"{MOD}:item/acoustic/preamp"

    s = 0.46
    G.write_json(f"models/item/{gid}", {
        "render_type": "minecraft:cutout",
        "textures": textures,
        "display": {
            "gui": {"rotation": [0, 0, -45], "translation": [-1.6, -1.6, 0], "scale": [s, s, s]},
            "ground": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.3, 0.3, 0.3]},
            "fixed": {"rotation": [0, 0, -45], "translation": [-1.6, -1.6, 0], "scale": [s, s, s]},
            **HIDDEN_THIRD_PERSON,   # 第三人称由 GuitarBodyLayer 画在身上
            "firstperson_righthand": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
            "firstperson_lefthand": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
        },
        "elements": els,
    })


def main():
    G.save(tex_preamp(), "item/acoustic/preamp")
    for g in GUITARS:
        gen(g)
    print("acoustic guitar assets written to", os.path.normpath(G.ROOT))


if __name__ == "__main__":
    sys.exit(main())
