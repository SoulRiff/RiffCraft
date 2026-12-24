#!/usr/bin/env python3
"""
吉他展示方块：三脚架、墙挂、玻璃展示柜（两格高）。
贴图全部自制（2 像素 = 1 单位，带 LabPBR）：喷粉金属管、泡棉套、胡桃木、绒布、玻璃；镀铬沿用 block/chrome。
金属管靠"亮边 + 暗边"两列像素显出圆柱感，所以贴图按方块坐标平铺（用原版的自动 UV）。
吉他本身由方块实体渲染器画（GuitarDisplayRenderer），这里只出架子/柜子的模型、方块状态、物品模型和语言条目。
用法：python3 tools/gen_display.py
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
A = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources", "assets", "riffcraft"))
R = "riffcraft:block/display/"
TEX = {"metal": R + "metal", "tube": R + "tube_v", "tube_h": R + "tube_h", "foam": R + "foam", "rubber": R + "rubber",
       "chrome": "riffcraft:block/chrome", "chrome_tube": R + "chrome_tube", "wood": R + "walnut", "wood_h": R + "walnut_h", "felt": R + "felt",
       "brass": R + "brass", "light": R + "light", "glass": "riffcraft:block/display_glass"}
FACINGS = {"north": 0, "east": 90, "south": 180, "west": 270}


def box(frm, to, tex, faces=("north", "south", "east", "west", "up", "down"), yaw=0, shade=True, glow=False):
    e = {"from": list(frm), "to": list(to), "faces": {f: {"texture": "#" + tex} for f in faces}}
    if yaw:                                  # 绕竖轴转（原版只允许 ±22.5 / ±45）
        e["rotation"] = {"origin": [8, 8, 8], "axis": "y", "angle": yaw}
    if not shade:
        e["shade"] = False
    if glow:                                 # 不开光影也是亮的（开光影靠 _s 里的自发光）
        e["neoforge_data"] = {"block_light": 15, "sky_light": 15}
    return e


def tube_z(frm, to, yaw=0):
    """沿 z 走的管子：明暗两列要顺着管子，侧面用横纹、上下面用竖纹。"""
    e = box(frm, to, "tube_h", yaw=yaw)
    for f in ("up", "down"):
        e["faces"][f] = {"texture": "#tube"}
    return e


def both(frm, to, tex, **kw):
    """一件和它的左右镜像。"""
    return [box(frm, to, tex, **kw), box((16 - to[0], *frm[1:]), (16 - frm[0], *to[1:]), tex, **kw)]


def octagon(r, y0, y1, tex, z=8):
    """八棱柱：正放一个、转 45° 一个（只能以方块中轴为心）。"""
    c = r * 0.92
    return [box((8 - c, y0, 8 - c), (8 + c, y1, 8 + c), tex), box((8 - c, y0 + 0.02, 8 - c), (8 + c, y1 - 0.02, 8 + c), tex, yaw=45)]


def model(elements, render_type=None):
    used = sorted({f["texture"][1:] for e in elements for f in e["faces"].values()})
    m = {"parent": "minecraft:block/block", "textures": {k: TEX[k] for k in used}, "elements": elements}
    m["textures"]["particle"] = TEX["wood" if "wood" in used else "metal"]
    if render_type:
        m["render_type"] = render_type
    return m


def display(gui, **over):
    d = {
        "gui": gui,
        "fixed": {"rotation": [0, 0, 0], "translation": [0, -2.7, 0], "scale": [0.45, 0.45, 0.45]},
        "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.25, 0.25, 0.25]},
        "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 1, 0], "scale": [0.25, 0.25, 0.25]},
        "thirdperson_lefthand": {"rotation": [75, 45, 0], "translation": [0, 1, 0], "scale": [0.25, 0.25, 0.25]},
        "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, -2, 0], "scale": [0.28, 0.28, 0.28]},
        "firstperson_lefthand": {"rotation": [0, 45, 0], "translation": [0, -2, 0], "scale": [0.28, 0.28, 0.28]},
    }
    d.update(over)
    return d


def stand():
    """三脚吉他架（朝北放置时正面在北 z=0）：低矮三脚座、可伸缩立杆（下段黑管、锁紧环、上段镀铬细管）、
    包泡棉的托臂（琴尾坐在 y=8）和琴颈叉。吉他中线在 z≈4，向后靠 6°。"""
    e = octagon(1.5, 1, 2.75, "metal")
    # 三条腿：左前、右前（转 ±45°）、正后；脚套是橡胶
    for yaw in (45, -45):
        e += [tube_z((7.5, 1.25, 1), (8.5, 2.25, 7), yaw), box((7.25, 0, 0), (8.75, 2.4, 1.25), "rubber", yaw=yaw)]
    e += [tube_z((7.5, 1.25, 9), (8.5, 2.25, 14.75)), box((7.25, 0, 14.5), (8.75, 2.4, 15.75), "rubber")]
    e += [box((7.5, 2.75, 7.5), (8.5, 14, 8.5), "tube")]
    e += octagon(1.1, 13.5, 15.75, "metal")                                      # 锁紧环
    e += [box((9, 14.25, 7.6), (9.75, 15, 8.4), "chrome"), box((9.75, 13.75, 7.75), (10.25, 15.5, 8.25), "metal")]   # 旋钮
    e += [box((7.625, 15.75, 7.625), (8.375, 24.5, 8.375), "chrome_tube")]
    # 托臂：抱箍、横管、两条向前的泡棉臂，末端上翘
    e += [box((6.75, 6, 6.75), (9.25, 8, 9.25), "metal"), box((5, 6.5, 6.25), (11, 7.5, 7.25), "tube_h")]
    e += both((3.75, 6.25, 2.5), (5.25, 7.75, 7.5), "foam")
    e += both((3.75, 7.75, 1.75), (5.25, 9.75, 3), "foam") + both((3.75, 6.5, 1.75), (5.25, 7.75, 2.5), "foam")
    e += both((4, 9.75, 2), (5, 10.25, 2.75), "foam")
    # 琴颈叉
    e += [box((7.25, 24, 7.25), (8.75, 25.25, 8.75), "metal"), box((6, 24, 6.75), (10, 25, 7.5), "tube_h")]
    e += both((5.25, 23.75, 4.25), (6.5, 25.25, 7.5), "foam") + both((5.25, 25.25, 4.25), (6.5, 26.25, 5.25), "foam")
    m = model(e)
    m["display"] = display({"rotation": [15, 205, 0], "translation": [0, -2.9, 0], "scale": [0.58, 0.58, 0.58]})
    return m


def wall_hanger():
    """墙挂（朝北放置时墙在南面 z=16）：倒角胡桃木底板 + 两颗螺丝 + 短金属臂 + 包泡棉的叉，琴头卡在叉里、琴身贴墙垂下。"""
    e = [
        box((5.5, 3, 14.5), (10.5, 13, 16), "wood"), box((5, 3.5, 14.52), (11, 12.5, 16), "wood"),
        box((6, 3.75, 14), (10, 12.25, 14.5), "wood"),
        box((7.6, 10.75, 13.85), (8.4, 11.5, 14), "chrome"), box((7.6, 4.5, 13.85), (8.4, 5.25, 14), "chrome"),
        box((6.75, 6.5, 13.6), (9.25, 9, 14), "metal"), box((7.4, 7.25, 12.75), (8.6, 8.25, 13.6), "metal"),
        box((6, 7.25, 12.5), (10, 8.25, 13.25), "tube_h"),
    ]
    e += both((5.25, 7, 9.25), (6.5, 8.5, 13.5), "foam") + both((5.25, 8.5, 9.25), (6.5, 9.5, 10.25), "foam")
    m = model(e)
    m["display"] = display({"rotation": [15, 215, 0], "translation": [2.6, 0.3, 0], "scale": [1.15, 1.15, 1.15]})
    return m


def case(upper):
    """展示柜（朝北放置时正面在北 z=0）：胡桃木底座和顶盖、黑金属细角柱、绒布背板、黄铜铭牌、顶上灯条；正面与两侧玻璃。"""
    y0, y1 = (2, 16) if not upper else (0, 14)
    e = [box((0, y0, 15.5), (16, y1, 16), "wood"), box((0.75, y0, 15), (15.25, y1, 15.5), "felt", ("north",))]
    for x in (0, 15.25):
        e += [box((x, y0, 0), (x + 0.75, y1, 0.75), "metal"), box((x, y0, 14.75), (x + 0.75, y1, 15.5), "metal")]
    if not upper:
        e += [box((0.5, 0, 0.5), (15.5, 0.5, 15.5), "metal"), box((0, 0.5, 0), (16, 1.75, 16), "wood_h"),
              box((0.5, 1.75, 0.5), (15.5, 2, 15.5), "felt", ("up",)), box((0, 1.75, 0), (16, 2, 0.5), "wood_h"),
              box((0, 1.75, 0.5), (0.5, 2, 15.5), "wood"), box((15.5, 1.75, 0.5), (16, 2, 15.5), "wood"),
              box((5.5, 0.75, -0.0), (10.5, 1.5, 0.02), "brass", ("north",))]
    else:
        e += [box((0, 14, 0), (16, 14.5, 16), "metal"), box((0, 14.5, 0), (16, 15.5, 16), "wood_h"), box((0.5, 15.5, 0.5), (15.5, 16, 15.5), "wood_h"),
              box((2, 13.6, 2), (14, 14, 3), "light", ("north", "south", "east", "west", "down"), shade=False, glow=True)]
    # 无缝玻璃：只画朝外/朝内的大面，上下沿不画，两格拼起来看不出接缝
    e += [
        box((0.75, y0, 0.25), (15.25, y1, 0.5), "glass", ("north", "south")),
        box((0.25, y0, 0.75), (0.5, y1, 14.75), "glass", ("east", "west")), box((15.5, y0, 0.75), (15.75, y1, 14.75), "glass", ("east", "west")),
    ]
    return model(e, "minecraft:translucent")


def textures():
    """架子用的平铺贴图（32×32 = 16 单位）和展示柜玻璃。"""
    sys.path.insert(0, HERE)
    import random
    from PIL import Image
    from models import pbr as PBR
    os.makedirs(os.path.join(A, "textures", "block", "display"), exist_ok=True)

    def save(rel, img, cv):
        n, sp = PBR.maps(img, cv)
        base = os.path.join(A, "textures", "block", rel)
        img.save(base + ".png")
        n.save(base + "_n.png")
        sp.save(base + "_s.png")

    def paint(rel, material, fn, size=32):
        """fn(x, y, rnd) → (rgb, 高度)。每张贴图自己的随机种子，重跑结果不变。"""
        rnd = random.Random(rel)
        img, cv = Image.new("RGBA", (size, size)), PBR.PbrCanvas((size, size), material, 128)
        for y in range(size):
            for x in range(size):
                c, h = fn(x, y, rnd)
                img.putpixel((x, y), tuple(min(255, max(0, int(v))) for v in c) + (255,))
                cv.set(x, y, material, h)
        save("display/" + rel, img, cv)

    def tint(c, d):
        return tuple(v + d for v in c)

    powder, foam, walnut = (50, 52, 58), (62, 61, 64), (104, 66, 41)
    paint("metal", "matte", lambda x, y, r: (tint(powder, r.choice((-3, 0, 0, 3))), 128))
    lit, dark = (92, 96, 105), (38, 40, 45)
    paint("tube_v", "matte", lambda x, y, r: ((lit, 150) if x % 2 else (dark, 110)))
    paint("tube_h", "matte", lambda x, y, r: ((lit, 150) if y % 2 else (dark, 110)))
    paint("chrome_tube", "chrome", lambda x, y, r: (((226, 230, 236), 150) if x % 2 else ((128, 134, 144), 110)))
    paint("foam", "rubber", lambda x, y, r: (tint(foam, r.choice((-3, 0, 0, 3))), 128))
    paint("rubber", "rubber", lambda x, y, r: (tint((34, 34, 37), 8 if y % 4 == 0 else 0), 128))
    grain = random.Random("grain")
    col = [grain.choice((-14, -8, -3, 0, 0, 5, 9)) for _ in range(32)]
    paint("walnut", "gloss_wood", lambda x, y, r: (tint(walnut, col[(x + (1 if y % 13 > 8 else 0)) % 32] + r.choice((-2, 0, 0, 2))), 128))
    paint("walnut_h", "gloss_wood", lambda x, y, r: (tint(walnut, col[(y + (1 if x % 13 > 8 else 0)) % 32] + r.choice((-2, 0, 0, 2))), 128))
    paint("felt", "cloth", lambda x, y, r: (tint((58, 64, 78), (4 if (x + y) % 2 else -2) + r.choice((-2, 0, 2))), 128 if (x + y) % 2 else 120))
    paint("brass", "gold", lambda x, y, r: (tint((206, 164, 82), 14 if y % 3 == 0 else 0), 128))
    paint("light", "led_on", lambda x, y, r: ((255, 240, 208), 128))

    PBR.MATERIALS.setdefault("glass", (250, 10, 0, 255))
    img = Image.new("RGBA", (16, 16), (214, 232, 238, 14))      # 几乎看不见的玻璃，两道很淡的斜向反光
    px = img.load()
    for i in range(16):
        for d, a in ((0, 40), (1, 26), (6, 22)):
            x = i + d - 4
            if 0 <= x < 16:
                px[x, 15 - i] = (238, 248, 250, a)
    save("display_glass", img, PBR.PbrCanvas((16, 16), "glass", 255))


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


def auto_uv(e, face):
    """原版在没写 uv 时用的坐标（按方块内位置平铺）。"""
    (x0, y0, z0), (x1, y1, z1) = e["from"], e["to"]
    return {"up": [x0, z0, x1, z1], "down": [x0, 16 - z1, x1, 16 - z0], "north": [16 - x1, 16 - y1, 16 - x0, 16 - y0],
            "south": [x0, 16 - y1, x1, 16 - y0], "west": [z0, 16 - y1, z1, 16 - y0], "east": [16 - z1, 16 - y1, 16 - z0, 16 - y0]}[face]


def stack(lower, upper):
    """两半拼成一个两格高的物品模型。上半要先按自己那一格写死 uv：
    y 超过 16 时自动 uv 会越界，采到图集里隔壁的贴图（之前架子图标顶上发紫就是采到了法线贴图）。"""
    top = json.loads(json.dumps(upper["elements"]))
    for e in top:
        for f, face in e["faces"].items():
            face["uv"] = auto_uv(e, f)
        e["from"][1] += 16
        e["to"][1] += 16
    return lower["elements"] + top


def whole_case():
    m = model(stack(case(False), case(True)), "minecraft:translucent")
    m["display"] = display({"rotation": [18, 205, 0], "translation": [0, -3.3, 0], "scale": [0.43, 0.43, 0.43]})
    return m


def write(rel, data):
    path = os.path.join(A, rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=1)


def main():
    textures()
    full = stand()
    lower, upper = split_halves(full)
    write("models/block/guitar_stand_lower.json", lower)
    write("models/block/guitar_stand_upper.json", upper)
    full["elements"] = stack(lower, upper)
    write("models/item/guitar_stand.json", full)          # 物品用完整模型（物品模型可以超出一格）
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
    write("models/item/guitar_display_case.json", whole_case())       # 图标画完整的两格柜子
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
