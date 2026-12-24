#!/usr/bin/env python3
"""
背带：16 色图标（卷起的带子 + 金属扣，按羊毛主色上色）、LabPBR 光影贴图、物品模型、语言条目。
用法：python3 tools/gen_straps.py
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

ASSETS = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources", "assets", "riffcraft"))
# 原版 16 色（与 DyeColor 顺序、名称一致），颜色取羊毛主色
COLORS = [
    ("white", "白色", "White", (233, 236, 236)), ("orange", "橙色", "Orange", (240, 118, 19)),
    ("magenta", "品红色", "Magenta", (189, 68, 179)), ("light_blue", "淡蓝色", "Light Blue", (58, 175, 217)),
    ("yellow", "黄色", "Yellow", (248, 197, 39)), ("lime", "黄绿色", "Lime", (112, 185, 25)),
    ("pink", "粉红色", "Pink", (237, 141, 172)), ("gray", "灰色", "Gray", (62, 68, 71)),
    ("light_gray", "淡灰色", "Light Gray", (142, 142, 134)), ("cyan", "青色", "Cyan", (21, 137, 145)),
    ("purple", "紫色", "Purple", (121, 42, 172)), ("blue", "蓝色", "Blue", (53, 57, 157)),
    ("brown", "棕色", "Brown", (114, 71, 40)), ("green", "绿色", "Green", (84, 109, 27)),
    ("red", "红色", "Red", (161, 39, 34)), ("black", "黑色", "Black", (20, 21, 25)),
]


def main():
    import gen_small_refined                # 图标、光影贴图和物品模型
    gen_small_refined.straps()
    zh, en = {}, {}
    for cid, zname, ename, _ in COLORS:
        zh[f"item.riffcraft.strap_{cid}"] = f"背带 · {zname}"
        en[f"item.riffcraft.strap_{cid}"] = f"{ename} Guitar Strap"
    zh["tooltip.riffcraft.strap"] = "背带：%s"
    en["tooltip.riffcraft.strap"] = "Strap: %s"
    for lang, entries in (("zh_cn", zh), ("en_us", en)):
        path = os.path.join(ASSETS, "lang", f"{lang}.json")
        with open(path, encoding="utf-8") as f:
            d = json.load(f)
        for k, v in entries.items():
            d.setdefault(k, v)               # 只补缺的键，不覆盖语言文件里已有的措辞
        with open(path, "w", encoding="utf-8") as f:
            json.dump(d, f, indent=1, ensure_ascii=False)
            f.write("\n")                   # 语言文件以换行结尾
    print(f"straps: {len(COLORS)}")


if __name__ == "__main__":
    sys.exit(main())
