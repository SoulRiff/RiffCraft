#!/usr/bin/env python3
"""
RiffCraft 配件资源生成器（只写配件相关的贴图和模型，不会覆盖其他资源）。
用法：python3 tools/gen_accessories.py
"""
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


def main():
    # 线材与无线接收器的模型已由 gen_gear.py（第 4b-2 期新风格）接管，这里只生成效果器方块占位和拨片
    gen_pedal_block()
    gen_pick()
    gen_strings()
    print("accessory assets written to", os.path.normpath(G.ROOT))


if __name__ == "__main__":
    sys.exit(main())
