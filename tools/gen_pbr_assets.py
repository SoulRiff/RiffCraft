#!/usr/bin/env python3
"""
给 RiffCraft 现有的非生成贴图补 LabPBR 光影贴图（_n/_s），材质按路径判断。
不重跑 gen_assets.py（它在 macOS 上字体不同，重跑会改掉已有贴图）。界面贴图（gui/）不需要。
用法：python3 tools/gen_pbr_assets.py
"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from PIL import Image  # noqa: E402
from models import pbr as PBR  # noqa: E402

TEX = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources", "assets", "riffcraft", "textures"))

# 路径里含这些词 → 材质（先匹配先用）
RULES = (
    (("jewel_red", "led_on", "receiver_led"), "led_on"),
    (("chrome", "aluminium", "plug_metal", "receiver_body", "strings"), "chrome"),
    (("panel_gold",), "gold"),
    (("tolex",), "tolex"),
    (("grille", "velcro", "leather", "rubber_pad", "cable_black", "strap"), "cloth"),
    (("maple", "fretboard", "neck", "bridge", "item/acoustic/"), "wood"),
    (("_body", "body_", "_top", "_label", "headstock", "head", "side", "pickguard"), "gloss"),
)


def material_for(path):
    p = path.replace(os.sep, "/")
    for keys, mat in RULES:
        if any(k in p for k in keys):
            return mat
    return "plastic"


def write_pbr(path, material=None):
    img = Image.open(path).convert("RGBA")
    n_img, s_img = PBR.flat_maps(img, material or material_for(path))
    n_img.save(path[:-4] + "_n.png")
    s_img.save(path[:-4] + "_s.png")


def main():
    count = 0
    for d, _, files in os.walk(TEX):
        rel = os.path.relpath(d, TEX).replace(os.sep, "/")
        if rel.startswith("gui") or rel.startswith("item/guitar/gen") or rel.startswith("item/gear/gen"):
            continue
        for f in files:
            if f.endswith(".png") and not f.endswith(("_n.png", "_s.png")):
                write_pbr(os.path.join(d, f))
                count += 1
    print(f"pbr: {count} asset textures")


if __name__ == "__main__":
    sys.exit(main())
