#!/usr/bin/env python3
"""
审美关卡的预览套装：一条命令出给用户看的图，写成 <输出目录>/j3_<套名>_*.png。
用法：python3 tools/preview_sets.py <套名> [--out docs/preview]

SETS 里每一套都有 kind，按 kind 找 RENDERERS 里的渲染函数：
- "items"：16×16 物品贴图放大比较（和原版贴图并排一张、放在物品栏格子里一张）；带 label_colors 时再出一张
  "16 种标签颜色并排"（§19）。我们的物品写物品模型（按 layer0、layer1… 叠起来，layer1 按默认标签色染色，和游戏一样），
  原版的写贴图。
Task 4 起加 "blocks"（多方块整套摆设的场景），只需在 RENDERERS 里加一个函数、在 SETS 里加 kind="blocks" 的条目，
已有的套装不用改。

原版贴图只在出图时从本机 Gradle 缓存里的 Minecraft 客户端 jar 读取（不复制进仓库）；
找不到时用 RIFF_VANILLA_JAR 指定 jar 路径，否则原版位置画一个问号格。
"""
import argparse
import glob
import io
import os
import sys
import zipfile

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import pixfont as PF  # noqa: E402

ASSETS = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources", "assets"))
DEFAULT_OUT = os.path.normpath(os.path.join(HERE, "..", "docs", "preview"))

SETS = {
    "discs": {
        "kind": "items",
        "items": ["riffcraft:item/blank_disc", "riffcraft:item/master_disc"],
        "vanilla": ["minecraft:item/music_disc_13", "minecraft:item/music_disc_cat"],
        "label_colors": "riffcraft:item/master_disc",
    },
}

ZOOM = 16           # 比较图：每个贴图像素放大 16 倍
SLOT_ZOOM = 8       # 物品栏图：整块界面放大 8 倍（相当于很大的界面缩放）
GUI_BG = (198, 198, 198)                                       # 原版容器界面底色
SLOT_DARK, SLOT_LIGHT, SLOT_FILL = (55, 55, 55), (255, 255, 255), (139, 139, 139)
INK = (64, 64, 64)


# ------------------------------------------------------------------ 贴图来源
_JAR_GLOBS = [
    "~/.gradle/caches/fabric-loom/1.21.1/**/client-extra.jar",
    "~/.gradle/caches/neoformruntime/artifacts/minecraft_1.21.1_client.jar",
    "~/.gradle/caches/fabric-loom/1.21.1/minecraft-client.jar",
]


def _vanilla_jar():
    env = os.environ.get("RIFF_VANILLA_JAR")
    if env:
        return env if os.path.isfile(env) else None
    for g in _JAR_GLOBS:
        for p in sorted(glob.glob(os.path.expanduser(g), recursive=True)):
            return p
    return None


def _missing():
    """原版贴图找不到时的占位：灰底问号。"""
    img = Image.new("RGBA", (16, 16), (90, 90, 90, 255))
    PF.stamp(img, "?", 7, 5, (230, 230, 230))
    return img


def load_texture(ref):
    """riffcraft:… 从本仓库资源读；minecraft:… 从本机客户端 jar 读，读不到给占位图。"""
    ns, path = ref.split(":")
    if ns != "minecraft":
        return Image.open(os.path.join(ASSETS, ns, "textures", path + ".png")).convert("RGBA")
    jar = _vanilla_jar()
    if jar is None:
        print(f"warning: no Minecraft client jar found, {ref} drawn as placeholder", file=sys.stderr)
        return _missing()
    with zipfile.ZipFile(jar) as z:
        try:
            data = z.read(f"assets/minecraft/textures/{path}.png")
        except KeyError:
            print(f"warning: {ref} not in {jar}", file=sys.stderr)
            return _missing()
    return Image.open(io.BytesIO(data)).convert("RGBA")


def load_item(ref, tints=None):
    """物品模型（item/generated）的样子：layer0、layer1… 依次叠起来；tints[i] 给 layerN 染色（同游戏的 tintindex）。"""
    import json
    ns, path = ref.split(":")
    with open(os.path.join(ASSETS, ns, "models", path + ".json"), encoding="utf-8") as f:
        layers = json.load(f)["textures"]
    out = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    i = 0
    while f"layer{i}" in layers:
        layer = load_texture(layers[f"layer{i}"])
        if tints and i in tints:
            import gen_accessories
            layer = gen_accessories.tint(layer, tints[i])
        out.alpha_composite(layer)
        i += 1
    return out


def _default_tints(ref):
    """和游戏里没有组件时一样：母带唱片的标签（tintindex 1）用默认红。"""
    if ref.endswith("master_disc"):
        import gen_accessories
        return {1: gen_accessories.LABEL_DEFAULT}
    return None


def _label(text):
    return text.split("/")[-1].upper().replace("MUSIC_DISC_", "DISC ").replace("_", " ")


# ------------------------------------------------------------------ kind = "items"
def _compare(textures, labels, gap_after):
    """放大 ZOOM 倍并排，下面写名字；gap_after 之后多空一段（我们的 | 原版的）。"""
    tile, pad, sep = 16 * ZOOM, 24, 64
    w = pad + len(textures) * (tile + pad) + sep
    h = pad + tile + 8 + 5 * 3 + pad
    img = Image.new("RGBA", (w, h), GUI_BG + (255,))
    x = pad
    for i, (t, name) in enumerate(zip(textures, labels)):
        big = t.resize((tile, tile), Image.NEAREST)
        img.alpha_composite(big, (x, pad))
        tw = PF.text_width(name, 3)
        PF.stamp(img, name, x + (tile - tw) // 2, pad + tile + 8, INK, scale=3)
        x += tile + pad + (sep if i == gap_after else 0)
    return img


def _slots(textures):
    """原版物品栏格子（18×18，左上暗、右下亮的凹槽）里各放一个，整块放大 SLOT_ZOOM 倍。"""
    n, border = len(textures), 7
    w, h = border * 2 + n * 18, border * 2 + 18
    img = Image.new("RGBA", (w, h), GUI_BG + (255,))
    for i, t in enumerate(textures):
        x0, y0 = border + i * 18, border
        for x in range(18):
            for y in range(18):
                if x == 17 or y == 17:
                    c = SLOT_LIGHT if not (x == 0 or y == 0) else SLOT_FILL
                elif x == 0 or y == 0:
                    c = SLOT_DARK
                else:
                    c = SLOT_FILL
                img.putpixel((x0 + x, y0 + y), c + (255,))
        img.alpha_composite(t, (x0 + 1, y0 + 1))
    return img.resize((w * SLOT_ZOOM, h * SLOT_ZOOM), Image.NEAREST)


def render_items(name, spec, out):
    ours = [load_item(r, _default_tints(r)) for r in spec["items"]]
    vanilla = [load_texture(r) for r in spec.get("vanilla", [])]
    labels = [_label(r) for r in spec["items"] + spec.get("vanilla", [])]
    paths = []
    p = os.path.join(out, f"j3_{name}_compare.png")
    _compare(ours + vanilla, labels, len(ours) - 1).save(p)
    paths.append(p)
    p = os.path.join(out, f"j3_{name}_slots.png")
    _slots(ours + vanilla).save(p)
    paths.append(p)
    if "label_colors" in spec:
        p = os.path.join(out, f"j3_{name}_labels.png")
        _label_grid(spec["label_colors"]).save(p)
        paths.append(p)
    return paths


def _label_grid(ref, cols=8, zoom=10):
    """16 种标签颜色：8 × 2 格（DyeColor 顺序），每格放大 zoom 倍，下面写染料名。"""
    import gen_accessories
    tile, pad = 16 * zoom, 16
    names = list(gen_accessories.LABEL_COLORS)
    rows = (len(names) + cols - 1) // cols
    cell_h = tile + 6 + 5 * 2 + pad
    img = Image.new("RGBA", (pad + cols * (tile + pad), pad + rows * cell_h), GUI_BG + (255,))
    for i, n in enumerate(names):
        x, y = pad + (i % cols) * (tile + pad), pad + (i // cols) * cell_h
        disc = load_item(ref, {1: gen_accessories.LABEL_COLORS[n]})
        img.alpha_composite(disc.resize((tile, tile), Image.NEAREST), (x, y))
        text = n.upper().replace("_", " ")
        tw = PF.text_width(text, 2)
        PF.stamp(img, text, x + (tile - tw) // 2, y + tile + 6, INK, scale=2)
    return img


RENDERERS = {"items": render_items}


def render(name, out=DEFAULT_OUT):
    """出一套预览图，返回写出的文件路径。套名不存在时抛 KeyError。"""
    spec = SETS[name]
    os.makedirs(out, exist_ok=True)
    return RENDERERS[spec["kind"]](name, spec, out)


def main(argv=None):
    ap = argparse.ArgumentParser(description="render an aesthetic-gate preview set")
    ap.add_argument("set", choices=sorted(SETS))
    ap.add_argument("--out", default=DEFAULT_OUT)
    a = ap.parse_args(argv)
    for p in render(a.set, a.out):
        print(p)


if __name__ == "__main__":
    sys.exit(main())
