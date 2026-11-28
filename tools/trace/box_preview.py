#!/usr/bin/env python3
"""纯 PIL 的方块模型预览（不需要 numpy）：按 display 变换旋转，画家算法画面，每种贴图键一个平均色 + 简单明暗。
用法：python3 tools/trace/box_preview.py <模型 json> <输出 png> [display 名，默认 gui]"""
import json
import math
import os
import sys

from PIL import Image, ImageDraw

ASSETS = os.path.join(os.path.dirname(__file__), "..", "..", "common", "src", "main", "resources", "assets")


def tex_color(ref):
    ns, path = ref.split(":") if ":" in ref else ("minecraft", ref)
    p = os.path.join(ASSETS, ns, "textures", path + ".png")
    if not os.path.exists(p):
        return {"minecraft:block/black_concrete": (8, 10, 15), "minecraft:block/black_wool": (21, 21, 26)}.get(ref, (128, 128, 128))
    im = Image.open(p).convert("RGBA")
    a = im.getchannel("A").resize((1, 1), Image.BOX).getpixel((0, 0))
    if a < 40:
        return None                                     # 几乎全透明（琴弦薄片）：不画
    return im.resize((1, 1), Image.BOX).getpixel((0, 0))[:3]


def rot(p, deg, axis):
    a = math.radians(deg)
    x, y, z = p
    c, s = math.cos(a), math.sin(a)
    if axis == "x":
        return (x, y * c - z * s, y * s + z * c)
    if axis == "y":
        return (x * c + z * s, y, -x * s + z * c)
    return (x * c - y * s, x * s + y * c, z)


def render(model, out, disp="gui", size=256):
    tex = {k: v for k, v in model.get("textures", {}).items()}
    d = model.get("display", {}).get(disp, {"rotation": [30, 225, 0], "translation": [0, 0, 0], "scale": [0.625] * 3})
    rx, ry, rz = d.get("rotation", [0, 0, 0])
    sc = d.get("scale", [1, 1, 1])[0]
    tr = d.get("translation", [0, 0, 0])
    faces = []
    for e in model["elements"]:
        (x0, y0, z0), (x1, y1, z1) = e["from"], e["to"]
        quads = {"north": [(x0, y0, z0), (x1, y0, z0), (x1, y1, z0), (x0, y1, z0)],
                 "south": [(x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1)],
                 "west": [(x0, y0, z0), (x0, y0, z1), (x0, y1, z1), (x0, y1, z0)],
                 "east": [(x1, y0, z0), (x1, y0, z1), (x1, y1, z1), (x1, y1, z0)],
                 "up": [(x0, y1, z0), (x1, y1, z0), (x1, y1, z1), (x0, y1, z1)],
                 "down": [(x0, y0, z0), (x1, y0, z0), (x1, y0, z1), (x0, y0, z1)]}
        shade = {"up": 1.0, "down": 0.5, "north": 0.8, "south": 0.8, "east": 0.6, "west": 0.6}
        for f, fd in e.get("faces", {}).items():
            ref = fd["texture"].lstrip("#")
            while ref in tex and tex[ref].startswith("#"):
                ref = tex[ref].lstrip("#")
            col = (200, 40, 40) if "tintindex" in fd else tex_color(tex.get(ref, ref))   # 染色面（背带）用红色显示
            if col is None:
                continue
            pts = []
            for p in quads[f]:
                q = (p[0] - 8, p[1] - 8, p[2] - 8)
                q = rot(rot(rot(q, ry, "y"), rx, "x"), rz, "z")
                q = (q[0] * sc + tr[0], q[1] * sc + tr[1], q[2] * sc + tr[2])
                pts.append(q)
            depth = sum(p[2] for p in pts) / 4
            faces.append((depth, pts, tuple(int(c * shade[f]) for c in col)))
    img = Image.new("RGB", (size, size), (139, 139, 139))         # 原版物品栏格子底色
    dr = ImageDraw.Draw(img)
    k = size / 16
    for depth, pts, col in sorted(faces, key=lambda t: t[0]):
        dr.polygon([(size / 2 + p[0] * k, size / 2 - p[1] * k) for p in pts], fill=col, outline=tuple(max(0, c - 20) for c in col))
    img.save(out)


if __name__ == "__main__":
    with open(sys.argv[1], encoding="utf-8") as f:
        m = json.load(f)
    render(m, sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else "gui")
