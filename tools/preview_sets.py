#!/usr/bin/env python3
"""
审美关卡的预览套装：一条命令出给用户看的图，写成 <输出目录>/j3_<套名>_*.png。
用法：python3 tools/preview_sets.py <套名> [--out docs/preview]

SETS 里每一套都有 kind，按 kind 找 RENDERERS 里的渲染函数：
- "items"：16×16 物品贴图放大比较（和原版贴图并排一张、放在物品栏格子里一张）；带 label_colors 时再出一张
  "16 种标签颜色并排"（§19）。我们的物品写物品模型（按 layer0、layer1… 叠起来，layer1 按默认标签色染色，和游戏一样），
  原版的写贴图。
- "blocks"（Task 4 起）：多方块整套摆设的场景，每个场景出正面、斜上方、暗处三张，外加一张旁边站着玩家的对照图；
  带 compare 时再出一张和已有设备并排的比例对照；带 far 时再出一张"约几格外看过去"的真实像素大小对照
  （见下面 kind = "blocks" 一节）。套装由各设备的生成器用 register() 登记。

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


# ------------------------------------------------------------------ kind = "blocks"
# 多方块整套摆设：每个场景 = 方块状态（朝向 + 灯之类的属性）+ 部件姿势（BER 画的会动的部件放在哪、转多少）。
# 场景：{"name": 场景名, "block": 方块 id, "shape": 格子表（gear.SHAPES[...]）,
#        "facing": 朝向（默认 north）, "state": {属性: 值}, "parts": [(部件名, 变换)]}
# 部件的变换把部件坐标（以它的转轴为原点）换到整套的世界坐标，用 pose(...) 写；整套坐标以主格为 0–16。
# 每个设备的生成器 import 时调用 register(套名, {"kind": "blocks", "scenes": [...]}) 登记，模块名写进 SET_MODULES。

SET_MODULES = ("gen_desk", "gen_turntable", "gen_lathe")   # 登记方块套装的生成器模块；命令行和 render() 出图前先 import

_DIR = {"north": (0, 0, -1), "east": (1, 0, 0), "south": (0, 0, 1), "west": (-1, 0, 0)}
_CCW = {"north": "west", "west": "south", "south": "east", "east": "north"}       # 观众的右手边
_OPP = {"north": "south", "south": "north", "east": "west", "west": "east"}
_FACING_Y = {"north": 0, "east": 90, "south": 180, "west": 270}
BG, BG_DARK = (52, 56, 64), (10, 12, 16)
PLAYER_H = 28.8                                              # 1.8 格高的玩家（模型单位）


def register(name, spec):
    SETS[name] = spec


def _load_modules():
    # 命令行运行时本模块叫 __main__：让生成器里的 "import preview_sets" 拿到同一个模块，登记到同一份 SETS
    sys.modules.setdefault("preview_sets", sys.modules[__name__])
    for m in SET_MODULES:
        __import__(m)


def cell_offset(shape, facing, i):
    """格子 i 相对主格的平移（模型单位），与 Java 的 MultiblockShape.cellPos 一致：右 = facing 逆时针，后 = facing 反向。"""
    r, u, b = shape[i]
    R, B = _DIR[_CCW[facing]], _DIR[_OPP[facing]]
    return tuple(16 * (R[k] * r + B[k] * b) + (16 * u if k == 1 else 0) for k in range(3))


def _rot_y(deg):
    """blockstate 的 "y" 旋转：绕方块中心 (8, ·, 8) 顺时针（从上往下看），90° 时朝北的正面转到朝东。"""
    n = (deg // 90) % 4

    def t(p):
        x, y, z = p
        for _ in range(n):
            x, z = 16 - z, x
        return (x, y, z)
    return t


def pose(offset, yaw=0.0, pitch=0.0):
    """部件姿势（和 BER 一样）：先绕 x 轴转 pitch、再绕 y 轴转 yaw（右手定则，度），最后平移到 offset。"""
    import math
    cy, sy = math.cos(math.radians(yaw)), math.sin(math.radians(yaw))
    cp, sp = math.cos(math.radians(pitch)), math.sin(math.radians(pitch))

    def t(p):
        x, y, z = p
        y, z = y * cp - z * sp, y * sp + z * cp
        x, z = x * cy + z * sy, -x * sy + z * cy
        return (x + offset[0], y + offset[1], z + offset[2])
    return t


def place(offset, scale=1.0):
    """比例对照里摆一个别的模型：按 scale 绕模型中心 (8, 8, 8) 缩放、底面仍贴地，再平移 offset（整套坐标）。
    scale = 0.5 就是 PedalBlockRenderer 在世界里画效果器的样子。"""
    def t(p):
        x, y, z = p
        return ((x - 8) * scale + 8 + offset[0], y * scale + offset[1], (z - 8) * scale + 8 + offset[2])
    return t


def _matches(when, props):
    return all(str(props.get(k)) in str(v).split("|") for k, v in when.items())


def _split_id(block_id):
    from models import gear as Gr
    return block_id.split(":") if ":" in block_id else (Gr.MOD, block_id)


def assemble(block_id, shape, facing="north", parts=(), state=None, dark=False):
    """按 blockstate 的 multipart 把每格的模型（和叠加的灯）摆到世界位置，再加上部件，返回 preview 的面列表。"""
    import json
    import preview as PV
    ns, path = _split_id(block_id)
    with open(os.path.join(PV.ASSETS, ns, "blockstates", path + ".json"), encoding="utf-8") as f:
        mp = json.load(f)["multipart"]
    extra = {k: str(v).lower() if isinstance(v, bool) else str(v) for k, v in (state or {}).items()}
    faces = []
    for i in range(len(shape)):
        props = {"facing": facing, "cell": str(i)} | extra
        off = cell_offset(shape, facing, i)
        for entry in mp:
            if not _matches(entry["when"], props):
                continue
            apply = entry["apply"]
            rot = _rot_y(apply.get("y", 0))

            def t(p, rot=rot, off=off):
                q = rot(p)
                return (q[0] + off[0], q[1] + off[1], q[2] + off[2])
            faces += PV.collect_faces(PV.load_model(apply["model"]), t, dark=dark)
    for name, transform in parts:
        ref = name if ":" in name else f"{ns}:part/{name}"
        faces += PV.collect_faces(PV.load_model(ref), transform, dark=dark)
    return faces


def _player_faces(facing):
    """1.8 格高的玩家色块（腿、身子、头），站在整套的左手边（观众看过去），用来对照大小。"""
    import preview as PV
    s = PLAYER_H / 32                                   # 每皮肤像素多少模型单位
    x0, z0 = 16 + 4, 8 - 2 * s                          # 朝北时：主格左边（+x）空 4 单位
    boxes = (((x0, 0, z0), (x0 + 8 * s, 12 * s, z0 + 4 * s), (60, 60, 160)),
             ((x0, 12 * s, z0), (x0 + 8 * s, 24 * s, z0 + 4 * s), (0, 170, 170)),
             ((x0, 24 * s, z0 - 2 * s), (x0 + 8 * s, 32 * s, z0 + 6 * s), (170, 125, 100)))
    rot = _rot_y(_FACING_Y[facing])
    shade = {"up": 1.0, "north": 0.8, "south": 0.8, "east": 0.62, "west": 0.62, "down": 0.5}
    out = []
    for a, b, rgb in boxes:
        for d, k in shade.items():
            img = Image.new("RGBA", (4, 4), tuple(int(v * k) for v in rgb) + (255,))
            out.append(([rot(c) for c in PV.face_corners(d, a, b)], img))
    return out


def _cam(facing, x, y, z):
    """朝北时的镜头方向 (x, y, z) 按朝向转过去（正面始终对着镜头）。"""
    for _ in range(_FACING_Y[facing] // 90):
        x, z = -z, x
    return (x, y, z)


VIEWS = (("front", (0.0, 0.0, -1.0), False), ("above", (0.55, 0.75, -1.0), False), ("dark", (0.55, 0.75, -1.0), True))


FAR_SCREEN_H, FAR_FOV = 1080, 70                             # 远处看：1080p 屏幕、原版默认视野 70°（竖直）
FAR_CAM = (0.3, 0.12, -1.0)                                  # 站着平视：略偏左、略高（眼高 1.62 格，灯箱约 1.4 格）


def far_px_per_block(distance):
    """distance 格外，一格在 FAR_SCREEN_H 高的屏幕上占多少像素（透视按这个距离的平均比例近似成正交）。"""
    import math
    return FAR_SCREEN_H / (2 * distance * math.tan(math.radians(FAR_FOV / 2)))


def render_far(scenes, far):
    """远处看的对照图：far["scenes"] 这几个场景并排，上排白天、下排夜里，按 far["distance"] 格外的真实像素大小出图
    （不放大），每张下面写场景名。"""
    import preview as PV
    by_name = {sc["name"]: sc for sc in scenes}
    ppu = far_px_per_block(far["distance"]) / 16
    tiles = []
    for dark in (False, True):
        row = []
        for n in far["scenes"]:
            sc = by_name[n]
            f = sc.get("facing", "north")
            faces = assemble(sc["block"], sc["shape"], f, sc.get("parts", ()), sc.get("state"), dark=dark)
            row.append((n, PV.bg(PV.render(faces, _cam(f, *FAR_CAM), px_per_unit=ppu), BG_DARK if dark else BG)))
        tiles.append(row)
    tw = max(im.width for row in tiles for _, im in row)
    th = max(im.height for row in tiles for _, im in row)
    label = 10
    out = Image.new("RGBA", (tw * len(far["scenes"]), (th + label) * 2), BG + (255,))
    for r, row in enumerate(tiles):
        for c, (n, im) in enumerate(row):
            x, y = c * tw, r * (th + label)
            out.alpha_composite(im, (x + (tw - im.width) // 2, y))
            PF.stamp(out, n.upper(), x + 4, y + th + 2, (220, 220, 220))
    out.info["view"] = "far"
    return out


def render_set(name, scenes, size=640, compare=(), far=None):
    """每个场景出正面、斜上方、暗处三张，外加第一个场景旁边站着 1.8 格高玩家色块的对照图。
    compare（[(模型 id, place(...) 变换)]）不为空时再出一张比例对照："scale"——第一个场景 + 玩家 + 这些已有设备并排。
    返回 PIL 图，im.info["view"] 是 "<场景>_<视角>"、"player" 或 "scale"。"""
    import preview as PV
    out = []
    for sc in scenes:
        f = sc.get("facing", "north")
        for view, cam, dark in VIEWS:
            faces = assemble(sc["block"], sc["shape"], f, sc.get("parts", ()), sc.get("state"), dark=dark)
            im = PV.bg(PV.render(faces, _cam(f, *cam), size=size), BG_DARK if dark else BG)
            im.info["view"] = f"{sc['name']}_{view}"
            out.append(im)
    sc = scenes[0]
    f = sc.get("facing", "north")
    faces = assemble(sc["block"], sc["shape"], f, sc.get("parts", ()), sc.get("state")) + _player_faces(f)
    im = PV.bg(PV.render(faces, _cam(f, 0.35, 0.25, -1.0), size=size), BG)
    im.info["view"] = "player"
    out.append(im)
    if compare:
        for ref, transform in compare:
            faces += PV.collect_faces(PV.load_model(ref), transform)
        im = PV.bg(PV.render(faces, _cam(f, 0.35, 0.25, -1.0), size=size * 3 // 2), BG)
        im.info["view"] = "scale"
        out.append(im)
    if far:
        out.append(render_far(scenes, far))
    return out


def render_blocks(name, spec, out):
    paths = []
    for im in render_set(name, spec["scenes"], compare=spec.get("compare", ()), far=spec.get("far")):
        p = os.path.join(out, f"j3_{name}_{im.info['view']}.png")
        im.save(p)
        paths.append(p)
    return paths


RENDERERS = {"items": render_items, "blocks": render_blocks}


def render(name, out=DEFAULT_OUT):
    """出一套预览图，返回写出的文件路径。套名不存在时抛 KeyError。"""
    _load_modules()
    spec = SETS[name]
    os.makedirs(out, exist_ok=True)
    return RENDERERS[spec["kind"]](name, spec, out)


def main(argv=None):
    _load_modules()
    ap = argparse.ArgumentParser(description="render an aesthetic-gate preview set")
    ap.add_argument("set", choices=sorted(SETS))
    ap.add_argument("--out", default=DEFAULT_OUT)
    a = ap.parse_args(argv)
    for p in render(a.set, a.out):
        print(p)


if __name__ == "__main__":
    sys.exit(main())
