#!/usr/bin/env python3
"""
RiffCraft 配件资源生成器（只写配件相关的贴图和模型，不会覆盖其他资源）。
用法：python3 tools/gen_accessories.py
"""
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_assets as G  # noqa: E402
from PIL import Image, ImageDraw  # noqa: E402

MOD = G.MOD

# 拨片轮廓：圆角三角形（尖朝下），按行给出 (y0, y1, 半宽)，中心 x=8
PICK_ROWS = [(4.0, 5.0, 0.8), (5.0, 6.5, 1.8), (6.5, 8.0, 2.7), (8.0, 9.5, 3.4), (9.5, 11.0, 3.8), (11.0, 12.0, 3.6), (12.0, 12.6, 2.8)]
PICK_COLOR = (232, 120, 40)   # 0.60 mm 标准拨片的橙色
# Tortex 式：按厚度配色（与 Java PickGauges 一致）
PICK_GAUGES = [("050", "0.50", (214, 42, 42)), ("060", "0.60", (232, 120, 40)), ("073", "0.73", (236, 200, 40)),
               ("088", "0.88", (40, 140, 70)), ("100", "1.00", (40, 80, 190)), ("114", "1.14", (120, 60, 170))]


def tex_pick(color=PICK_COLOR, gauge=None):
    s = 64
    img = Image.new("RGBA", (s, s), tuple(color) + (255,))
    d = ImageDraw.Draw(img)
    # 轻微的磨砂颗粒 + 中间的浅色压印（Tortex 的乌龟压印位置）
    px = img.load()
    for y in range(s):
        for x in range(s):
            n = ((x * 7 + y * 13) % 5) - 2
            r, g, b, a = px[x, y]
            px[x, y] = (max(0, min(255, r + n * 3)), max(0, min(255, g + n * 2)), max(0, min(255, b + n)), 255)
    light = tuple(min(255, int(c * 1.25 + 30)) for c in color)
    d.ellipse([22, 18, 42, 34], outline=light + (255,), width=2)
    if gauge:     # 厚度数字印在压印下方（与轮廓的 uv 对应：拨片尖朝下，字在上半宽的位置）
        from models import pixfont as PF
        lum = 0.299 * color[0] + 0.587 * color[1] + 0.114 * color[2]
        ink = (250, 250, 245) if lum < 160 else (50, 36, 16)          # 黄色底用深色字
        w = PF.text_width(gauge, 1)
        PF.stamp(img, gauge, 32 - w // 2, 37, ink, scale=1)
    return img


def _pick_model(tex):
    els = []
    for y0, y1, hw in PICK_ROWS:
        uv = [8 - hw, 16 - y1, 8 + hw, 16 - y0]
        els.append(G.el([8 - hw, y0, 7.75], [8 + hw, y1, 8.25], {
            "south": ("pick", uv, 0), "north": ("pick", uv, 0),
            "east": "pick", "west": "pick", "up": "pick", "down": "pick"}))
    hand = {"rotation": [0, 0, 0], "translation": [0, 2, 1], "scale": [0.18, 0.18, 0.18]}
    return {
        "textures": {"particle": f"{MOD}:{tex}", "pick": f"{MOD}:{tex}"},
        "display": {
            "gui": {"rotation": [0, 0, 0], "translation": [0, -0.5, 0], "scale": [1.3, 1.3, 1.3]},
            "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.5, 0.5, 0.5]},
            "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
            "thirdperson_righthand": hand, "thirdperson_lefthand": hand,
            "firstperson_righthand": {"rotation": [0, -20, 20], "translation": [1, 3, 0], "scale": [0.3, 0.3, 0.3]},
            "firstperson_lefthand": {"rotation": [0, 20, -20], "translation": [1, 3, 0], "scale": [0.3, 0.3, 0.3]},
        },
        "elements": els,
    }


def gen_pick():
    G.save(tex_pick(), "item/accessory/pick")
    G.write_json("models/item/pick", _pick_model("item/accessory/pick"))
    for gid, label, color in PICK_GAUGES:
        G.save(tex_pick(color, label), f"item/accessory/pick_{gid}")
        G.write_json(f"models/item/pick_{gid}", _pick_model(f"item/accessory/pick_{gid}"))


# 线卷：(id, 线的颜色, 标签颜色, 线粗)
CABLES = [
    ("instrument_cable_3m", (28, 28, 30), (230, 230, 230), 1.0),
    ("instrument_cable_6m", (40, 40, 44), (220, 60, 60), 1.0),
    ("patch_cable", (60, 140, 230), (240, 200, 40), 0.7),
    ("speaker_cable", (55, 55, 62), (240, 150, 40), 1.4),
]


def gen_cable(cid, rgb, label, thick):
    G.save(G.tex_solid(rgb, 6), f"item/accessory/{cid}")
    G.save(G.tex_solid(label, 4), f"item/accessory/{cid}_label")
    G.save(G.tex_solid((200, 200, 206), 6), "item/accessory/plug_metal")
    t = 1.6 * thick
    els = []
    # 一圈方形线卷（四条边 + 第二圈稍小），中间一条标签扎带，伸出一个插头
    for inset in (0.0, 1.8):
        x0, x1, y0, y1 = 3 + inset, 13 - inset, 3 + inset, 13 - inset
        els += [G.box([x0, y0, 7], [x1, y0 + t, 7 + t], "cable"), G.box([x0, y1 - t, 7], [x1, y1, 7 + t], "cable"),
                G.box([x0, y0, 7], [x0 + t, y1, 7 + t], "cable"), G.box([x1 - t, y0, 7], [x1, y1, 7 + t], "cable")]
    els.append(G.box([7, 2.6, 6.6], [9, 4.8, 8.4 + t], "label"))
    els.append(G.box([11.5, 13, 7.2], [12.6, 15.5, 8.3], "metal"))
    els.append(G.box([11.3, 12.2, 7.0], [12.8, 13.4, 8.5], "cable"))
    G.write_json(f"models/item/{cid}", {
        "textures": {"particle": f"{MOD}:item/accessory/{cid}", "cable": f"{MOD}:item/accessory/{cid}",
                     "label": f"{MOD}:item/accessory/{cid}_label", "metal": f"{MOD}:item/accessory/plug_metal"},
        "display": {
            "gui": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
            "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.5, 0.5, 0.5]},
            "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
            "thirdperson_righthand": {"rotation": [0, 0, 0], "translation": [0, 2, 1], "scale": [0.45, 0.45, 0.45]},
            "thirdperson_lefthand": {"rotation": [0, 0, 0], "translation": [0, 2, 1], "scale": [0.45, 0.45, 0.45]},
            "firstperson_righthand": {"rotation": [0, -20, 10], "translation": [1, 3, 0], "scale": [0.6, 0.6, 0.6]},
            "firstperson_lefthand": {"rotation": [0, 20, -10], "translation": [1, 3, 0], "scale": [0.6, 0.6, 0.6]},
        },
        "elements": els,
    })


def gen_pedal_block():
    # 外观由 PedalBlockRenderer 画；方块模型只提供破坏粒子
    G.write_json("models/block/pedal", {"textures": {"particle": f"{MOD}:block/chrome"}})
    G.write_json("blockstates/pedal", {"variants": {"": {"model": f"{MOD}:block/pedal"}}})


def gen_receiver():
    G.save(G.tex_brushed((40, 40, 44), s=32, amp=6), "block/receiver_body")
    G.save(G.tex_solid((60, 200, 90), 4), "block/receiver_led")
    els = [
        G.box([5, 0, 5], [11, 3, 10], "body", name="body"),
        G.box([9.6, 3, 8.1], [10.4, 8, 8.9], "body", name="antenna"),
        G.el([6, 1.6, 4.95], [7, 2.4, 5], {"north": "led"}, name="led", emissive=True),
        G.box([7.6, 0.8, 4.6], [8.4, 2.2, 5], "chrome", name="jack"),
    ]
    G.write_json("models/block/wireless_receiver", {
        "parent": "minecraft:block/block",
        "textures": {"particle": f"{MOD}:block/receiver_body", "body": f"{MOD}:block/receiver_body",
                     "led": f"{MOD}:block/receiver_led", "chrome": f"{MOD}:block/chrome"},
        "elements": els})
    G.write_json("blockstates/wireless_receiver", {"variants": {
        f"facing={d}": {"model": f"{MOD}:block/wireless_receiver", **({"y": r} if r else {})}
        for d, r in (("north", 0), ("east", 90), ("south", 180), ("west", 270))}})
    G.write_json("models/item/wireless_receiver", {"parent": f"{MOD}:block/wireless_receiver"})


def tex_strings():
    """吉他琴弦（一套 6 根）：一圈圈盘起来的银色钢弦，两端露出弦尾的小球；不印牌子。32×32，物品图标用。"""
    s = 32
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    cols = [(120, 118, 112), (150, 148, 140), (176, 174, 168), (200, 200, 196), (216, 216, 212), (232, 232, 228)]
    for k, c in enumerate(cols):                      # 由外到内 6 圈，外圈低音弦（缠绕、偏暗）
        r = 13 - k * 1.6
        d.ellipse([16 - r, 16 - r * 0.82, 16 + r, 16 + r * 0.82], outline=c + (255,), width=1)
    d.line([(26, 9), (30, 4)], fill=(200, 200, 196, 255), width=1)       # 弦尾
    d.rectangle([29, 3, 30, 4], fill=(150, 120, 60, 255))               # 弦尾小球（黄铜）
    d.line([(6, 24), (2, 29)], fill=(150, 148, 140, 255), width=1)
    d.rectangle([1, 29, 2, 30], fill=(150, 120, 60, 255))
    return img


def gen_strings():
    G.save(tex_strings(), "item/accessory/guitar_strings")
    G.write_json("models/item/guitar_strings", {"parent": "minecraft:item/generated",
                                                 "textures": {"layer0": f"{MOD}:item/accessory/guitar_strings"}})


# ------------------------------------------------------------------ 唱片（J3）
# 原版风格 16×16 物品图标：和原版唱片同一个外形（斜着看的扁椭圆，x 0–14、y 3–12）、同一组黑胶灰阶，
# 只换中间的标签和外圈的边，放在原版唱片旁边不显得突兀。外形按行给出跨度（同 PICK_ROWS 的做法），其余全部按规则算。
DISC_ROWS = {3: (5, 9), 4: (2, 12), 5: (1, 13), 6: (0, 14), 7: (0, 14), 8: (0, 14), 9: (0, 14),
             10: (1, 13), 11: (2, 12), 12: (5, 9)}
DISC_FACE = (7, 7, 7.5, 4.5)        # 唱片正面（不含下沿厚度）的椭圆：中心 x、y，半轴 x、y
DISC_LABEL = (2.5, 1.5)             # 标签椭圆半轴（中心同正面），中心一格是轴孔
DISC_GROOVE = (0.40, 0.70, 8, 3, 1.0)   # 纹路高光：正面归一化半径区间；一圈 8 段，每段三分之一亮；相位 1 避开正上下左右（否则成十字），疏密接近原版
VINYL = {"outline": (33, 33, 33), "bottom": (17, 17, 17), "lip": (38, 38, 38),   # 原版唱片的灰阶
         "body": (64, 64, 64), "groove": (81, 81, 81), "hole": (38, 38, 38)}
# 标签：(亮面, 下沿暗面)；rim：按角色换色（None = 黑胶本色）。母带的金边是唱片下沿露出的那一道厚度
# （下沿亮金、最底一格暗金），上半圈轮廓仍是原版的深灰，放在原版唱片旁边不显得像金唱片。
DISCS = {
    "blank_disc": {"label": ((222, 214, 190), (184, 174, 146)), "rim": None},            # 素色纸标签
    "master_disc": {"label": ((206, 44, 44), (146, 26, 26)),                             # 红标签 + 一道金边
                    "rim": {"lip": (226, 170, 48), "bottom": (176, 124, 28)}},
}


def _disc_inside(x, y):
    span = DISC_ROWS.get(y)
    return span is not None and span[0] <= x <= span[1]


def _disc_role(x, y):
    """一个像素在唱片上的角色：outline / bottom / lip / label / label_shade / hole / groove / body；None 为透明。"""
    if not _disc_inside(x, y):
        return None
    x0, x1 = DISC_ROWS[6]
    cx, cy, rx, ry = DISC_FACE
    if x in (x0, x1):                                      # 最外两列是侧边，整列轮廓色
        return "outline"
    if not _disc_inside(x, y + 1):                         # 每列最下一格：唱片厚度的暗边
        return "bottom"
    if not _disc_inside(x, y + 2):                         # 厚度上面一格：下沿
        return "lip"
    if any(not _disc_inside(x + dx, y + dy) for dx, dy in ((1, 0), (-1, 0), (0, -1))):
        return "outline"
    lx, ly = DISC_LABEL
    if (x, y) == (cx, cy):
        return "hole"
    if ((x - cx) / lx) ** 2 + ((y - cy) / ly) ** 2 <= 1:
        return "label_shade" if y > cy else "label"
    rho = math.hypot((x - cx) / rx, (y - cy) / ry)
    r0, r1, segs, duty, phase = DISC_GROOVE
    if r0 <= rho < r1:
        a = (math.atan2((y - cy) / ry, (x - cx) / rx) + math.pi) / (2 * math.pi)
        if int(a * segs * duty + phase) % duty == 0:
            return "groove"
    return "body"


# 母带唱片的标签颜色（§19）：16 种原版染料色（DyeColor 顺序），和 Java LabelColors.DYES 用同一个算法算出同一张表，
# 改一处要两处一起改（Java 的 LabelColorsTest.tableMatchesPythonGenerator 钉着结果）。
# - 红色用用户认可的贴图上的标签红：游戏里染色是相乘，结果不会比染色值更亮，原版红够不到认可的 206。
# - 其余按同样的幅度提亮（用户 2026-12-13 要求）：HSV 明度 × 206/176，三通道等比放大（色相、饱和度不变，不冲淡），封顶 255。
# - 灰、黑在黑胶上看不清，另给明度下限：黑 96、灰 144（浅灰约 184），拉开档次。
VANILLA_DYES = {
    "white": 0xF9FFFE, "orange": 0xF9801D, "magenta": 0xC74EBD, "light_blue": 0x3AB3DA, "yellow": 0xFED83D,
    "lime": 0x80C71F, "pink": 0xF38BAA, "gray": 0x474F52, "light_gray": 0x9D9D97, "cyan": 0x169C9C,
    "purple": 0x8932B8, "blue": 0x3C44AA, "brown": 0x835432, "green": 0x5E7C16, "red": 0xB02E26, "black": 0x1D1D21,
}
LABEL_BRIGHTEN = 206 / 176
LABEL_MIN_VALUE = {"black": 96, "gray": 144}


def _brighten(rgb, min_value=0):
    r, g, b = (rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255
    v = max(r, g, b)
    target = min(255, max(math.floor(v * LABEL_BRIGHTEN + 0.5), min_value))
    k = target / v
    return tuple(min(255, math.floor(c * k + 0.5)) for c in (r, g, b))


LABEL_COLORS = {n: ((206, 44, 44) if n == "red" else _brighten(c, LABEL_MIN_VALUE.get(n, 0)))
                for n, c in VANILLA_DYES.items()}
LABEL_DEFAULT = LABEL_COLORS["red"]


def _gray_for(rgb):
    """标签某一面的灰度：按默认红换算（亮面 = 默认红 → 255，暗面按红通道的比例），染回默认红就是原来的颜色。"""
    return round(255 * rgb[0] / LABEL_DEFAULT[0])


def tex_disc(spec, label_layer=False):
    """label_layer=False：整张唱片（标签直接上色）。True：标签另出灰度层时的底层，标签位置填黑胶本色。"""
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    lit, shade = spec["label"]
    rim = spec["rim"] or {}
    for y in range(16):
        for x in range(16):
            role = _disc_role(x, y)
            if role is None:
                continue
            if role in ("label", "label_shade") and label_layer:
                c = VINYL["body"]          # 被 layer1 盖住；留黑胶色，不留透明洞（手持时的厚度面不会缺格）
            elif role == "label":
                c = lit
            elif role == "label_shade":
                c = shade
            elif role in rim:
                c = rim[role]
            else:
                c = VINYL[role]
            img.putpixel((x, y), tuple(c) + (255,))
    return img


def tex_disc_label(spec):
    """母带唱片的标签灰度层（layer1 → tintindex 1，游戏里乘上标签颜色），其余全透明。"""
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    lit, shade = spec["label"]
    for y in range(16):
        for x in range(16):
            role = _disc_role(x, y)
            if role in ("label", "label_shade"):
                g = _gray_for(lit if role == "label" else shade)
                img.putpixel((x, y), (g, g, g, 255))
    return img


def tint(img, rgb):
    """按游戏的物品染色算法相乘（每通道 c × t / 255）。"""
    out = img.copy()
    px = out.load()
    for y in range(out.height):
        for x in range(out.width):
            r, g, b, a = px[x, y]
            if a:
                px[x, y] = (r * rgb[0] // 255, g * rgb[1] // 255, b * rgb[2] // 255, a)
    return out


def compose_disc(base, label, rgb):
    """底层 + 染好色的标签层，就是游戏里看到的样子（预览和测试用）。"""
    out = base.copy()
    out.alpha_composite(tint(label, rgb))
    return out


LABEL_COLORS_JSON = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "common", "src", "test",
                                                 "resources", "label_colors.json"))


def write_label_colors_json():
    """把 LABEL_COLORS 写给 Java 测试（LabelColorsTest.tableMatchesPythonGeneratorFile 用它核对两张表一致）。"""
    import json
    with open(LABEL_COLORS_JSON, "w", encoding="utf-8") as f:
        json.dump({n: "#%02X%02X%02X" % c for n, c in LABEL_COLORS.items()}, f, indent=1)
        f.write("\n")


def disc_items():
    """空白唱片：一层贴图。母带唱片：layer0 = 唱片（标签处是黑胶色），layer1 = 标签灰度层（按标签颜色染色，§19）。"""
    blank = DISCS["blank_disc"]
    G.save(tex_disc(blank), "item/disc/blank_disc", "plastic")
    G.write_json("models/item/blank_disc", {"parent": "minecraft:item/generated",
                                            "textures": {"layer0": f"{MOD}:item/disc/blank_disc"}})
    write_label_colors_json()
    master = DISCS["master_disc"]
    G.save(tex_disc(master, label_layer=True), "item/disc/master_disc", "plastic")
    G.save(tex_disc_label(master), "item/disc/master_disc_label", "plastic")
    G.write_json("models/item/master_disc", {"parent": "minecraft:item/generated",
                                             "textures": {"layer0": f"{MOD}:item/disc/master_disc",
                                                          "layer1": f"{MOD}:item/disc/master_disc_label"}})

def main():
    # 线材与无线接收器的模型已由 gen_gear.py（第 4b-2 期新风格）接管，这里只生成效果器方块占位和拨片
    gen_pedal_block()
    gen_pick()
    gen_strings()
    disc_items()
    print("accessory assets written to", os.path.normpath(G.ROOT))


if __name__ == "__main__":
    sys.exit(main())
