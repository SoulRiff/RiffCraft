#!/usr/bin/env python3
"""
吉他展示方块：三脚架、墙挂、玻璃展示柜（两格高）。
只引用原版贴图（黑色混凝土当金属管、黑色羊毛当软垫、深色橡木、玻璃），资源包（如零雾构想）会自动换成它的样子和光影。
吉他本身由方块实体渲染器画（GuitarDisplayRenderer），这里只出架子/柜子的模型、方块状态、物品模型和语言条目。
用法：python3 tools/gen_display.py
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
A = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources", "assets", "riffcraft"))
TEX = {"metal": "minecraft:block/black_concrete", "pad": "minecraft:block/black_wool",
       "wood": "minecraft:block/dark_oak_planks", "glass": "riffcraft:block/display_glass"}
FACINGS = {"north": 0, "east": 90, "south": 180, "west": 270}


def box(frm, to, tex, faces=("north", "south", "east", "west", "up", "down")):
    return {"from": list(frm), "to": list(to), "faces": {f: {"texture": "#" + tex} for f in faces}}


def model(elements, used, render_type=None):
    m = {"parent": "minecraft:block/block", "textures": {k: TEX[k] for k in used}, "elements": elements}
    m["textures"]["particle"] = TEX[used[0]]
    if render_type:
        m["render_type"] = render_type
    return m


def stand():
    """三脚吉他架（朝北放置时正面在北 z=0）：照实物——
    底部套环 + 三条长腿（左前、右前、后，台阶状外撇落地，脚上软垫），细立杆；
    低处从立杆向前分出 V 形托臂（末端上翘、包软垫），琴尾坐在两臂末端；
    立杆顶上向前伸出 U 形琴颈卡口（软垫）。"""
    e = [
        box((6.5, 3, 7.5), (9.5, 5.5, 10.5), "metal"),        # 套环
        box((7, 5.5, 8), (9, 24, 10), "metal"),               # 立杆（2 像素粗，从套环一直到顶上支架）
        # 左前腿、右前腿、后腿：从套环台阶状外撇落地，脚上软垫
        box((5, 2, 6.5), (7, 3.5, 8.5), "metal"), box((3.5, 1, 5), (5.5, 2.5, 7), "metal"),
        box((2, 0, 3), (4, 1, 5.5), "pad"),
        box((9, 2, 6.5), (11, 3.5, 8.5), "metal"), box((10.5, 1, 5), (12.5, 2.5, 7), "metal"),
        box((12, 0, 3), (14, 1, 5.5), "pad"),
        box((7, 2, 10), (9, 3.5, 12), "metal"), box((7, 1, 11.5), (9, 2.5, 13.5), "metal"),
        box((7, 0, 13), (9, 1, 16), "pad"),
        # 托臂：立杆前面一块实心支架，向前分成 V 形两臂，末端软垫上翘
        box((6.5, 5.5, 6), (9.5, 8, 8), "metal"),
        box((4.5, 6, 4.5), (6.5, 7.5, 6.5), "metal"), box((9.5, 6, 4.5), (11.5, 7.5, 6.5), "metal"),
        box((3, 6, 3), (5, 8, 5), "pad"), box((11, 6, 3), (13, 8, 5), "pad"),
        box((3, 8, 2.5), (5, 10, 3.5), "pad"), box((11, 8, 2.5), (13, 10, 3.5), "pad"),
        # 琴颈卡口：立杆顶上一块向前伸出的实心支架，U 形卡口直接坐在支架上
        box((7, 22.5, 6), (9, 25, 10), "metal"),
        box((5, 24, 5), (11, 25.5, 7), "metal"),
        box((5, 25.5, 5), (6.5, 28, 7), "pad"), box((9.5, 25.5, 5), (11, 28, 7), "pad"),
    ]
    m = model(e, ["metal", "pad"])
    # 比一格高：物品栏、手持、地上单独缩小，免得溢出格子
    m["display"] = {
        # 模型高 0..28、中心 y≈14：平移 −(14−8)×缩放 让它在格子里居中（之前偏下，腿被格子底边切掉）
        "gui": {"rotation": [20, 210, 0], "translation": [0, -1.8, 0], "scale": [0.5, 0.5, 0.5]},
        "fixed": {"rotation": [0, 0, 0], "translation": [0, -2.7, 0], "scale": [0.45, 0.45, 0.45]},
        "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.25, 0.25, 0.25]},
        "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 1, 0], "scale": [0.25, 0.25, 0.25]},
        "thirdperson_lefthand": {"rotation": [75, 45, 0], "translation": [0, 1, 0], "scale": [0.25, 0.25, 0.25]},
        "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, -2, 0], "scale": [0.28, 0.28, 0.28]},
        "firstperson_lefthand": {"rotation": [0, 45, 0], "translation": [0, -2, 0], "scale": [0.28, 0.28, 0.28]},
    }
    return m


def wall_hanger():
    """墙挂（朝北放置时墙在南面 z=16）：贴墙木底座 + 短金属臂 + 两根带软垫的叉，琴头卡在叉里、琴身贴墙垂下。"""
    e = [
        box((5, 4, 14), (11, 12, 16), "wood"),
        box((7.5, 7, 12), (8.5, 8, 14), "metal"),
        box((5.5, 7, 11), (10.5, 8, 12), "metal"),
        box((5.5, 8, 11), (6.5, 10, 12), "pad"), box((9.5, 8, 11), (10.5, 10, 12), "pad"),
    ]
    return model(e, ["wood", "metal", "pad"])


def case(upper):
    """展示柜（朝北放置时正面在北 z=0）：深色橡木底座/顶、背板、四角立柱，正面与两侧玻璃。"""
    y0, y1 = (0, 16)
    e = [
        box((0, y0, 15), (16, y1 if not upper else 14, 16), "wood"),   # 背板
        box((0, y0, 0), (1, y1, 1), "wood"), box((15, y0, 0), (16, y1, 1), "wood"),
        box((0, y0, 14), (1, y1, 15), "wood"), box((15, y0, 14), (16, y1, 15), "wood"),
    ]
    if not upper:
        e.insert(0, box((0, 0, 0), (16, 2, 16), "wood"))
        g0, g1 = 2, 16
    else:
        e.append(box((0, 14, 0), (16, 16, 16), "wood"))
        g0, g1 = 0, 14
    # 无缝玻璃：只画朝外/朝内的大面，上下沿不画，两格拼起来看不出接缝
    e += [
        box((1, g0, 0.5), (15, g1, 1), "glass", ("north", "south")),
        box((0.25, g0, 1), (0.75, g1, 14), "glass", ("east", "west")), box((15.25, g0, 1), (15.75, g1, 14), "glass", ("east", "west")),
    ]
    return model(e, ["wood", "glass"], "minecraft:translucent")


def glass_texture():
    """无缝展示柜玻璃：几乎透明的淡青色，两道斜向高光；没有边框。带 LabPBR（很光滑、玻璃 F0）。"""
    sys.path.insert(0, HERE)
    from PIL import Image
    from models import pbr as PBR
    PBR.MATERIALS.setdefault("glass", (250, 10, 0, 255))
    img = Image.new("RGBA", (16, 16), (210, 235, 240, 28))
    px = img.load()
    for i in range(16):
        for d, a in ((0, 70), (1, 45), (6, 40)):
            x = i + d - 4
            if 0 <= x < 16:
                px[x, 15 - i] = (235, 248, 250, a)
    cv = PBR.PbrCanvas((16, 16), "glass", 255)
    n, sp = PBR.maps(img, cv)
    base = os.path.join(A, "textures", "block", "display_glass")
    os.makedirs(os.path.dirname(base), exist_ok=True)
    img.save(base + ".png")
    n.save(base + "_n.png")
    sp.save(base + "_s.png")


def split_halves(m):
    """把高过一格的模型在 y=16 处切成上下两半（每半都在一格之内），返回 (lower, upper)。"""
    halves = []
    for lo, hi in ((0, 16), (16, 32)):
        els = []
        for e in m["elements"]:
            y0, y1 = max(e["from"][1], lo), min(e["to"][1], hi)
            if y1 - y0 <= 0:
                continue
            ne = json.loads(json.dumps(e))
            ne["from"][1], ne["to"][1] = y0 - lo, y1 - lo
            els.append(ne)
        h = {k: v for k, v in m.items() if k not in ("elements", "display")}
        h["elements"] = els
        halves.append(h)
    return halves


def write(rel, data):
    path = os.path.join(A, rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=1)


def main():
    glass_texture()
    full = stand()
    lower, upper = split_halves(full)
    write("models/block/guitar_stand_lower.json", lower)
    write("models/block/guitar_stand_upper.json", upper)
    write("models/item/guitar_stand.json", full)          # 物品图标用完整模型（物品模型可以超出一格）
    write("models/block/guitar_wall_hanger.json", wall_hanger())
    write("models/block/guitar_display_case_lower.json", case(False))
    write("models/block/guitar_display_case_upper.json", case(True))
    for name in ("guitar_wall_hanger",):
        write(f"blockstates/{name}.json", {"variants": {f"facing={f}": {"model": f"riffcraft:block/{name}", "y": r}
                                                       for f, r in FACINGS.items()}})
    for name in ("guitar_display_case", "guitar_stand"):
        write(f"blockstates/{name}.json", {"variants": {
            f"facing={f},half={h}": {"model": f"riffcraft:block/{name}_{h}", "y": r}
            for f, r in FACINGS.items() for h in ("lower", "upper")}})
    write("models/item/guitar_wall_hanger.json", {"parent": "riffcraft:block/guitar_wall_hanger"})
    write("models/item/guitar_display_case.json", {"parent": "riffcraft:block/guitar_display_case_lower"})
    names = {"guitar_stand": ("吉他三脚架", "Guitar Stand"), "guitar_wall_hanger": ("吉他墙挂", "Guitar Wall Hanger"),
             "guitar_display_case": ("吉他展示柜", "Guitar Display Case")}
    for lang, idx in (("zh_cn", 0), ("en_us", 1)):
        path = os.path.join(A, "lang", f"{lang}.json")
        with open(path, encoding="utf-8") as f:
            d = json.load(f)
        for k, v in names.items():
            d.setdefault(f"block.riffcraft.{k}", v[idx])     # 只补缺的键，不覆盖已有措辞
        with open(path, "w", encoding="utf-8") as f:
            json.dump(d, f, indent=1, ensure_ascii=False)
            f.write("\n")                   # 语言文件以换行结尾
    print("display blocks: 3")


if __name__ == "__main__":
    sys.exit(main())
