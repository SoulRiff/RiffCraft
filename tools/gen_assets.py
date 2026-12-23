#!/usr/bin/env python3
"""
RiffCraft 资源生成器：贴图（PIL 程序化绘制）、方块/物品模型、方块状态、语言文件。

用法：python3 tools/gen_assets.py
所有模型按“正面朝北”设计。之后可以把生成的模型导入 Blockbench 继续精修。
"""
import json
import math
import os
import random
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = os.path.join(os.environ.get("RIFF_RESOURCES", os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "common", "src", "main", "resources")), "assets", os.environ.get("RIFF_MOD_ID", "riffcraft"))
TEX = os.path.join(ROOT, "textures")
MOD = os.environ.get("RIFF_MOD_ID", "riffcraft")

FONT_DIRS = ["/usr/share/fonts/truetype", "/usr/share/fonts/opentype", "/System/Library/Fonts", "/Library/Fonts"]


def find_font(names):
    for d in FONT_DIRS:
        for root, _, files in os.walk(d):
            for n in names:
                if n in files:
                    return os.path.join(root, n)
    return None


F_BOLD = find_font(["DejaVuSans-Bold.ttf", "LiberationSans-Bold.ttf", "Arial Bold.ttf", "Helvetica.ttc"])
F_REG = find_font(["DejaVuSans.ttf", "LiberationSans-Regular.ttf", "Arial.ttf", "Helvetica.ttc"])
F_SCRIPT = find_font(["DejaVuSerif-BoldItalic.ttf", "LiberationSerif-BoldItalic.ttf", "FreeSerifBoldItalic.ttf",
                      "Georgia Bold Italic.ttf"]) or F_BOLD
F_COND = find_font(["DejaVuSansCondensed-Bold.ttf", "LiberationSansNarrow-Bold.ttf"]) or F_BOLD


def font(path, size):
    if path is None:
        return ImageFont.load_default()
    return ImageFont.truetype(path, size)


random.seed(1960)


def save(img, rel, material=None):
    """写贴图，并写同名 LabPBR 光影贴图（_n/_s）。material 省略时按路径猜（gen_pbr_assets.material_for）。"""
    path = os.path.join(TEX, rel + ".png")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path)
    import gen_pbr_assets
    gen_pbr_assets.write_pbr(path, material)


def write_json(rel, data):
    path = os.path.join(ROOT, rel + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=1, ensure_ascii=False)


def noise_fill(size, base, amp, grain=1):
    img = Image.new("RGBA", (size, size))
    px = img.load()
    for y in range(size):
        for x in range(size):
            n = random.randint(-amp, amp)
            px[x, y] = tuple(max(0, min(255, c + n)) for c in base) + (255,)
    if grain > 1:
        img = img.filter(ImageFilter.GaussianBlur(grain / 3))
    return img


# ------------------------------------------------------------------ 材质贴图

def tex_tolex():
    """黑色皮纹（Levant 纹理）：细密的低对比度颗粒 + 少量高光。"""
    s = 128
    img = noise_fill(s, (30, 30, 32), 3)
    d = ImageDraw.Draw(img)
    for _ in range(1400):
        x, y = random.randrange(s), random.randrange(s)
        r = random.choice([1, 2, 2, 3])
        c = random.randint(20, 27)
        d.ellipse([x, y, x + r, y + r], fill=(c, c, c + 1, 255))
    for _ in range(500):
        x, y = random.randrange(s), random.randrange(s)
        c = random.randint(40, 48)
        d.point((x, y), fill=(c, c, c + 2, 255))
    return img


def tex_grille_brit():
    """英式音箱的“椒盐”编织网布：深色底 + 米白与黑色细密交织。"""
    s = 128
    img = Image.new("RGBA", (s, s), (20, 19, 18, 255))
    px = img.load()
    for y in range(s):
        for x in range(s):
            over = ((x // 2) + (y // 2)) % 2 == 0
            if over:
                light = random.random() < 0.5
                v = random.randint(92, 118) if light else random.randint(26, 36)
                px[x, y] = (v, v - 3, v - 9, 255)
            else:
                v = random.randint(12, 20)
                px[x, y] = (v, v, v, 255)
    return img


def tex_solid(rgb, amp=4):
    return noise_fill(16, rgb, amp)


def tex_brushed(rgb, s=64, horizontal=True, amp=18):
    img = Image.new("RGBA", (s, s))
    px = img.load()
    rows = [random.randint(-amp, amp) for _ in range(s)]
    for y in range(s):
        for x in range(s):
            n = rows[y if horizontal else x] + random.randint(-3, 3)
            px[x, y] = tuple(max(0, min(255, c + n)) for c in rgb) + (255,)
    return img


def tex_chrome():
    s = 32
    img = Image.new("RGBA", (s, s))
    px = img.load()
    for y in range(s):
        for x in range(s):
            t = y / s
            v = int(150 + 90 * math.cos(t * math.pi * 2.2) * 0.6 + random.randint(-6, 6))
            v = max(60, min(250, v))
            px[x, y] = (v, v, min(255, v + 6), 255)
    return img


def tex_knob_cap(cap=(205, 170, 80), body=(20, 20, 20), pointer=(240, 240, 240), s=64):
    """旋钮顶面：外圈滚花，中间金属帽，白色指示线。"""
    img = Image.new("RGBA", (s, s), body + (255,))
    d = ImageDraw.Draw(img)
    for i in range(0, 360, 12):
        a = math.radians(i)
        d.line([s / 2 + math.cos(a) * s * 0.42, s / 2 + math.sin(a) * s * 0.42,
                s / 2 + math.cos(a) * s * 0.5, s / 2 + math.sin(a) * s * 0.5], fill=(45, 45, 45, 255), width=2)
    m = s * 0.18
    d.ellipse([m, m, s - m, s - m], fill=cap + (255,))
    hi = tuple(min(255, c + 40) for c in cap)
    d.ellipse([m + 4, m + 4, s / 2, s / 2], fill=hi + (255,))
    d.ellipse([m + 6, m + 6, s - m - 1, s - m - 1], outline=tuple(max(0, c - 50) for c in cap) + (255,), width=2)
    d.line([s / 2, s * 0.06, s / 2, s * 0.36], fill=pointer + (255,), width=3)
    return img


def tex_knob_side(rgb=(22, 22, 22)):
    s = 16
    img = Image.new("RGBA", (s, s), rgb + (255,))
    px = img.load()
    for x in range(0, s, 2):
        for y in range(s):
            px[x, y] = tuple(min(255, c + 25) for c in rgb) + (255,)
    return img


def tex_led(on):
    s = 16
    img = Image.new("RGBA", (s, s), ((255, 40, 30) if on else (70, 10, 10)) + (255,))
    d = ImageDraw.Draw(img)
    d.ellipse([3, 3, 9, 9], fill=((255, 200, 190) if on else (110, 30, 30)) + (255,))
    return img


def tex_rubber_pad():
    s = 64
    img = Image.new("RGBA", (s, s), (28, 28, 28, 255))
    d = ImageDraw.Draw(img)
    for y in range(4, s, 8):
        d.rectangle([0, y, s, y + 3], fill=(44, 44, 44, 255))
    return img


def tex_velcro():
    img = noise_fill(64, (30, 30, 32), 10)
    d = ImageDraw.Draw(img)
    for _ in range(500):
        x, y = random.randrange(64), random.randrange(64)
        c = random.randint(40, 60)
        d.point((x, y), fill=(c, c, c, 255))
    return img


def tex_label(w_units, h_units, draw_fn, bg, ppu=16):
    """标签贴图：在 256x256 画布左上角绘制 w x h 单位的区域（每单位 ppu 像素）。"""
    s = 256
    img = Image.new("RGBA", (s, s), bg + (255,) if len(bg) == 3 else bg)
    d = ImageDraw.Draw(img)
    draw_fn(img, d, w_units * ppu, h_units * ppu, ppu)
    return img


def center_text(d, cx, cy, text, fnt, fill):
    bb = d.textbbox((0, 0), text, font=fnt)
    d.text((cx - (bb[2] - bb[0]) / 2 - bb[0], cy - (bb[3] - bb[1]) / 2 - bb[1]), text, font=fnt, fill=fill)


# ------------------------------------------------------------------ 模型工具

def el(frm, to, faces, name=None, rotation=None, emissive=False):
    """faces: dict 方向 -> (纹理变量, uv 或 None, 旋转角度)。None 的面不生成（隐藏）。"""
    out = {"from": [round(v, 3) for v in frm], "to": [round(v, 3) for v in to], "faces": {}}
    if name:
        out["name"] = name
    if rotation:
        out["rotation"] = rotation
    if emissive:
        out["neoforge_data"] = {"block_light": 15, "sky_light": 15}
    w = to[0] - frm[0]
    h = to[1] - frm[1]
    dz = to[2] - frm[2]
    auto = {
        "north": [0, 0, w, h], "south": [0, 0, w, h],
        "east": [0, 0, dz, h], "west": [0, 0, dz, h],
        "up": [0, 0, w, dz], "down": [0, 0, w, dz],
    }
    for fdir, spec in faces.items():
        if spec is None:
            continue
        if isinstance(spec, str):
            spec = (spec, None, 0)
        tex, uv, rot = (list(spec) + [None, 0])[:3]
        uv = uv or [round(min(16, v), 3) for v in auto[fdir]]
        f = {"texture": "#" + tex, "uv": uv}
        if rot:
            f["rotation"] = rot
        out["faces"][fdir] = f
    return out


def all_faces(tex, **override):
    f = {k: tex for k in ["north", "south", "east", "west", "up", "down"]}
    f.update(override)
    return f


def box(frm, to, tex, name=None, **override):
    return el(frm, to, all_faces(tex, **override), name=name)


BLOCK_DISPLAY = None  # 方块继承 block/block 的显示变换


# ------------------------------------------------------------------ 箱头（英式 100W Plexi 风格）

def u2x(u):
    """“观众视角”从左往右的坐标 → 朝北模型的 x。"""
    return 16 - u


AMP_KNOBS_U = [4.3, 5.85, 7.4, 8.95, 10.5, 12.05]  # 从左到右：PRESENCE BASS MIDDLE TREBLE MASTER GAIN


def gen_amp_head():
    save(tex_tolex(), "block/tolex_black")
    save(tex_grille_brit(), "block/grille_brit")
    save(tex_brushed((196, 160, 82)), "block/panel_gold")
    save(tex_chrome(), "block/chrome")
    save(tex_solid((228, 222, 200), 6), "block/piping_cream")
    save(tex_knob_cap(), "block/knob_gold")
    save(tex_knob_side(), "block/knob_side")
    save(tex_solid((15, 15, 15), 3), "block/jack_black")
    save(tex_led(True), "block/jewel_red")
    save(tex_solid((40, 30, 22), 5), "block/leather_handle")

    pw, ph = 14.4, 2.6  # 面板尺寸（单位）
    labels = ["PRESENCE", "BASS", "MIDDLE", "TREBLE", "MASTER", "GAIN"]

    def panel(img, d, W, H, k):
        # 拉丝金面板 + 黑色印刷字
        base = tex_brushed((200, 164, 86), s=256).crop((0, 0, int(W), int(H)))
        img.paste(base, (0, 0))
        f = font(F_COND, int(k * 0.30))
        for u, t in zip(AMP_KNOBS_U, labels):
            cx = (u - 0.8) * k
            center_text(d, cx, k * 0.38, t, f, (25, 20, 10, 255))
            # 刻度点
            for i in range(11):
                a = math.radians(-225 + i * 27)
                r = k * 0.62
                x0, y0 = cx + math.cos(a) * r, k * 1.55 + math.sin(a) * r
                d.ellipse([x0 - 1.5, y0 - 1.5, x0 + 1.5, y0 + 1.5], fill=(30, 25, 10, 255))
        center_text(d, 1.4 * k, k * 0.38, "INPUT", f, (25, 20, 10, 255))
        center_text(d, 13.1 * k, k * 0.38, "STANDBY", f, (25, 20, 10, 255))
        center_text(d, 14.2 * k - 0.6 * k, k * 2.2, "POWER", font(F_COND, int(k * 0.34)), (25, 20, 10, 255))
        d.rectangle([2, 2, W - 3, H - 3], outline=(120, 95, 40, 255), width=2)

    save(tex_label(pw, ph, panel, (200, 164, 86)), "block/amp_brit_panel")

    def logo(img, d, W, H, k):
        f = font(F_SCRIPT, int(k * 1.25))
        center_text(d, W / 2, H / 2, "Crownwell", f, (238, 236, 228, 255))

    lg = tex_label(7, 1.8, logo, (0, 0, 0, 0))
    save(lg, "block/logo_crownwell")

    els = []
    # 外壳
    els.append(box([0, 0, 4.5], [16, 7.5, 12.5], "tolex", name="shell"))
    # 下部金色控制面板（内凹）
    els.append(el([0.8, 0.8, 4.3], [15.2, 3.4, 4.5],
                  {"north": ("panel", [0, 0, pw, ph], 0), "up": "gold", "down": "gold", "east": "gold", "west": "gold"},
                  name="control_panel"))
    # 奶油色滚边
    els.append(box([0.6, 3.45, 4.25], [15.4, 3.7, 4.5], "piping", name="piping"))
    for y in (0.55, 6.95):
        els.append(box([0.6, y, 4.25], [15.4, y + 0.25, 4.5], "piping"))
    # 上部网布 + 白色草书 logo
    els.append(el([0.8, 3.75, 4.35], [15.2, 6.9, 4.5], {"north": "grille"}, name="grille"))
    els.append(el([4.5, 4.4, 4.3], [11.5, 6.2, 4.3],
                  {"north": ("logo", [0, 0, 7, 1.8], 0)}, name="logo"))
    # 旋钮
    for u in AMP_KNOBS_U:
        x = u2x(u)
        els.append(el([x - 0.5, 1.2, 3.5], [x + 0.5, 2.2, 4.3],
                      {"north": ("knob", [0, 0, 16, 16], 0), "east": "knob_side", "west": "knob_side",
                       "up": "knob_side", "down": "knob_side"}, name="knob"))
    # 输入插孔 x2
    for u in (1.0, 1.8):
        x = u2x(u)
        els.append(el([x - 0.3, 1.35, 4.1], [x + 0.3, 1.95, 4.3], all_faces("chrome")))
        els.append(el([x - 0.15, 1.5, 4.05], [x + 0.15, 1.8, 4.1], {"north": "jack"}))
    # 两个拨动开关 + 红色电源指示灯
    for u in (13.1, 14.2):
        x = u2x(u)
        els.append(el([x - 0.3, 1.3, 4.0], [x + 0.3, 1.9, 4.3], all_faces("chrome")))
        els.append(el([x - 0.08, 1.6, 3.3], [x + 0.08, 2.4, 4.0], all_faces("chrome"),
                      rotation={"angle": 22.5, "axis": "x", "origin": [x, 1.6, 4.0]}))
    jx = u2x(14.2)
    els.append(el([jx - 0.35, 2.55, 4.0], [jx + 0.35, 3.15, 4.4], all_faces("jewel")))
    # 顶部提手
    els.append(box([5, 7.5, 8.1], [11, 7.9, 8.9], "handle", name="handle"))
    for x in (4.6, 10.6):
        els.append(box([x, 7.5, 8.0], [x + 0.8, 7.8, 9.0], "chrome"))
    # 金属护角
    for x in (0, 15.2):
        for y in (0, 6.7):
            for z in (4.3, 11.9):
                els.append(box([x - 0.05, y - 0.02, z], [x + 0.85, y + 0.82, z + 0.8], "chrome", name="corner"))
    # 背板通风格栅
    els.append(el([1.5, 1, 12.5], [14.5, 6.5, 12.6], {"south": "grille"}))

    write_json("models/block/amp_head_brit", {
        "parent": "minecraft:block/block",
        "render_type": "minecraft:cutout",
        "textures": {"particle": f"{MOD}:block/tolex_black", "tolex": f"{MOD}:block/tolex_black",
                     "panel": f"{MOD}:block/amp_brit_panel", "gold": f"{MOD}:block/panel_gold",
                     "piping": f"{MOD}:block/piping_cream", "grille": f"{MOD}:block/grille_brit",
                     "logo": f"{MOD}:block/logo_crownwell", "knob": f"{MOD}:block/knob_gold",
                     "knob_side": f"{MOD}:block/knob_side", "chrome": f"{MOD}:block/chrome",
                     "jack": f"{MOD}:block/jack_black", "jewel": f"{MOD}:block/jewel_red",
                     "handle": f"{MOD}:block/leather_handle"},
        "elements": els,
    })
    facing_blockstate("amp_head_brit")
    write_json("models/item/amp_head_brit", {"parent": f"{MOD}:block/amp_head_brit"})


def gen_cabinet():
    els = []
    els.append(box([0, 0, 2.5], [16, 16, 14.5], "tolex", name="shell"))
    els.append(el([1, 1, 2.35], [15, 15, 2.5], {"north": "grille"}, name="grille_cloth"))
    # 网布外圈白色滚边
    els.append(box([0.75, 0.75, 2.3], [15.25, 1.0, 2.5], "piping"))
    els.append(box([0.75, 15.0, 2.3], [15.25, 15.25, 2.5], "piping"))
    els.append(box([0.75, 1.0, 2.3], [1.0, 15.0, 2.5], "piping"))
    els.append(box([15.0, 1.0, 2.3], [15.25, 15.0, 2.5], "piping"))
    # 左上角 logo
    x2 = u2x(1.6)
    els.append(el([x2 - 5.6, 12.6, 2.3], [x2, 14.0, 2.3], {"north": ("logo", [0, 0, 7, 1.8], 0)}, name="logo"))
    # 护角
    for x in (0, 14.6):
        for y in (0, 14.6):
            for z in (2.3, 13.2):
                els.append(box([x - 0.05, y - 0.05, z], [x + 1.45, y + 1.45, z + 1.35], "chrome", name="corner"))
    # 两侧提手
    for x0, x1 in ((-0.35, 0.0), (16.0, 16.35)):
        els.append(box([x0, 7.4, 6.4], [x1, 8.6, 10.6], "handle", name="side_handle"))
    # 背面输入插孔板
    els.append(el([6, 2, 14.5], [10, 4.5, 14.6], {"south": "chrome"}))
    els.append(el([7.6, 3.0, 14.6], [8.4, 3.6, 14.7], {"south": "jack"}))
    # 底部滑轮/脚垫
    for x in (1.5, 13.0):
        for z in (3.5, 12.0):
            els.append(box([x, -0.0, z], [x + 1.5, 0.4, z + 1.5], "jack"))

    write_json("models/block/cabinet_brit_412", {
        "parent": "minecraft:block/block",
        "render_type": "minecraft:cutout",
        "textures": {"particle": f"{MOD}:block/tolex_black", "tolex": f"{MOD}:block/tolex_black",
                     "grille": f"{MOD}:block/grille_brit", "piping": f"{MOD}:block/piping_cream",
                     "logo": f"{MOD}:block/logo_crownwell", "chrome": f"{MOD}:block/chrome",
                     "handle": f"{MOD}:block/leather_handle", "jack": f"{MOD}:block/jack_black"},
        "elements": els,
    })
    facing_blockstate("cabinet_brit_412")
    write_json("models/item/cabinet_brit_412", {"parent": f"{MOD}:block/cabinet_brit_412"})


def facing_blockstate(name):
    rots = {"north": 0, "east": 90, "south": 180, "west": 270}
    write_json(f"blockstates/{name}", {"variants": {
        f"facing={d}": ({"model": f"{MOD}:block/{name}", "y": r} if r else {"model": f"{MOD}:block/{name}"})
        for d, r in rots.items()}})


# ------------------------------------------------------------------ 效果器

PEDAL_X0, PEDAL_X1 = 4.0, 12.0
PEDAL_Z0, PEDAL_Z1 = 1.5, 14.5
PEDAL_H = 3.0
KNOB_POS = [(10.4, 12.3), (8.0, 12.3), (5.6, 12.3)]  # 从观众左到右


def to_uv(x, z):
    """效果器顶面（rotation 180）上，模型坐标 → 贴图单位坐标。"""
    return PEDAL_X1 - x, PEDAL_Z1 - z


PEDALS = [
    # id, 颜色, 品牌, 型号, 副标题, 旋钮标签, 开关样式, 字色, 旋钮帽
    dict(id="pedal_verdant_od", color=(52, 140, 72), brand="VERDANT", model="VD-9", sub="Tube Overdrive",
         knobs=["DRIVE", "TONE", "LEVEL"], style="pad", ink=(240, 240, 230), cap=(30, 30, 30)),
    dict(id="pedal_ember_ds", color=(232, 112, 28), brand="EMBER", model="DS-X", sub="Distortion",
         knobs=["DIST", "TONE", "LEVEL"], style="treadle", ink=(20, 20, 20), cap=(25, 25, 25)),
    dict(id="pedal_echolane_dl", color=(222, 222, 216), brand="ECHO LANE", model="EL-3", sub="Analog Delay",
         knobs=["TIME", "REPEATS", "MIX"], style="round", ink=(30, 30, 40), cap=(25, 25, 25)),
    dict(id="pedal_halo_rv", color=(40, 92, 176), brand="HALO", model="HV-1", sub="Hall Reverb",
         knobs=["DECAY", "TONE", "MIX"], style="round", ink=(235, 240, 250), cap=(210, 210, 215)),
]


def gen_pedal(p):
    pid = p["id"]
    color = p["color"]
    W, D = PEDAL_X1 - PEDAL_X0, PEDAL_Z1 - PEDAL_Z0

    body = noise_fill(32, color, 5)  # 粉末喷涂质感
    save(body, f"item/pedal/{pid}_body")

    def top(img, d, Wp, Hp, k):
        base = noise_fill(256, color, 5).crop((0, 0, int(Wp), int(Hp)))
        img.paste(base, (0, 0))
        ink = p["ink"] + (255,)
        f_small = font(F_COND, int(k * 0.55))
        for (x, z), label in zip(KNOB_POS, p["knobs"]):
            u, v = to_uv(x, z)
            center_text(d, u * k, (v + 1.55) * k, label, f_small, ink)
        # 品牌 + 型号
        if p["style"] == "round":
            center_text(d, Wp / 2, 6.0 * k, p["brand"], font(F_BOLD, int(k * 1.0)), ink)
            center_text(d, Wp / 2, 7.4 * k, p["model"], font(F_BOLD, int(k * 1.5)), ink)
            center_text(d, Wp / 2, 8.6 * k, p["sub"], font(F_REG, int(k * 0.6)), ink)
        else:  # 大踩板挡住下半部分，字印在上半部分
            center_text(d, Wp / 2, 5.35 * k, p["brand"] + " " + p["model"], font(F_BOLD, int(k * 0.75)), ink)
            center_text(d, Wp / 2, 6.45 * k, p["sub"], font(F_BOLD, int(k * 0.62)), ink)
        # LED 标注
        u, v = to_uv(8.0, 10.0)
        center_text(d, u * k + 1.1 * k, v * k, "ON", font(F_COND, int(k * 0.45)), ink)
        # IN / OUT 箭头（观众视角：输入在右，输出在左）
        center_text(d, 0.6 * k, 10.0 * k, "OUT", font(F_COND, int(k * 0.42)), ink)
        center_text(d, Wp - 0.6 * k, 10.0 * k, "IN", font(F_COND, int(k * 0.42)), ink)
        d.rectangle([1, 1, Wp - 2, Hp - 2], outline=tuple(max(0, c - 40) for c in color) + (255,), width=2)

    save(tex_label(W, D, top, color), f"item/pedal/{pid}_top")
    save(tex_knob_cap(cap=p["cap"], body=(18, 18, 18), pointer=(245, 245, 245)), f"item/pedal/{pid}_knob")

    def model(on):
        els = []
        els.append(el([PEDAL_X0, 0.3, PEDAL_Z0], [PEDAL_X1, PEDAL_H, PEDAL_Z1], {
            "up": ("top", [0, 0, W, D], 180), "north": "body", "south": "body", "east": "body", "west": "body",
            "down": "rubber"}, name="enclosure"))
        els.append(box([PEDAL_X0 + 0.3, 0, PEDAL_Z0 + 0.3], [PEDAL_X1 - 0.3, 0.3, PEDAL_Z1 - 0.3], "rubber",
                       name="rubber_base"))
        for x, z in KNOB_POS:
            els.append(el([x - 0.85, PEDAL_H, z - 0.85], [x + 0.85, PEDAL_H + 1.3, z + 0.85], {
                "up": ("knob", [0, 0, 16, 16], 180), "north": "knob_side", "south": "knob_side",
                "east": "knob_side", "west": "knob_side"}, name="knob"))
        # LED
        els.append(el([7.7, PEDAL_H, 9.7], [8.3, PEDAL_H + 0.35, 10.3], all_faces("led_on" if on else "led_off"),
                      name="led", emissive=on))
        # 侧面插孔（输入在东侧 = 观众右，输出在西侧）
        for x0, x1 in ((PEDAL_X1, PEDAL_X1 + 0.4), (PEDAL_X0 - 0.4, PEDAL_X0)):
            els.append(box([x0, 1.0, 10.0], [x1, 2.2, 11.2], "chrome", name="jack"))
        # DC 电源口
        els.append(box([7.4, 1.2, PEDAL_Z1], [8.6, 2.2, PEDAL_Z1 + 0.4], "rubber", name="dc_jack"))
        style = p["style"]
        if style == "round":
            els.append(box([7.1, PEDAL_H, 3.2], [8.9, PEDAL_H + 0.4, 5.0], "chrome", name="switch_nut"))
            els.append(box([7.5, PEDAL_H + 0.4, 3.6], [8.5, PEDAL_H + 1.6, 4.6], "chrome", name="switch_plunger"))
        elif style == "pad":
            # 长方形大踩板（TS 风格）
            els.append(el([4.8, PEDAL_H, 1.9], [11.2, PEDAL_H + 0.7, 6.6], {
                "up": "pad", "north": "rubber", "south": "rubber", "east": "rubber", "west": "rubber"}, name="pad"))
        elif style == "treadle":
            # 前半部分是可踩下的铰链踏板，上面有橡胶垫
            els.append(el([PEDAL_X0 + 0.1, PEDAL_H, PEDAL_Z0], [PEDAL_X1 - 0.1, PEDAL_H + 1.0, 7.4], {
                "up": "body", "north": "body", "south": "body", "east": "body", "west": "body"}, name="treadle",
                rotation={"angle": 0, "axis": "x", "origin": [8, PEDAL_H, 7.4]}))
            els.append(el([5.0, PEDAL_H + 1.0, 2.0], [11.0, PEDAL_H + 1.2, 6.9], {"up": "pad", "north": "rubber",
                                                                                  "east": "rubber",
                                                                                  "west": "rubber"},
                          name="treadle_rubber", rotation={"angle": 0, "axis": "x", "origin": [8, PEDAL_H, 7.4]}))
        return els

    textures = {"particle": f"{MOD}:item/pedal/{pid}_body", "body": f"{MOD}:item/pedal/{pid}_body",
                "top": f"{MOD}:item/pedal/{pid}_top", "knob": f"{MOD}:item/pedal/{pid}_knob",
                "knob_side": f"{MOD}:block/knob_side", "chrome": f"{MOD}:block/chrome",
                "rubber": f"{MOD}:block/jack_black", "pad": f"{MOD}:item/pedal/rubber_pad",
                "led_on": f"{MOD}:item/pedal/led_on", "led_off": f"{MOD}:item/pedal/led_off"}
    display = {
        "gui": {"rotation": [35, 205, 0], "translation": [0, 2.5, 0], "scale": [0.85, 0.85, 0.85]},
        "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.5, 0.5, 0.5]},
        "fixed": {"rotation": [-90, 0, 0], "translation": [0, 0, -2], "scale": [1, 1, 1]},
        "thirdperson_righthand": {"rotation": [75, 180, 0], "translation": [0, 2.5, 1], "scale": [0.5, 0.5, 0.5]},
        "thirdperson_lefthand": {"rotation": [75, 180, 0], "translation": [0, 2.5, 1], "scale": [0.5, 0.5, 0.5]},
        "firstperson_righthand": {"rotation": [20, 160, 0], "translation": [1, 3, 0], "scale": [0.6, 0.6, 0.6]},
        "firstperson_lefthand": {"rotation": [20, 200, 0], "translation": [-1, 3, 0], "scale": [0.6, 0.6, 0.6]},
    }
    write_json(f"models/item/{pid}_on", {"textures": textures, "display": display, "elements": model(True)})
    write_json(f"models/item/{pid}", {
        "textures": textures, "display": display, "elements": model(False),
        "overrides": [{"predicate": {f"{MOD}:on": 1}, "model": f"{MOD}:item/{pid}_on"}]})


# ------------------------------------------------------------------ 效果器板

def gen_pedalboard():
    save(tex_velcro(), "block/velcro")
    save(tex_brushed((170, 172, 176), amp=10), "block/aluminium")
    save(tex_solid((12, 12, 12), 3), "block/cable_black")
    els = []
    els.append(el([0.5, 0, 2.0], [15.5, 2.5, 14.0], {"up": "velcro", "north": "alu", "south": "alu",
                                                     "east": "alu", "west": "alu", "down": "alu"}, name="deck"))
    els.append(box([0, 0, 1.5], [0.5, 2.9, 14.5], "alu", name="rail_left"))
    els.append(box([15.5, 0, 1.5], [16, 2.9, 14.5], "alu", name="rail_right"))
    els.append(box([0.5, 0, 1.5], [15.5, 1.4, 2.0], "alu", name="front_lip"))
    els.append(box([0.5, 0, 14.0], [15.5, 2.9, 14.5], "alu", name="back_rail"))
    # 跳线（效果器侧面插孔之间）
    cz0, cz1 = 9.05, 9.6
    for x0, x1 in ((14.8, 15.5), (10.0, 10.8), (5.2, 6.0), (0.5, 1.2)):
        els.append(box([x0, 2.5, cz0], [x1, 3.1, cz1], "cable", name="patch_cable"))
    # 电源线（后侧）
    els.append(box([1.5, 2.5, 13.0], [14.5, 2.75, 13.35], "cable", name="power_bus"))
    for x in (12.8, 8.0, 3.2):
        els.append(box([x - 0.15, 2.5, 12.1], [x + 0.15, 2.75, 13.0], "cable"))
    # 橡胶脚垫
    for x in (0.5, 14.5):
        for z in (2.0, 13.0):
            els.append(box([x, -0.0, z], [x + 1, 0.2, z + 1], "cable"))
    write_json("models/block/pedalboard_small", {
        "parent": "minecraft:block/block",
        "textures": {"particle": f"{MOD}:block/aluminium", "velcro": f"{MOD}:block/velcro",
                     "alu": f"{MOD}:block/aluminium", "cable": f"{MOD}:block/cable_black"},
        "elements": els,
    })
    facing_blockstate("pedalboard_small")
    write_json("models/item/pedalboard_small", {"parent": f"{MOD}:block/pedalboard_small"})


# ------------------------------------------------------------------ 电吉他（三单线圈 ST 风格，日落色）

def tex_sunburst():
    s = 256
    img = Image.new("RGBA", (s, s))
    px = img.load()
    cx, cy = s / 2, s * 0.55
    for y in range(s):
        for x in range(s):
            r = math.hypot((x - cx) / (s * 0.5), (y - cy) / (s * 0.6))
            t = max(0, min(1, (r - 0.25) / 0.55))
            # 金黄 → 红 → 深棕黑
            if t < 0.5:
                a = t / 0.5
                c = (int(230 - 40 * a), int(170 - 110 * a), int(40 - 20 * a))
            else:
                a = (t - 0.5) / 0.5
                c = (int(190 - 160 * a), int(60 - 45 * a), int(20 - 10 * a))
            grain = int(10 * math.sin(y * 0.35 + math.sin(x * 0.05) * 3))
            px[x, y] = (max(0, c[0] + grain), max(0, c[1] + grain // 2), max(0, c[2]), 255)
    return img


def gen_guitar():
    save(tex_sunburst(), "item/guitar/body_sunburst")
    save(noise_fill(32, (60, 40, 25), 6), "item/guitar/body_edge")
    save(tex_solid((240, 238, 228), 3), "item/guitar/pickguard")
    save(tex_solid((236, 230, 205), 4), "item/guitar/pickup")
    save(tex_brushed((232, 200, 140), s=32, horizontal=False, amp=10), "item/guitar/maple")

    def fretboard():
        w, h = 32, 256
        img = Image.new("RGBA", (64, 256), (55, 32, 22, 255))
        d = ImageDraw.Draw(img)
        # 品丝：按十二平均律间距
        scale = h * 1.95
        prev = 0
        for n in range(1, 22):
            pos = scale - scale / (2 ** (n / 12))
            y = h - pos
            if y < 2:
                break
            d.line([0, y, w, y], fill=(200, 200, 205, 255), width=2)
            if n in (3, 5, 7, 9, 15, 17, 19, 21):
                mid = h - (prev + pos) / 2
                d.ellipse([w / 2 - 3, mid - 3, w / 2 + 3, mid + 3], fill=(235, 235, 225, 255))
            if n == 12:
                mid = h - (prev + pos) / 2
                for xx in (w / 2 - 7, w / 2 + 7):
                    d.ellipse([xx - 3, mid - 3, xx + 3, mid + 3], fill=(235, 235, 225, 255))
            prev = pos
        return img

    save(fretboard(), "item/guitar/fretboard")

    def strings():
        img = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
        d = ImageDraw.Draw(img)
        for i in range(6):
            x = 6 + i * 10
            d.line([x, 0, x, 64], fill=(215, 215, 220, 255), width=1 if i < 3 else 2)
        return img

    save(strings(), "item/guitar/strings")

    def headstock_decal(img, d, W, H, k):
        base = tex_brushed((232, 200, 140), s=256, horizontal=False, amp=10).crop((0, 0, int(W), int(H)))
        img.paste(base, (0, 0))
        f = font(F_SCRIPT, int(k * 0.7))
        txt = Image.new("RGBA", (int(H), int(W)), (0, 0, 0, 0))
        center_text(ImageDraw.Draw(txt), H / 2, W / 2, "Cardinal", f, (20, 20, 20, 255))
        img.alpha_composite(txt.rotate(90, expand=True), (0, 0))

    save(tex_label(3, 4.5, headstock_decal, (232, 200, 140)), "item/guitar/headstock")

    Z0, Z1 = 7.3, 8.7
    els = []
    bf = {"south": "body", "north": "body", "east": "edge", "west": "edge", "up": "edge", "down": "edge"}

    def body_box(frm, to, name=None):
        x0, y0 = frm[0], frm[1]
        uv = [x0 - 2, 16 - (to[1] + 0), to[0] - 2, 16 - y0]
        uv = [max(0, min(16, v)) for v in uv]
        f = dict(bf)
        f["south"] = ("body", uv, 0)
        f["north"] = ("body", uv, 0)
        return el(frm, to, f, name=name)

    els.append(body_box([3.0, 1.2, Z0], [13.0, 6.6, Z1], "body_main"))
    els.append(body_box([3.6, 0.4, Z0], [12.4, 1.2, Z1]))
    els.append(body_box([4.6, 0.0, Z0], [11.4, 0.4, Z1]))
    els.append(body_box([3.4, 6.6, Z0], [6.4, 8.8, Z1], "bass_horn"))
    els.append(body_box([3.9, 8.8, Z0], [5.9, 10.2, Z1]))
    els.append(body_box([9.8, 6.6, Z0], [12.6, 8.2, Z1], "treble_horn"))
    els.append(body_box([10.4, 8.2, Z0], [12.2, 9.0, Z1]))
    els.append(body_box([6.4, 6.6, Z0], [9.8, 7.4, Z1]))
    # 护板
    els.append(el([4.2, 1.6, Z1], [11.6, 7.8, Z1 + 0.1], {"south": "guard", "east": "guard", "west": "guard",
                                                         "up": "guard", "down": "guard"}, name="pickguard"))
    # 三个单线圈拾音器
    for y in (2.6, 4.2, 5.8):
        els.append(box([6.3, y, Z1 + 0.1], [9.7, y + 0.7, Z1 + 0.35], "pickup", name="pickup"))
    # 琴桥 + 旋钮 + 选择器
    els.append(box([6.1, 1.4, Z1 + 0.1], [9.9, 2.2, Z1 + 0.3], "chrome", name="bridge"))
    for x, y in ((10.3, 2.4), (10.9, 3.4), (11.3, 4.5)):
        els.append(box([x, y, Z1 + 0.1], [x + 0.7, y + 0.7, Z1 + 0.5], "pickup", name="knob"))
    els.append(el([10.0, 5.6, Z1 + 0.1], [10.3, 6.6, Z1 + 0.45], all_faces("pickup"),
                  rotation={"angle": -22.5, "axis": "z", "origin": [10.15, 6.1, Z1]}))
    # 琴颈 + 指板
    els.append(el([7.25, 7.4, 7.6], [8.75, 22.0, 8.4], {"north": ("maple", [0, 0, 1.5, 14.6], 0),
                                                        "east": ("maple", [0, 0, 0.8, 14.6], 0),
                                                        "west": ("maple", [0, 0, 0.8, 14.6], 0)}, name="neck"))
    els.append(el([7.25, 7.4, 8.4], [8.75, 22.0, 8.75], {"south": ("fret", [0, 0, 4, 16], 0),
                                                         "east": ("fret", [0, 0, 0.5, 16], 0),
                                                         "west": ("fret", [0, 0, 0.5, 16], 0)}, name="fretboard"))
    els.append(box([7.25, 22.0, 8.3], [8.75, 22.25, 8.8], "guard", name="nut"))
    # 琴头
    els.append(el([6.9, 22.0, 7.8], [9.9, 26.5, 8.35], {"south": ("head", [0, 0, 3, 4.5], 0),
                                                        "north": ("maple", [0, 0, 3, 4.5], 0),
                                                        "east": ("maple", [0, 0, 0.55, 4.5], 0),
                                                        "west": ("maple", [0, 0, 0.55, 4.5], 0),
                                                        "up": ("maple", [0, 0, 3, 0.55], 0)}, name="headstock"))
    # 6 个弦钮（单侧排列）
    for i in range(6):
        y = 22.4 + i * 0.68
        els.append(el([6.35, y, 7.85], [6.9, y + 0.45, 8.25], all_faces("chrome", up=None, down=None)))
        els.append(el([7.3, y + 0.1, 8.35], [7.55, y + 0.35, 8.6], all_faces("chrome", up=None, down=None)))
    # 琴弦
    els.append(el([7.45, 1.8, 8.82], [8.55, 22.25, 8.82], {"south": ("strings", [0, 0, 16, 16], 0),
                                                           "north": ("strings", [0, 0, 16, 16], 0)},
                  name="strings"))

    write_json("models/item/guitar_st", {
        "render_type": "minecraft:cutout",
        "textures": {"particle": f"{MOD}:item/guitar/body_sunburst", "body": f"{MOD}:item/guitar/body_sunburst",
                     "edge": f"{MOD}:item/guitar/body_edge", "guard": f"{MOD}:item/guitar/pickguard",
                     "pickup": f"{MOD}:item/guitar/pickup", "chrome": f"{MOD}:block/chrome",
                     "maple": f"{MOD}:item/guitar/maple", "fret": f"{MOD}:item/guitar/fretboard",
                     "head": f"{MOD}:item/guitar/headstock", "strings": f"{MOD}:item/guitar/strings"},
        "display": {
            "gui": {"rotation": [0, 0, -45], "translation": [-1.9, -1.9, 0], "scale": [0.5, 0.5, 0.5]},
            "ground": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.3, 0.3, 0.3]},
            "fixed": {"rotation": [0, 0, -45], "translation": [-1.9, -1.9, 0], "scale": [0.5, 0.5, 0.5]},
            # 第三人称由 GuitarBodyLayer 画在身上（见 tools/guitar_display.py）
            "thirdperson_righthand": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0, 0, 0]},
            "thirdperson_lefthand": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0, 0, 0]},
            "firstperson_righthand": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
            "firstperson_lefthand": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
        },
        "elements": els,
    })


def gen_shared_pedal_textures():
    save(tex_rubber_pad(), "item/pedal/rubber_pad")
    save(tex_led(True), "item/pedal/led_on")
    save(tex_led(False), "item/pedal/led_off")


# ------------------------------------------------------------------ 语言

LANG = {
    "zh_cn": {
        "block.riffcraft.pedalboard_medium": "中型效果器板",
        "block.riffcraft.pedalboard_large": "大型效果器板",
        "message.riffcraft.board_no_space": "放不下：这块板子需要往左连续 %s 格空位",
        "itemGroup.riffcraft": "RiffCraft 乐器",
        "block.riffcraft.amp_head_brit": "Crownwell CW100 英式箱头",
        "block.riffcraft.cabinet_brit_412": "Crownwell 412 箱体",
        "block.riffcraft.pedalboard_small": "小型效果器板",
        "item.riffcraft.guitar_st": "Cardinal ST 电吉他",
        "item.riffcraft.guitar_st.desc": "三单线圈 · 日落色琴身 · 枫木琴颈",
        "item.riffcraft.guitar_md28": "Marlowe MD-28 民谣吉他",
        "item.riffcraft.guitar_md28.desc": "D 型大桶身 · 云杉面板 · 玫瑰木背侧 · 压电拾音器",
        "item.riffcraft.guitar_gj200": "Gideon GJ-200 Jumbo 民谣吉他",
        "item.riffcraft.guitar_gj200.desc": "Jumbo 大琴身 · 日落色面板 · 火焰枫木背侧 · 雕花护板",
        "item.riffcraft.guitar_t814ce": "Talon T-814ce 缺角电箱吉他",
        "item.riffcraft.guitar_t814ce.desc": "大音乐厅缺角琴身 · 贝母音孔花 · 侧板前级",
        "item.riffcraft.pedal_verdant_od": "Verdant VD-9 过载",
        "item.riffcraft.pedal_ember_ds": "Ember DS-X 失真",
        "item.riffcraft.pedal_echolane_dl": "Echo Lane EL-3 模拟延迟",
        "item.riffcraft.pedal_halo_rv": "Halo HV-1 混响",
        "knob.riffcraft.drive": "驱动", "knob.riffcraft.tone": "音色", "knob.riffcraft.level": "音量",
        "knob.riffcraft.dist": "失真", "knob.riffcraft.time": "时间", "knob.riffcraft.feedback": "反馈",
        "knob.riffcraft.mix": "混合", "knob.riffcraft.decay": "衰减", "knob.riffcraft.gain": "增益",
        "knob.riffcraft.bass": "低音", "knob.riffcraft.middle": "中音", "knob.riffcraft.treble": "高音",
        "knob.riffcraft.presence": "临场感", "knob.riffcraft.master": "总音量",
        "tooltip.riffcraft.on": "● 开启", "tooltip.riffcraft.off": "○ 关闭",
        "tooltip.riffcraft.pedal_hint": "拿在手里：右键调旋钮；放下后：右键踩开关，潜行 + 右键调旋钮",
        "tooltip.riffcraft.board": "效果器板：%s", "tooltip.riffcraft.amp": "箱头：%s",
        "tooltip.riffcraft.guitar_hint": "左手拿吉他、右手拿拨片右键演奏 · 用乐器线连到效果器或箱头 · 手持吉他右键无线接收器配对",
        "message.riffcraft.linked_board": "吉他已连接到效果器板",
        "message.riffcraft.linked_amp": "已连接箱头（%s 只箱体）",
        "message.riffcraft.linked_amp_nocab": "已连接箱头，但下方没有同朝向的箱体，声音会很单薄",
        "message.riffcraft.unlinked": "已拔掉所有线",
        "message.riffcraft.board_full": "效果器板已满",
        "message.riffcraft.start": "开始弹奏（输入：%s）",
        "message.riffcraft.stop": "停止弹奏",
        "message.riffcraft.audio_error": "音频设备打开失败：%s（按 K 检查输入设置）",
        "gui.riffcraft.default_device": "系统默认",
        "gui.riffcraft.amp_no_cab": "未接箱体：叠在同朝向的箱体上，或用音箱线连接",
        "gui.riffcraft.amp_cabs": "已接箱体：%s 只",
        "gui.riffcraft.input": "输入 ◀", "gui.riffcraft.output": "◀ 输出",
        "gui.riffcraft.audio_settings": "RiffCraft 声卡设置",
        "gui.riffcraft.device": "输入：%s", "gui.riffcraft.channel": "输入通道：%s",
        "gui.riffcraft.buffer": "缓冲：%s 帧（%s ms）",
        "gui.riffcraft.input_gain": "输入增益", "gui.riffcraft.output_volume": "输出音量",
        "gui.riffcraft.group_others": "其他玩家", "gui.riffcraft.hear_others": "听其他玩家：%s",
        "gui.riffcraft.others_volume": "其他玩家音量", "gui.riffcraft.nobody_playing": "附近没有人在弹奏",
        "gui.riffcraft.mute": "静音", "gui.riffcraft.unmute": "取消静音", "gui.riffcraft.more_players": "还有 %s 位……",
        "gui.riffcraft.others_output": "其他玩家声音输出：%s",
        "gui.riffcraft.others_output.off": "空闲（附近有人弹奏时打开）", "gui.riffcraft.others_output.ok": "正常",
        "gui.riffcraft.share_live": "让附近玩家听到我：%s",
        "message.riffcraft.share_live_notice": "附近的玩家能听到你的演奏。按 K → 其他玩家 可以关闭。",
        "gui.riffcraft.others_output.retrying": "打不开，正在重试",
        "gui.riffcraft.others_output.gave_up": "不可用（在 选项 › 音乐和声音 › 设备 里换个设备可重试）",
        "message.riffcraft.remote_output_gave_up": "RiffCraft：无法另开一路音频输出来播放其他玩家的声音——在 选项 › 音乐和声音 › 设备 里换一下设备即可重试",
        "gui.riffcraft.test_start": "测试输入", "gui.riffcraft.test_stop": "停止测试",
        "gui.riffcraft.mac_hint": "macOS：若电平表不动，请在 系统设置 → 隐私与安全性 → 麦克风 中允许启动器",
        "gui.riffcraft.warning_echo": "为避免回声：① 关闭声卡/耳放/无线系统的\"直接监听\"；② 不要开启任何外接效果器、箱头或箱体模拟、IR；③ 只输入干净的吉他直入（DI）信号；④ 最好戴耳机，或让吉他远离电脑扬声器/音箱，否则高增益时吉他会拾到扬声器的声音，形成一下接一下的反馈回声。",
        "gui.riffcraft.output_device": "输出：%s",
        "gui.riffcraft.backend": "后端：%s",
        "gui.riffcraft.backend.auto": "自动",
        "gui.riffcraft.backend.coreaudio": "CoreAudio", "gui.riffcraft.backend.openal": "OpenAL", "gui.riffcraft.backend.wasapi": "WASAPI（低延迟）",
        "gui.riffcraft.backend.javasound": "Java Sound",
        "gui.riffcraft.wasapi_exclusive": "独占模式：%s",
        "gui.riffcraft.wasapi_exclusive.tip": "独占时其他程序不能同时使用这块声卡；游戏自己的声音所在的设备不会被独占",
        "gui.riffcraft.wasapi_retry": "重试 WASAPI",
        "gui.riffcraft.wasapi.mode.exclusive": "独占", "gui.riffcraft.wasapi.mode.shared_low": "共享低延迟",
        "gui.riffcraft.wasapi.mode.shared": "共享", "gui.riffcraft.wasapi.mode.openal": "OpenAL 回退",
        "gui.riffcraft.wasapi.split": "输入%s/输出%s",
        "gui.riffcraft.wasapi.status": "WASAPI %s · %s ms 周期 · 往返约 %s ms",
        "gui.riffcraft.wasapi.fallback": "WASAPI 未启用，已改用 OpenAL · %s",
        "gui.riffcraft.wasapi.idle": "WASAPI 低延迟：开始演奏后显示实际模式",
        "gui.riffcraft.wasapi.reason.render_game": "输出设备是游戏在用的设备",
        "gui.riffcraft.wasapi.reason.in_use": "设备被占用",
        "gui.riffcraft.wasapi.reason.not_allowed": "系统不允许独占",
        "gui.riffcraft.wasapi.reason.rate": "采样率不匹配",
        "gui.riffcraft.wasapi.reason.format": "设备不支持可用的独占格式",
        "gui.riffcraft.wasapi.reason.crash": "崩溃保护",
        "gui.riffcraft.wasapi.reason.error": "出错",
        "message.riffcraft.wasapi_crash": "RiffCraft：上次启动时 Windows 低延迟音频出错，本次已改用兼容模式。可在 K 菜单重试。",
        "gui.riffcraft.latency": "估算延迟：%s ms（%s）",
        "gui.riffcraft.echo_from_fx": "效果器板上开着延迟/混响，回声感可能来自它们",
        "gui.riffcraft.device_disconnected": "音频设备已断开",
        "gui.riffcraft.input_stalled": "输入设备送了一下数据就停了：试试 K 菜单换成 Java Sound 后端，或检查独占模式",
        "gui.riffcraft.input_stalled.openal": "输入设备送了一下数据就停了：试试 K 菜单换成 Java Sound 后端，或在 Windows 声音设置里关掉声卡的独占模式",
        "gui.riffcraft.input_stalled.javasound": "输入设备送了一下数据就停了：试试 K 菜单换成 OpenAL 后端，或在 Windows 声音设置里关掉声卡的独占模式",
        "gui.riffcraft.bt_handsfree": "这是蓝牙耳机的通话模式：音质差、延迟高。请改用有线设备，或只把耳机的「Stereo」一项当输出。",
        "gui.riffcraft.bt_handsfree.short": "蓝牙耳机通话模式：音质差、延迟高 [?]",
        "gui.riffcraft.bt_handsfree.mac": "用蓝牙耳机的麦克风会让耳机切到通话模式：音质差、延迟高。请换一个输入设备（声卡或电脑自带麦克风），耳机只当输出。",
        "item.riffcraft.pick": "拨片",
        "message.riffcraft.need_pick": "右手拿拨片，右键开始演奏",
        "message.riffcraft.guitar_offhand": "把吉他放在左手（副手）",
        "message.riffcraft.no_guitar": "左手没有吉他",
        "message.riffcraft.hold_hint": "左手拿吉他，右手拿拨片右键开始演奏",
        "key.riffcraft.footswitch": "踩钉",
        "message.riffcraft.footswitch_unbound": "踩钉还没绑定：潜行右键效果器板，在界面里点\"绑定\"",
        "message.riffcraft.footswitch_far": "绑定的效果器板太远或不在这个维度",
        "gui.riffcraft.bind_footswitch": "绑定",
        "gui.riffcraft.footswitch_bound": "✔踩钉",
        "message.riffcraft.footswitch_missing": "踩钉绑定的效果器板不见了，或那个槽位没有效果器",
        "item.riffcraft.instrument_cable_3m": "3 米乐器线",
        "item.riffcraft.instrument_cable_6m": "6 米乐器线",
        "item.riffcraft.patch_cable": "跳线",
        "item.riffcraft.speaker_cable": "音箱线",
        "entity.riffcraft.cable": "连接线",
        "jack.riffcraft.in": "输入",
        "jack.riffcraft.out": "输出",
        "jack.riffcraft.speaker_in": "音箱输入",
        "jack.riffcraft.speaker_out": "音箱输出",
        "jack.riffcraft.guitar": "吉他输出",
        "jack.riffcraft.of": "%s 的%s",
        "message.riffcraft.cable_first": "已插入：%s（再右键另一个插口）",
        "message.riffcraft.cable_done": "已连接：%s → %s",
        "message.riffcraft.cable_wrong": "接不上：%s 和 %s 不能用这种线连接",
        "message.riffcraft.cable_too_far": "太远了：这根线最长 %s 格",
        "message.riffcraft.cable_occupied": "%s 已经插着线了",
        "message.riffcraft.cable_no_jack": "这里没有这种线能插的插口",
        "message.riffcraft.cable_cleared": "已拔下线头",
        "message.riffcraft.cable_hint": "右键效果器/效果器板/箱头的插口插线；左手拿吉他时右键空气插在吉他上",
        "tooltip.riffcraft.cable_length": "最长 %s 格",
        "tooltip.riffcraft.cable_instrument": "连接 输出 → 输入（吉他、效果器、效果器板、箱头）",
        "tooltip.riffcraft.cable_speaker": "连接 箱头音箱输出 → 箱体",
        "tooltip.riffcraft.cable_hint": "右键两个插口连线 · 左键打线可取回 · 潜行右键空气拔下线头",
        "message.riffcraft.signal.no_cable_from_guitar": "%s 没有接线：用乐器线连到效果器或箱头，或配对无线接收器",
        "message.riffcraft.signal.dead_end": "%s 的输出没有接线",
        "message.riffcraft.signal.loop": "线路接成了环（%s）",
        "message.riffcraft.signal.no_amp": "没有接到箱头（%s）",
        "message.riffcraft.signal.wireless_out_of_range": "无线信号丢失：离%s太远",
        "message.riffcraft.wireless_paired": "已与无线接收器配对",
        "tooltip.riffcraft.wireless": "无线接收器：%s",
        "tooltip.riffcraft.wireless_none": "无线接收器：未配对",
        "block.riffcraft.pedal": "效果器",
        "block.riffcraft.wireless_receiver": "无线接收器",
        "block.riffcraft.recording_desk": "四轨录音台",
        "block.riffcraft.monitor_speaker": "监听音箱",
        "block.riffcraft.record_player": "唱机",
        "item.riffcraft.blank_disc": "空白唱片",
        "item.riffcraft.master_disc": "母带唱片",
        "tooltip.riffcraft.master_disc.summary": "%s BPM · %s 小节 · %s 轨",
        "tooltip.riffcraft.master_disc.shift_hint": "按住 Shift 查看详情",
        "tooltip.riffcraft.master_disc.artist": "艺人：%s",
        "tooltip.riffcraft.master_disc.producer": "制作人：%s",
        "tooltip.riffcraft.master_disc.recorders": "录音：%s",
        "tooltip.riffcraft.master_disc.recorders_more": "录音：%1$s，另有 %3$s 人",
        "tooltip.riffcraft.master_disc.notes": "备注：%s",
        "tooltip.riffcraft.master_disc.burned_at": "刻录日期：%s",
        "tooltip.riffcraft.master_disc.burned_by": "刻录者：%s",
        "tooltip.riffcraft.master_disc.burned_imported": "刻录者：导入",
        "tooltip.riffcraft.master_disc.untitled": "未命名",
        "gui.riffcraft.desk.record": "录音（预备拍 1 小节后开录）",
        "gui.riffcraft.desk.stop_record": "停止录音（这一条作废）",
        "gui.riffcraft.desk.play": "播放",
        "gui.riffcraft.desk.stop": "停止",
        "gui.riffcraft.desk.rewind": "回到开头",
        "gui.riffcraft.desk.metronome": "节拍器开关",
        "gui.riffcraft.desk.tempo": "速度（BPM）",
        "gui.riffcraft.desk.bars": "小节数",
        "gui.riffcraft.desk.mute": "静音",
        "gui.riffcraft.desk.solo": "独奏",
        "gui.riffcraft.desk.delete": "删除这条音轨",
        "gui.riffcraft.desk.volume": "音量",
        "gui.riffcraft.desk.add_member": "添加乐队成员（附近玩家）",
        "gui.riffcraft.desk.remove_member": "移除乐队成员",
        "gui.riffcraft.desk.clear": "清空全部音轨（之后才能改速度 / 小节数）",
        "gui.riffcraft.desk.prev_page": "上一页音轨",
        "gui.riffcraft.desk.next_page": "下一页音轨",
        "gui.riffcraft.desk.name": "歌名",
        "gui.riffcraft.desk.name_hint": "歌名（回车保存）",
        "gui.riffcraft.desk.export": "导出 WAV",
        "gui.riffcraft.desk.export_hint": "把一轮 loop 混成立体声 WAV，存到 riffcraft/exports",
        "gui.riffcraft.desk.export_downloading": "还在下载 %s 条音轨，下载完才能导出",
        "gui.riffcraft.desk.export_empty": "还没有音轨可以导出",
        "gui.riffcraft.desk.export_busy": "正在导出……",
        "gui.riffcraft.desk.export_done": "已导出 WAV：%s（点击打开）",
        "gui.riffcraft.desk.export_failed": "导出 WAV 失败：%s",
        "gui.riffcraft.desk.burn": "刻录唱片",
        "gui.riffcraft.desk.burn_hint": "用背包里的 1 张空白唱片，把这首歌刻成母带唱片（之后改录音台不影响唱片）",
        "riffcraft.disc.burned": "已刻录母带唱片：%s",
        "riffcraft.record_player.missing": "这张唱片的录音不在这个世界里，放不进去",
        "riffcraft.record_player.inserted": "正在播放：%s",
        "riffcraft.disc.error.no_blank": "背包里没有空白唱片",
        "riffcraft.disc.error.nothing_to_burn": "还没有音轨可以刻录",
        "riffcraft.disc.error.busy": "正在录音，录完才能刻录",
        "riffcraft.disc.error.io": "刻录失败：无法写入唱片文件（详见服务器日志）",
        "riffcraft.disc.error.cooldown": "太快了，请稍等几秒再试",
        "riffcraft.disc.error.unavailable": "这台服务器上无法刻录唱片（详见服务器日志）",
        # 唱片刻录机（J3 Task 11）
        "block.riffcraft.disc_burner": "唱片刻录机",
        "gui.riffcraft.burner.export": "导出 .riffsong",
        "gui.riffcraft.burner.label_color": "标签颜色：%s",
        "gui.riffcraft.burner.disc_none": "主手拿一张母带唱片",
        "gui.riffcraft.burner.disc_invalid": "这张唱片没有录音数据",
        "gui.riffcraft.burner.idle": "就绪",
        "gui.riffcraft.burner.ready": "可以导出",
        "gui.riffcraft.burner.exporting": "正在导出… %s%%",
        "gui.riffcraft.burner.saved": "已保存：%s",
        "gui.riffcraft.burner.failed": "导出失败：%s",
        "riffcraft.disc.error.not_holding": "主手要拿着母带唱片",
        "riffcraft.disc.error.invalid": "这张母带唱片没有录音数据，不能导出或换颜色",
        "riffcraft.disc.error.too_far": "离刻录机太远了",
        "riffcraft.disc.error.missing": "这张唱片的录音不在这个世界里，无法导出",
        "riffcraft.disc.error.exporting": "已经有一个导出在进行，请等它完成",
        "riffcraft.disc.error.unknown_color": "没有这种标签颜色",
        "riffcraft.disc.export_started": "开始导出：%s",
        "riffcraft.disc.export_done": "唱片已导出：%s",
        "riffcraft.disc.export_failed": "唱片导出失败：%s",
        "riffcraft.disc.export_bad_transfer": "传输出错（%s），什么也没写",
        "riffcraft.disc.export_write_failed": "无法写入文件（%s）",
        "riffcraft.riffsong.error.bad_field": "字段格式不对（%s）",
        "riffcraft.riffsong.error.bad_file": "文件内容不对（%s）",
        "riffcraft.riffsong.error.bad_json": "歌曲信息不是合法的 JSON（%s）",
        "riffcraft.riffsong.error.bad_label_color": "标签颜色不认识（%s）",
        "riffcraft.riffsong.error.bad_magic": "不是 .riffsong 文件%s",
        "riffcraft.riffsong.error.bad_opus": "音频数据损坏（%s）",
        "riffcraft.riffsong.error.bad_section": "文件分段损坏（%s）",
        "riffcraft.riffsong.error.bad_skin": "外观数据不对（%s）",
        "riffcraft.riffsong.error.bad_timeline": "时间线不对（%s）",
        "riffcraft.riffsong.error.duplicate_field": "字段重复（%s）",
        "riffcraft.riffsong.error.file_too_large": "文件太大（%s）",
        "riffcraft.riffsong.error.json_too_large": "歌曲信息太大（%s）",
        "riffcraft.riffsong.error.loop_too_long": "循环段太长（%s）",
        "riffcraft.riffsong.error.missing_field": "缺少字段（%s）",
        "riffcraft.riffsong.error.opus_too_long": "音频太长（%s）",
        "riffcraft.riffsong.error.song_size": "歌曲太大（%s）",
        "riffcraft.riffsong.error.too_many_tracks": "音轨太多（%s）",
        "riffcraft.riffsong.error.track_limit": "超过音轨上限（%s）",
        "riffcraft.riffsong.error.track_too_long": "音轨太长（%s）",
        "riffcraft.riffsong.error.trailing_bytes": "文件末尾有多余数据%s",
        "riffcraft.riffsong.error.truncated": "文件不完整%s",
        "riffcraft.riffsong.error.unknown_field": "不认识的字段（%s）",
        "riffcraft.riffsong.error.unsupported_version": "不支持的文件版本（%s）",
        "riffcraft.riffsong.error.unreadable": "无法读取这个文件%s",
        "riffcraft.disc.error.too_large": "这张唱片太大，无法导出",
        "riffcraft.disc.import.disabled": "这台服务器关闭了唱片导入",
        "riffcraft.disc.import.in_progress": "已经有一个导入在进行，请等它完成",
        "riffcraft.disc.import.too_large": "文件太大，这台服务器最多接受 %s 字节",
        "riffcraft.disc.import.bad_transfer": "传输出错，这次导入作废，什么也没写",
        "riffcraft.disc.import.timeout": "上传太久没有进展，这次导入作废",
        "riffcraft.disc.import.done": "已导入：%s",
        "riffcraft.disc.import.cooldown": "导入太频繁，请稍后再试",
        "riffcraft.disc.import.daily_cap": "今天的导入次数用完了",
        "riffcraft.disc.import.no_response": "服务器没有回应，这次导入作废",
        "riffcraft.disc.import.io": "导入失败：无法写入唱片文件（详见服务器日志）",
        "riffcraft.disc.import.server_busy": "服务器上同时导入的人太多，请稍后再试",
        "riffcraft.disc.import.burner_gone": "刻录机不见了，这次导入作废",
        "gui.riffcraft.burner.import": "导入…",
        "gui.riffcraft.burner.import_title": "导入 .riffsong",
        "gui.riffcraft.burner.import_start": "导入",
        "gui.riffcraft.burner.no_files": "riffcraft/songs 文件夹里没有 .riffsong 文件",
        "gui.riffcraft.burner.import_unavailable": "这台服务器不支持导入",
        "gui.riffcraft.burner.import_disabled": "这台服务器关闭了导入",
        "gui.riffcraft.burner.import_daily_cap": "今天的导入次数用完了",
        "gui.riffcraft.burner.import_cooldown": "请等 %s 秒再导入",
        "gui.riffcraft.burner.import_no_blank": "背包里需要一张空白唱片",
        "gui.riffcraft.burner.import_pick": "选一个文件",
        "gui.riffcraft.burner.import_problems": "这个文件有问题，不能导入",
        "gui.riffcraft.burner.import_ok": "《%s》，%s 条音轨，可以导入",
        "gui.riffcraft.burner.import_ready": "可以导入",
        "gui.riffcraft.burner.importing": "正在上传… %s%%",
        "gui.riffcraft.burner.import_done": "已导入：%s",
        "gui.riffcraft.burner.import_failed": "导入失败：%s",
        "gui.riffcraft.burner.more_problems": "……还有 %s 个问题",
        "gui.riffcraft.desk.waiting": "正在连接录音台……",
        "gui.riffcraft.desk.playing": "▶ 播放中 · %s 条音轨",
        "gui.riffcraft.desk.stopped": "■ 已停止 · %s 条音轨",
        "gui.riffcraft.desk.count_in": "%s：预备拍，还有 %s 秒",
        "gui.riffcraft.desk.count_in_nosync": "%s：预备拍",
        "gui.riffcraft.desk.recording": "%s：录音中，还有 %s 秒",
        "gui.riffcraft.desk.recording_nosync": "%s：录音中",
        "gui.riffcraft.desk.uploading": "%s：上传中（最多再等 %s 秒）",
        "gui.riffcraft.desk.uploading_nosync": "%s：上传中",
        "gui.riffcraft.desk.band": "你：%s · 乐队：%s",
        "gui.riffcraft.desk.role.leader": "队长",
        "gui.riffcraft.desk.role.member": "成员",
        "gui.riffcraft.desk.role.outsider": "听众",
        "gui.riffcraft.desk.clear_title": "清空全部音轨？",
        "gui.riffcraft.desk.clear_confirm": "所有音轨都会被删除，不能恢复。",
        "gui.riffcraft.desk.delete_title": "删除音轨？",
        "gui.riffcraft.desk.delete_confirm": "再点一次删除 %s 录的这条音轨（不能恢复）",
        "gui.riffcraft.desk.add_title": "添加附近的玩家",
        "gui.riffcraft.desk.remove_title": "移除乐队成员",
        "gui.riffcraft.desk.nobody_nearby": "附近 16 格内没有其他玩家",
        "gui.riffcraft.desk.no_members": "除队长外还没有成员",
        "gui.riffcraft.desk.more": "更多",
        "gui.riffcraft.desk.more_hint": "成员、歌名、唱片信息、清空、导出 WAV、刻录唱片",
        "gui.riffcraft.desk.close": "关闭",
        "gui.riffcraft.desk.input_on": "吉他已连接",
        "gui.riffcraft.desk.input_off": "吉他未连接",
        "gui.riffcraft.desk.input_hint": "未连接吉他输入：按 K 打开设置选择输入设备",
        "gui.riffcraft.desk.input_on_hint": "吉他输入已连接（设备、增益、延迟在 K 菜单里改）",
        "gui.riffcraft.desk.add_track": "新建音轨",
        "gui.riffcraft.desk.add_rec": "录一条吉他",
        "gui.riffcraft.desk.delete_again": "再点一次删除",
        "gui.riffcraft.desk.clear_again": "再点一次清空",
        "gui.riffcraft.desk.no_tracks": "还没有音轨：点「新建音轨」录第一条",
        "gui.riffcraft.desk.page": "%s/%s",
        "gui.riffcraft.desk.led_play": "播放灯",
        "gui.riffcraft.desk.led_rec": "录音灯（预备拍时闪）",
        "gui.riffcraft.desk.led_amber": "上传灯（录完上传时闪）",
        "gui.riffcraft.desk.drawer.members": "成员",
        "gui.riffcraft.desk.drawer.rename": "改歌名",
        "gui.riffcraft.desk.drawer.credits": "唱片信息",
        "gui.riffcraft.desk.drawer.clear": "清空",
        "gui.riffcraft.desk.drawer.export_wav": "导出 WAV",
        "gui.riffcraft.desk.drawer.burn": "刻录唱片",
        "gui.riffcraft.desk.leader_only": "只有队长能改",
        "gui.riffcraft.desk.burn_no_blank": "背包里需要一张空白唱片",
        "gui.riffcraft.desk.burn_busy": "有人在录音，录完再刻",
        "gui.riffcraft.desk.members_title": "乐队成员（点名字移除）",
        "gui.riffcraft.desk.nearby_title": "附近玩家（点名字加入）",
        "gui.riffcraft.desk.rename_title": "歌名",
        "gui.riffcraft.desk.credits_title": "唱片信息（刻录时写进唱片）",
        "gui.riffcraft.desk.credits.artist": "艺人",
        "gui.riffcraft.desk.credits.producer": "制作人",
        "gui.riffcraft.desk.credits.notes": "备注",
        "gui.riffcraft.desk.save": "保存",
        "gui.riffcraft.desk.back": "返回",
        "gui.riffcraft.burner.reading": "正在读取……",
        "gui.riffcraft.burner.info": "%s BPM · %s 小节 · %s 轨",
        "gui.riffcraft.burner.export_busy": "正在导出",
        "gui.riffcraft.burner.export_hint": "把主手的母带唱片导出成 .riffsong 文件（存到 riffcraft/songs）",
        "gui.riffcraft.burner.import_hint": "用一张空白唱片，把选中的 .riffsong 刻成母带唱片",
        "gui.riffcraft.burner.importing_bg": "正在上传… %s%%（关掉界面也会继续）",
        "gui.riffcraft.burner.close": "关闭",
        "gui.riffcraft.input_fallback": "没找到设定的输入设备「%s」（没连上？），已改用「%s」",
        "gui.riffcraft.output_fallback": "没找到设定的输出设备「%s」，已改用「%s」",
        "gui.riffcraft.in_use": "正在使用：输入 %s · 输出 %s",
        "tooltip.riffcraft.hold_shift": "按住 Shift 查看详细参数",
        "tooltip.riffcraft.legacy": "旧版物品（新版本请从物品栏拿取）",
        "section.riffcraft.electric": "电吉他",
        "section.riffcraft.acoustic": "木吉他",
        "section.riffcraft.pedals": "效果器",
        "section.riffcraft.boards": "效果器板",
        "section.riffcraft.amps": "音箱",
        "section.riffcraft.studio": "录音",
        "section.riffcraft.accessories": "连接线与配件",
        "key.riffcraft.audio_settings": "打开声卡设置", "key.categories.riffcraft": "RiffCraft",
    },
    "en_us": {
        "block.riffcraft.pedalboard_medium": "Medium Pedalboard",
        "block.riffcraft.pedalboard_large": "Large Pedalboard",
        "message.riffcraft.board_no_space": "Not enough room: this board needs %s free blocks to the left",
        "itemGroup.riffcraft": "RiffCraft Instruments",
        "block.riffcraft.amp_head_brit": "Crownwell CW100 British Head",
        "block.riffcraft.cabinet_brit_412": "Crownwell 412 Cabinet",
        "block.riffcraft.pedalboard_small": "Small Pedalboard",
        "item.riffcraft.guitar_st": "Cardinal ST Electric Guitar",
        "item.riffcraft.guitar_st.desc": "Three single-coils · Sunburst body · Maple neck",
        "item.riffcraft.guitar_md28": "Marlowe MD-28 Acoustic Guitar",
        "item.riffcraft.guitar_md28.desc": "Dreadnought · Spruce top · Rosewood back & sides · Piezo pickup",
        "item.riffcraft.guitar_gj200": "Gideon GJ-200 Jumbo Acoustic",
        "item.riffcraft.guitar_gj200.desc": "Super jumbo · Sunburst top · Flamed maple back & sides · Engraved guard",
        "item.riffcraft.guitar_t814ce": "Talon T-814ce Cutaway Acoustic-Electric",
        "item.riffcraft.guitar_t814ce.desc": "Grand auditorium cutaway · Shell rosette · Side-mounted preamp",
        "item.riffcraft.pedal_verdant_od": "Verdant VD-9 Overdrive",
        "item.riffcraft.pedal_ember_ds": "Ember DS-X Distortion",
        "item.riffcraft.pedal_echolane_dl": "Echo Lane EL-3 Analog Delay",
        "item.riffcraft.pedal_halo_rv": "Halo HV-1 Reverb",
        "knob.riffcraft.drive": "Drive", "knob.riffcraft.tone": "Tone", "knob.riffcraft.level": "Level",
        "knob.riffcraft.dist": "Dist", "knob.riffcraft.time": "Time", "knob.riffcraft.feedback": "Repeats",
        "knob.riffcraft.mix": "Mix", "knob.riffcraft.decay": "Decay", "knob.riffcraft.gain": "Gain",
        "knob.riffcraft.bass": "Bass", "knob.riffcraft.middle": "Middle", "knob.riffcraft.treble": "Treble",
        "knob.riffcraft.presence": "Presence", "knob.riffcraft.master": "Master",
        "tooltip.riffcraft.on": "● On", "tooltip.riffcraft.off": "○ Off",
        "tooltip.riffcraft.pedal_hint": "In hand: right-click to adjust · placed: right-click to stomp, sneak + right-click to adjust",
        "tooltip.riffcraft.board": "Pedalboard: %s", "tooltip.riffcraft.amp": "Amp: %s",
        "tooltip.riffcraft.guitar_hint": "Guitar in off hand, pick in main hand, right-click to play · run an instrument cable to a pedal or amp · right-click a wireless receiver with the guitar to pair",
        "message.riffcraft.linked_board": "Guitar plugged into pedalboard",
        "message.riffcraft.linked_amp": "Plugged into amp (%s cabinet(s))",
        "message.riffcraft.linked_amp_nocab": "Plugged into amp, but no matching cabinet below it",
        "message.riffcraft.unlinked": "Unplugged all cables",
        "message.riffcraft.board_full": "Pedalboard is full",
        "message.riffcraft.start": "Playing (input: %s)",
        "message.riffcraft.stop": "Stopped playing",
        "message.riffcraft.audio_error": "Audio device failed: %s (press K to check input settings)",
        "gui.riffcraft.default_device": "System default",
        "gui.riffcraft.amp_no_cab": "Not a full stack: place the head on top of a cabinet facing the same way",
        "gui.riffcraft.amp_cabs": "Stack formed: %s x 4x12 cabinet(s)",
        "gui.riffcraft.input": "In ◀", "gui.riffcraft.output": "◀ Out",
        "gui.riffcraft.audio_settings": "RiffCraft Audio Interface",
        "gui.riffcraft.device": "Input: %s", "gui.riffcraft.channel": "Channel: %s",
        "gui.riffcraft.buffer": "Buffer: %s frames (%s ms)",
        "gui.riffcraft.input_gain": "Input gain", "gui.riffcraft.output_volume": "Output volume",
        "gui.riffcraft.group_others": "Other players", "gui.riffcraft.hear_others": "Hear others: %s",
        "gui.riffcraft.others_volume": "Others' volume", "gui.riffcraft.nobody_playing": "Nobody nearby is playing",
        "gui.riffcraft.mute": "Mute", "gui.riffcraft.unmute": "Unmute", "gui.riffcraft.more_players": "+%s more",
        "gui.riffcraft.others_output": "Others' audio output: %s",
        "gui.riffcraft.others_output.off": "idle (opens when someone nearby plays)", "gui.riffcraft.others_output.ok": "working",
        "gui.riffcraft.share_live": "Let nearby players hear me: %s",
        "message.riffcraft.share_live_notice": "Nearby players can hear your playing. K → Other players to turn this off.",
        "gui.riffcraft.others_output.retrying": "can't open, retrying",
        "gui.riffcraft.others_output.gave_up": "unavailable (change Options › Sound › Device to retry)",
        "message.riffcraft.remote_output_gave_up": "RiffCraft: can't open a second audio output for hearing other players — change Options › Sound › Device to retry",
        "gui.riffcraft.test_start": "Test input", "gui.riffcraft.test_stop": "Stop test",
        "gui.riffcraft.mac_hint": "macOS: if the meter stays still, allow your launcher under Privacy & Security → Microphone",
        "gui.riffcraft.warning_echo": "To avoid echo: ① turn off Direct Monitor on your interface/headphone amp/wireless; ② don't use any external pedals, amp or cab simulation, or IRs; ③ feed only a clean DI guitar signal; ④ use headphones or keep the guitar away from your speakers — at high gain the pickups hear the speakers and you get repeating feedback echoes.",
        "gui.riffcraft.output_device": "Output: %s",
        "gui.riffcraft.backend": "Backend: %s",
        "gui.riffcraft.backend.auto": "Auto",
        "gui.riffcraft.backend.coreaudio": "CoreAudio", "gui.riffcraft.backend.openal": "OpenAL", "gui.riffcraft.backend.wasapi": "WASAPI",
        "gui.riffcraft.backend.javasound": "Java Sound",
        "gui.riffcraft.wasapi_exclusive": "Exclusive mode: %s",
        "gui.riffcraft.wasapi_exclusive.tip": "While exclusive, other programs cannot use this sound card at the same time. The device the game's own sound plays through is never taken exclusively.",
        "gui.riffcraft.wasapi_retry": "Retry WASAPI",
        "gui.riffcraft.wasapi.mode.exclusive": "exclusive", "gui.riffcraft.wasapi.mode.shared_low": "shared low-latency",
        "gui.riffcraft.wasapi.mode.shared": "shared", "gui.riffcraft.wasapi.mode.openal": "OpenAL fallback",
        "gui.riffcraft.wasapi.split": "in %s / out %s",
        "gui.riffcraft.wasapi.status": "WASAPI %s · %s ms period · ~%s ms round trip",
        "gui.riffcraft.wasapi.fallback": "WASAPI not in use, using OpenAL · %s",
        "gui.riffcraft.wasapi.idle": "WASAPI low latency: the actual mode shows once you play",
        "gui.riffcraft.wasapi.reason.render_game": "output is the game's device",
        "gui.riffcraft.wasapi.reason.in_use": "device in use",
        "gui.riffcraft.wasapi.reason.not_allowed": "exclusive not allowed",
        "gui.riffcraft.wasapi.reason.rate": "sample rate mismatch",
        "gui.riffcraft.wasapi.reason.format": "no supported exclusive format",
        "gui.riffcraft.wasapi.reason.crash": "crash protection",
        "gui.riffcraft.wasapi.reason.error": "error",
        "message.riffcraft.wasapi_crash": "RiffCraft: Windows low-latency audio failed on the last launch, so compatibility mode is used this time. You can retry from the K menu.",
        "gui.riffcraft.latency": "Estimated latency: %s ms (%s)",
        "gui.riffcraft.echo_from_fx": "A delay or reverb is on in your chain — the echo may come from it",
        "gui.riffcraft.device_disconnected": "Audio device disconnected",
        "gui.riffcraft.input_stalled": "The input device stopped delivering audio: try the Java Sound backend in the K menu, or disable exclusive mode.",
        "gui.riffcraft.input_stalled.openal": "The input device stopped delivering audio: try the Java Sound backend in the K menu, or turn off exclusive mode for the interface in Windows sound settings.",
        "gui.riffcraft.input_stalled.javasound": "The input device stopped delivering audio: try the OpenAL backend in the K menu, or turn off exclusive mode for the interface in Windows sound settings.",
        "gui.riffcraft.bt_handsfree": "This is a Bluetooth headset's call mode: poor sound and high latency. Use a wired device, or pick only the headphones' \"Stereo\" entry as output.",
        "gui.riffcraft.bt_handsfree.short": "Bluetooth call mode: poor sound, high latency [?]",
        "gui.riffcraft.bt_handsfree.mac": "Using a Bluetooth headset's microphone switches it to call mode: poor sound and high latency. Choose another input (your audio interface or the built-in mic) and keep the headset as output only.",
        "item.riffcraft.pick": "Guitar Pick",
        "message.riffcraft.need_pick": "Hold a pick in your main hand and right-click to play",
        "message.riffcraft.guitar_offhand": "Put the guitar in your off hand",
        "message.riffcraft.no_guitar": "No guitar in your off hand",
        "message.riffcraft.hold_hint": "Guitar in off hand, pick in main hand, then right-click",
        "key.riffcraft.footswitch": "Footswitch",
        "message.riffcraft.footswitch_unbound": "Footswitch not bound: sneak-right-click a pedalboard and press \"Bind\"",
        "message.riffcraft.footswitch_far": "The bound pedalboard is too far away or in another dimension",
        "gui.riffcraft.bind_footswitch": "Bind",
        "gui.riffcraft.footswitch_bound": "✔Foot",
        "message.riffcraft.footswitch_missing": "The footswitch's pedalboard is gone, or that slot has no pedal",
        "item.riffcraft.instrument_cable_3m": "Instrument Cable (3 m)",
        "item.riffcraft.instrument_cable_6m": "Instrument Cable (6 m)",
        "item.riffcraft.patch_cable": "Patch Cable",
        "item.riffcraft.speaker_cable": "Speaker Cable",
        "entity.riffcraft.cable": "Cable",
        "jack.riffcraft.in": "Input",
        "jack.riffcraft.out": "Output",
        "jack.riffcraft.speaker_in": "Speaker In",
        "jack.riffcraft.speaker_out": "Speaker Out",
        "jack.riffcraft.guitar": "Guitar output",
        "jack.riffcraft.of": "%s %s",
        "message.riffcraft.cable_first": "Plugged into %s (now right-click another jack)",
        "message.riffcraft.cable_done": "Connected: %s → %s",
        "message.riffcraft.cable_wrong": "Can't connect %s and %s with this cable",
        "message.riffcraft.cable_too_far": "Too far: this cable reaches %s blocks",
        "message.riffcraft.cable_occupied": "%s already has a cable",
        "message.riffcraft.cable_no_jack": "No jack here for this cable",
        "message.riffcraft.cable_cleared": "Unplugged the loose end",
        "message.riffcraft.cable_hint": "Right-click a jack on a pedal, pedalboard or amp; with the guitar in your off hand, right-click air to plug into it",
        "tooltip.riffcraft.cable_length": "Reaches %s blocks",
        "tooltip.riffcraft.cable_instrument": "Connects Output → Input (guitar, pedals, pedalboards, amps)",
        "tooltip.riffcraft.cable_speaker": "Connects amp Speaker Out → cabinet",
        "tooltip.riffcraft.cable_hint": "Right-click two jacks · hit the cable to take it back · sneak-right-click air to drop the loose end",
        "message.riffcraft.signal.no_cable_from_guitar": "%s isn't plugged in: run an instrument cable to a pedal or amp, or pair a wireless receiver",
        "message.riffcraft.signal.dead_end": "Nothing is plugged into %s's output",
        "message.riffcraft.signal.loop": "The cables form a loop (%s)",
        "message.riffcraft.signal.no_amp": "Not connected to an amp (%s)",
        "message.riffcraft.signal.wireless_out_of_range": "Wireless signal lost: too far from the %s",
        "message.riffcraft.wireless_paired": "Paired with the wireless receiver",
        "tooltip.riffcraft.wireless": "Wireless receiver: %s",
        "tooltip.riffcraft.wireless_none": "Wireless receiver: not paired",
        "block.riffcraft.pedal": "Pedal",
        "block.riffcraft.wireless_receiver": "Wireless Receiver",
        "block.riffcraft.recording_desk": "Four-Track Recording Desk",
        "block.riffcraft.monitor_speaker": "Monitor Speaker",
        "block.riffcraft.record_player": "Record Player",
        "item.riffcraft.blank_disc": "Blank Disc",
        "item.riffcraft.master_disc": "Master Disc",
        "tooltip.riffcraft.master_disc.summary": "%s BPM · %s bars · %s tracks",
        "tooltip.riffcraft.master_disc.shift_hint": "Hold Shift for details",
        "tooltip.riffcraft.master_disc.artist": "Artist: %s",
        "tooltip.riffcraft.master_disc.producer": "Producer: %s",
        "tooltip.riffcraft.master_disc.recorders": "Recorded by: %s",
        "tooltip.riffcraft.master_disc.recorders_more": "Recorded by: %1$s and %3$s more",
        "tooltip.riffcraft.master_disc.notes": "Notes: %s",
        "tooltip.riffcraft.master_disc.burned_at": "Burned on: %s",
        "tooltip.riffcraft.master_disc.burned_by": "Burned by: %s",
        "tooltip.riffcraft.master_disc.burned_imported": "Burned by: imported",
        "tooltip.riffcraft.master_disc.untitled": "Untitled",
        "gui.riffcraft.desk.record": "Record (one-bar count-in first)",
        "gui.riffcraft.desk.stop_record": "Stop recording (discard this take)",
        "gui.riffcraft.desk.play": "Play",
        "gui.riffcraft.desk.stop": "Stop",
        "gui.riffcraft.desk.rewind": "Back to the start",
        "gui.riffcraft.desk.metronome": "Metronome on/off",
        "gui.riffcraft.desk.tempo": "Tempo (BPM)",
        "gui.riffcraft.desk.bars": "Bars",
        "gui.riffcraft.desk.mute": "Mute",
        "gui.riffcraft.desk.solo": "Solo",
        "gui.riffcraft.desk.delete": "Delete this track",
        "gui.riffcraft.desk.volume": "Volume",
        "gui.riffcraft.desk.add_member": "Add a band member (nearby players)",
        "gui.riffcraft.desk.remove_member": "Remove a band member",
        "gui.riffcraft.desk.clear": "Clear all tracks (unlocks tempo and length)",
        "gui.riffcraft.desk.prev_page": "Previous tracks",
        "gui.riffcraft.desk.next_page": "Next tracks",
        "gui.riffcraft.desk.name": "Song name",
        "gui.riffcraft.desk.name_hint": "Song name (Enter to save)",
        "gui.riffcraft.desk.export": "Export WAV",
        "gui.riffcraft.desk.export_hint": "Mix one loop to a stereo WAV in riffcraft/exports",
        "gui.riffcraft.desk.export_downloading": "Downloading %s tracks; export when they finish",
        "gui.riffcraft.desk.export_empty": "No tracks to export yet",
        "gui.riffcraft.desk.export_busy": "Exporting...",
        "gui.riffcraft.desk.export_done": "Exported WAV: %s (click to open)",
        "gui.riffcraft.desk.export_failed": "WAV export failed: %s",
        "gui.riffcraft.desk.burn": "Burn Disc",
        "gui.riffcraft.desk.burn_hint": "Use 1 blank disc from your inventory to burn this song to a master disc (later desk edits leave the disc unchanged)",
        "riffcraft.disc.burned": "Burned master disc: %s",
        "riffcraft.record_player.missing": "This disc's recording is not in this world; it cannot be played here",
        "riffcraft.record_player.inserted": "Now playing: %s",
        "riffcraft.disc.error.no_blank": "No blank disc in your inventory",
        "riffcraft.disc.error.nothing_to_burn": "No tracks to burn yet",
        "riffcraft.disc.error.busy": "Recording in progress; burn when it finishes",
        "riffcraft.disc.error.io": "Burn failed: cannot write the disc files (see the server log)",
        "riffcraft.disc.error.cooldown": "Too fast; wait a few seconds and try again",
        "riffcraft.disc.error.unavailable": "Disc burning is unavailable on this server (see the server log)",
        # Disc burner (J3 Task 11)
        "block.riffcraft.disc_burner": "Disc Burner",
        "gui.riffcraft.burner.export": "Export .riffsong",
        "gui.riffcraft.burner.label_color": "Label colour: %s",
        "gui.riffcraft.burner.disc_none": "Hold a master disc in your main hand",
        "gui.riffcraft.burner.disc_invalid": "This disc has no recording",
        "gui.riffcraft.burner.idle": "Ready",
        "gui.riffcraft.burner.ready": "Ready to export",
        "gui.riffcraft.burner.exporting": "Exporting… %s%%",
        "gui.riffcraft.burner.saved": "Saved: %s",
        "gui.riffcraft.burner.failed": "Export failed: %s",
        "riffcraft.disc.error.not_holding": "Hold a master disc in your main hand",
        "riffcraft.disc.error.invalid": "This master disc has no recording; it cannot be exported or recoloured",
        "riffcraft.disc.error.too_far": "Too far from the disc burner",
        "riffcraft.disc.error.missing": "This disc's recording is not in this world; it cannot be exported",
        "riffcraft.disc.error.exporting": "An export is already in progress; wait for it to finish",
        "riffcraft.disc.error.unknown_color": "Unknown label colour",
        "riffcraft.disc.export_started": "Exporting: %s",
        "riffcraft.disc.export_done": "Disc exported: %s",
        "riffcraft.disc.export_failed": "Disc export failed: %s",
        "riffcraft.disc.export_bad_transfer": "Transfer error (%s); nothing was written",
        "riffcraft.disc.export_write_failed": "Cannot write the file (%s)",
        "riffcraft.riffsong.error.bad_field": "Malformed field (%s)",
        "riffcraft.riffsong.error.bad_file": "Invalid file contents (%s)",
        "riffcraft.riffsong.error.bad_json": "Song info is not valid JSON (%s)",
        "riffcraft.riffsong.error.bad_label_color": "Unknown label colour (%s)",
        "riffcraft.riffsong.error.bad_magic": "Not a .riffsong file%s",
        "riffcraft.riffsong.error.bad_opus": "Corrupt audio data (%s)",
        "riffcraft.riffsong.error.bad_section": "Corrupt file section (%s)",
        "riffcraft.riffsong.error.bad_skin": "Invalid appearance data (%s)",
        "riffcraft.riffsong.error.bad_timeline": "Invalid timeline (%s)",
        "riffcraft.riffsong.error.duplicate_field": "Duplicate field (%s)",
        "riffcraft.riffsong.error.file_too_large": "File too large (%s)",
        "riffcraft.riffsong.error.json_too_large": "Song info too large (%s)",
        "riffcraft.riffsong.error.loop_too_long": "Loop too long (%s)",
        "riffcraft.riffsong.error.missing_field": "Missing field (%s)",
        "riffcraft.riffsong.error.opus_too_long": "Audio too long (%s)",
        "riffcraft.riffsong.error.song_size": "Song too large (%s)",
        "riffcraft.riffsong.error.too_many_tracks": "Too many tracks (%s)",
        "riffcraft.riffsong.error.track_limit": "Over the track limit (%s)",
        "riffcraft.riffsong.error.track_too_long": "Track too long (%s)",
        "riffcraft.riffsong.error.trailing_bytes": "Extra data at the end of the file%s",
        "riffcraft.riffsong.error.truncated": "File is incomplete%s",
        "riffcraft.riffsong.error.unknown_field": "Unknown field (%s)",
        "riffcraft.riffsong.error.unsupported_version": "Unsupported file version (%s)",
        "riffcraft.riffsong.error.unreadable": "Cannot read this file%s",
        "riffcraft.disc.error.too_large": "This disc is too large to export",
        "riffcraft.disc.import.disabled": "Disc import is turned off on this server",
        "riffcraft.disc.import.in_progress": "An import is already in progress; wait for it to finish",
        "riffcraft.disc.import.too_large": "File too large; this server accepts at most %s bytes",
        "riffcraft.disc.import.bad_transfer": "Transfer error; this import was cancelled and nothing was written",
        "riffcraft.disc.import.timeout": "The upload stalled; this import was cancelled",
        "riffcraft.disc.import.done": "Imported: %s",
        "riffcraft.disc.import.cooldown": "Importing too often; try again in a moment",
        "riffcraft.disc.import.daily_cap": "You have used up today's imports",
        "riffcraft.disc.import.no_response": "The server did not answer; this import was cancelled",
        "riffcraft.disc.import.io": "Import failed: cannot write the disc files (see the server log)",
        "riffcraft.disc.import.server_busy": "Too many imports are running on this server; try again shortly",
        "riffcraft.disc.import.burner_gone": "The disc burner is gone; this import was cancelled",
        "gui.riffcraft.burner.import": "Import...",
        "gui.riffcraft.burner.import_title": "Import .riffsong",
        "gui.riffcraft.burner.import_start": "Import",
        "gui.riffcraft.burner.no_files": "No .riffsong files in the riffcraft/songs folder",
        "gui.riffcraft.burner.import_unavailable": "This server does not support importing",
        "gui.riffcraft.burner.import_disabled": "Importing is turned off on this server",
        "gui.riffcraft.burner.import_daily_cap": "You have used up today's imports",
        "gui.riffcraft.burner.import_cooldown": "Wait %s s before importing again",
        "gui.riffcraft.burner.import_no_blank": "You need a blank disc in your inventory",
        "gui.riffcraft.burner.import_pick": "Pick a file",
        "gui.riffcraft.burner.import_problems": "This file has problems and cannot be imported",
        "gui.riffcraft.burner.import_ok": "\"%s\", %s tracks, ready to import",
        "gui.riffcraft.burner.import_ready": "Ready to import",
        "gui.riffcraft.burner.importing": "Uploading... %s%%",
        "gui.riffcraft.burner.import_done": "Imported: %s",
        "gui.riffcraft.burner.import_failed": "Import failed: %s",
        "gui.riffcraft.burner.more_problems": "...and %s more problems",
        "gui.riffcraft.desk.waiting": "Connecting to the desk...",
        "gui.riffcraft.desk.playing": "▶ Playing · %s tracks",
        "gui.riffcraft.desk.stopped": "■ Stopped · %s tracks",
        "gui.riffcraft.desk.count_in": "%s: count-in, %ss left",
        "gui.riffcraft.desk.count_in_nosync": "%s: count-in",
        "gui.riffcraft.desk.recording": "%s: recording, %ss left",
        "gui.riffcraft.desk.recording_nosync": "%s: recording",
        "gui.riffcraft.desk.uploading": "%s: uploading (up to %ss more)",
        "gui.riffcraft.desk.uploading_nosync": "%s: uploading",
        "gui.riffcraft.desk.band": "You: %s · Band: %s",
        "gui.riffcraft.desk.role.leader": "leader",
        "gui.riffcraft.desk.role.member": "member",
        "gui.riffcraft.desk.role.outsider": "listener",
        "gui.riffcraft.desk.clear_title": "Clear all tracks?",
        "gui.riffcraft.desk.clear_confirm": "Every track will be deleted. This can't be undone.",
        "gui.riffcraft.desk.delete_title": "Delete track?",
        "gui.riffcraft.desk.delete_confirm": "Click again to delete the track %s recorded (can't be undone)",
        "gui.riffcraft.desk.add_title": "Add a nearby player",
        "gui.riffcraft.desk.remove_title": "Remove a band member",
        "gui.riffcraft.desk.nobody_nearby": "No other players within 16 blocks",
        "gui.riffcraft.desk.no_members": "No members besides the leader yet",
        "gui.riffcraft.desk.more": "More",
        "gui.riffcraft.desk.more_hint": "Band, song name, credits, clear, export WAV, burn a disc",
        "gui.riffcraft.desk.close": "Close",
        "gui.riffcraft.desk.input_on": "Guitar in",
        "gui.riffcraft.desk.input_off": "No guitar",
        "gui.riffcraft.desk.input_hint": "No guitar input: press K to choose an input device",
        "gui.riffcraft.desk.input_on_hint": "Guitar input connected (device, gain and latency live in the K menu)",
        "gui.riffcraft.desk.add_track": "New track",
        "gui.riffcraft.desk.add_rec": "Record guitar",
        "gui.riffcraft.desk.delete_again": "Click again to delete",
        "gui.riffcraft.desk.clear_again": "Click again to clear",
        "gui.riffcraft.desk.no_tracks": "No tracks yet: click \"New track\" to record one",
        "gui.riffcraft.desk.page": "%s/%s",
        "gui.riffcraft.desk.led_play": "Play lamp",
        "gui.riffcraft.desk.led_rec": "Record lamp (blinks during the count-in)",
        "gui.riffcraft.desk.led_amber": "Upload lamp (blinks while a take uploads)",
        "gui.riffcraft.desk.drawer.members": "Band",
        "gui.riffcraft.desk.drawer.rename": "Rename",
        "gui.riffcraft.desk.drawer.credits": "Credits",
        "gui.riffcraft.desk.drawer.clear": "Clear",
        "gui.riffcraft.desk.drawer.export_wav": "Export WAV",
        "gui.riffcraft.desk.drawer.burn": "Burn disc",
        "gui.riffcraft.desk.leader_only": "Only the band leader can change this",
        "gui.riffcraft.desk.burn_no_blank": "You need a blank disc in your inventory",
        "gui.riffcraft.desk.burn_busy": "Someone is recording; burn when they finish",
        "gui.riffcraft.desk.members_title": "Band (click a name to remove)",
        "gui.riffcraft.desk.nearby_title": "Nearby (click a name to add)",
        "gui.riffcraft.desk.rename_title": "Song name",
        "gui.riffcraft.desk.credits_title": "Credits (copied onto burned discs)",
        "gui.riffcraft.desk.credits.artist": "Artist",
        "gui.riffcraft.desk.credits.producer": "Producer",
        "gui.riffcraft.desk.credits.notes": "Notes",
        "gui.riffcraft.desk.save": "Save",
        "gui.riffcraft.desk.back": "Back",
        "gui.riffcraft.burner.reading": "Reading...",
        "gui.riffcraft.burner.info": "%s BPM · %s bars · %s tracks",
        "gui.riffcraft.burner.export_busy": "Export in progress",
        "gui.riffcraft.burner.export_hint": "Export the master disc in your main hand as a .riffsong file (saved to riffcraft/songs)",
        "gui.riffcraft.burner.import_hint": "Use one blank disc to burn the selected .riffsong to a master disc",
        "gui.riffcraft.burner.importing_bg": "Uploading… %s%% (keeps going if you close this)",
        "gui.riffcraft.burner.close": "Close",
        "gui.riffcraft.input_fallback": "Input \"%s\" not found (unplugged?), using \"%s\" instead",
        "gui.riffcraft.output_fallback": "Output \"%s\" not found, using \"%s\" instead",
        "gui.riffcraft.in_use": "In use: input %s · output %s",
        "tooltip.riffcraft.hold_shift": "Hold Shift for full specs",
        "tooltip.riffcraft.legacy": "Legacy item (get the new version from the creative tab)",
        "section.riffcraft.electric": "Electric Guitars",
        "section.riffcraft.acoustic": "Acoustic Guitars",
        "section.riffcraft.pedals": "Pedals",
        "section.riffcraft.boards": "Pedalboards",
        "section.riffcraft.amps": "Amps & Cabinets",
        "section.riffcraft.studio": "Recording",
        "section.riffcraft.accessories": "Cables & Accessories",
        "key.riffcraft.audio_settings": "Open audio settings", "key.categories.riffcraft": "RiffCraft",
    },
}


def gen_lang():
    # 合并进现有语言文件：目录条目（吉他名、介绍、参数）由 tools/gen_catalog.py 维护，不能被这里覆盖掉
    for code, entries in LANG.items():
        path = os.path.join(ROOT, "lang", code + ".json")
        merged = {}
        if os.path.exists(path):
            with open(path, encoding="utf-8") as f:
                merged = json.load(f)
        for k, v in entries.items():
            merged.setdefault(k, v)          # 只补缺的键：语言文件里改好的措辞（如英文润色）不被旧文本盖回去
        with open(path, "w", encoding="utf-8") as f:   # 语言文件以换行结尾（与仓库里一直以来的样子一致）
            json.dump(merged, f, indent=1, ensure_ascii=False)
            f.write("\n")


def main():
    # 箱头、箱体、效果器、效果器板的模型已由 gen_gear.py（第 4b-2 期新风格）接管，这里不再写，免得重跑盖回旧样子
    gen_shared_pedal_textures()
    gen_guitar()
    gen_lang()
    print("assets written to", os.path.normpath(ROOT))


if __name__ == "__main__":
    sys.exit(main())
