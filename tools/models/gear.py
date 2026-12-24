"""
设备（效果器、箱头、箱体、效果器板、线材等）的新风格生成工具：与吉他同一套——
格子层每单位 2 像素（0.5 单位一格，纯色分块）→ detail.refine 细分 4×4 加淡质感 → LabPBR。
文字在细分之后用 pixfont 盖在细节层上（品牌/型号可读，旋钮标注只做小记号）。
"""
import hashlib
import math
import io
import json
import os

from PIL import Image

from . import detail as DETAIL
from . import pbr as PBR
from . import pixfont as PF

TPU = 2                      # 格子层：每单位像素
N = 32                       # 格子层贴图边长（16 单位）
PX = TPU * DETAIL.F          # 细节层：每单位像素（8）
# 附属模组可用环境变量把生成结果写进自己的命名空间：RIFF_MOD_ID（命名空间）、RIFF_RESOURCES（common/src/main/resources 目录）
MOD = os.environ.get("RIFF_MOD_ID", "riffcraft")
HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.normpath(os.path.join(os.environ.get("RIFF_RESOURCES", os.path.join(HERE, "..", "common", "src", "main", "resources")), "assets", MOD))
TEX_DIR = os.path.join(ASSETS, "textures", "item", "gear", "gen")




def shade(rgb, k):
    return tuple(max(0, min(255, int(v * k))) for v in rgb)


def face(w_units, h_units, paint):
    """一张面的贴图：w×h 单位，paint(i, j) → (rgb, 材质, 高度) 或 None（透明）。i 向右、j 向下，0.5 单位一格。
    返回细节层（128×128）贴图，info["pbr"] 带材质。"""
    cw, ch = int(round(w_units * TPU)), int(round(h_units * TPU))
    img = Image.new("RGBA", (N, N), (0, 0, 0, 0))
    cv = PBR.PbrCanvas((N, N))
    px = img.load()
    for j in range(min(ch, N)):
        for i in range(min(cw, N)):
            r = paint(i, j)
            if r is None:
                continue
            rgb, mat, h = r
            px[i, j] = tuple(rgb) + (255,)
            cv.set(i, j, mat, h)
    img.info["pbr"] = cv
    return DETAIL.refine(img)


def flat(rgb, mat, w_units=16, h_units=16, edge=True):
    """单色面（边缘一圈略低形成倒角）。"""
    cw, ch = int(w_units * TPU), int(h_units * TPU)
    return face(w_units, h_units, lambda i, j: (rgb, mat, 110 if edge and (i in (0, cw - 1) or j in (0, ch - 1)) else 128))


def text(img, s, u, v, rgb, scale=1, center=True, gap=1):
    """在细节层上写字：(u, v) 单位坐标（center=True 时为文字中心的 u、顶边的 v）。"""
    w = PF.text_width(s, scale, gap=gap)
    x = int(round(u * PX - (w / 2 if center else 0)))
    y = int(round(v * PX))
    PF.stamp(img, s, x, y, rgb, scale=scale, canvas=img.info["pbr"], material="plastic", height=150)
    return w


def mark(img, u, v, w_px, h_px, rgb):
    """小记号（旋钮刻度、箭头等）：细节层上的小矩形。"""
    px = img.load()
    cv = img.info["pbr"]
    x0, y0 = int(round(u * PX - w_px / 2)), int(round(v * PX))
    for y in range(y0, y0 + h_px):
        for x in range(x0, x0 + w_px):
            if 0 <= x < img.width and 0 <= y < img.height and px[x, y][3]:
                px[x, y] = tuple(rgb) + (255,)
                cv.set(x, y, "plastic", 150)


def _snap(v):
    return math.floor(v * 2 + 0.5) / 2      # 四舍五入到 0.5（Python 的 round 是银行家舍入，会让同样大小的零件变宽变窄）


def box(x0, y0, z0, x1, y1, z1, faces, name=None, rotation=None, emissive=False):
    """faces: {"up": ("tex", [u0, v0, u1, v1], rot) | "tex", ...}；缺省 uv 用元素尺寸。坐标吸附到 0.5。"""
    x0, y0, z0, x1, y1, z1 = (_snap(v) for v in (x0, y0, z0, x1, y1, z1))
    dims = {"north": (x1 - x0, y1 - y0), "south": (x1 - x0, y1 - y0), "east": (z1 - z0, y1 - y0),
            "west": (z1 - z0, y1 - y0), "up": (x1 - x0, z1 - z0), "down": (x1 - x0, z1 - z0)}
    fs = {}
    for f, spec in faces.items():
        if isinstance(spec, tuple):
            tex, uv = spec[0], spec[1]
            rot = spec[2] if len(spec) > 2 else 0
        else:
            tex, uv, rot = spec, [0, 0, dims[f][0], dims[f][1]], 0
        fs[f] = {"texture": "#" + tex, "uv": uv}
        if rot:
            fs[f]["rotation"] = rot
    e = {"from": [x0, y0, z0], "to": [x1, y1, z1], "faces": fs}
    if name:
        e["name"] = name
    if rotation:
        e["rotation"] = rotation
    if emissive:      # 不开光影时也发光（光影下另有 LabPBR 自发光）
        e["neoforge_data"] = {"block_light": 15, "sky_light": 15}
    return e


def write_texture(img):
    """按内容 + 材质哈希写贴图与 _n/_s，返回贴图 id。"""
    buf = io.BytesIO()
    img.save(buf, "PNG")
    data = buf.getvalue()
    cv = img.info["pbr"]
    sig = ("|".join(cv.mat) + "|" + ",".join(map(str, cv.height))).encode()
    h = hashlib.sha1(data + sig).hexdigest()[:12]
    os.makedirs(TEX_DIR, exist_ok=True)
    path = os.path.join(TEX_DIR, h + ".png")
    if not all(os.path.exists(os.path.join(TEX_DIR, h + x)) for x in (".png", "_n.png", "_s.png")):
        # 先写 _n/_s、最后写本体：生成中途被打断时不会留下"有本体、缺 _n/_s"而下次又被跳过的贴图
        n_img, s_img = PBR.maps(img, cv)
        n_img.save(os.path.join(TEX_DIR, h + "_n.png"))
        s_img.save(os.path.join(TEX_DIR, h + "_s.png"))
        with open(path, "wb") as f:
            f.write(data)
    return f"{MOD}:item/gear/gen/{h}"


def held(scale=0.44, up=4.2):
    """方块物品的父模型 + 第一人称手持位置：抬高、面板朝自己（原版默认是背面朝自己，矮机器还会掉出画面）。左手由原版自动镜像。"""
    d = {"rotation": [20, 160, 0], "translation": [0, up, 0], "scale": [scale] * 3}
    return {"parent": "minecraft:block/block", "display": {"firstperson_righthand": d, "firstperson_lefthand": d}}


def write_model(rel, elements, textures, extra=None):
    """rel：相对 models/ 的路径（不带 .json）；textures：{key: Image}（已写好的贴图 id 字符串也行）。"""
    refs = {k: v if isinstance(v, str) else write_texture(v) for k, v in textures.items()}
    refs.setdefault("particle", next(iter(refs.values())))
    model = {"textures": refs, "elements": elements}
    if extra:
        model.update(extra)
    path = os.path.join(ASSETS, "models", rel + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(model, f, separators=(",", ":"))
    return model


def clear_generated():
    if os.path.isdir(TEX_DIR):
        for f in os.listdir(TEX_DIR):
            if f.endswith(".png"):
                os.remove(os.path.join(TEX_DIR, f))


# ------------------------------------------------------------------ 多方块整套摆设（J3）
# 整套坐标系 = 朝北模型的坐标系（与 J2 一样：正面 z 小、背面 z 大，+x 是观众的左手边），J2 的模型原样沿用、不镜像。
# 格子按 Java 的 MultiblockShape 写成 (右, 上, 后)；"右" 是观众的右手边 = 模型的 −x，所以
#   格子 (r, u, b) 在整套坐标系里占 x ∈ [−16r, 16 − 16r]、y ∈ [16u, 16u + 16]、z ∈ [16b, 16b + 16]。
# 每格写一个自己的方块模型（格内 0–16 坐标），blockstate 用 multipart 按 facing × cell 选。

SHAPES = {                      # 与 block/multi/MultiblockShape.java 的常量一致
    "DESK": [(0, 0, 0)],
    "RECORD_PLAYER": [(0, 0, 0)],
    "BURNER": [(0, 0, 0), (1, 0, 0)],
    # 设备改版（去家具）之前的形状：老存档里的老格子（迁移前）还认这些格号；分格 / 预览的测试也拿它们当多格夹具
    "LEGACY_DESK": [(0, 0, 0), (1, 0, 0), (0, 1, 0), (1, 1, 0)],
    "LEGACY_RECORD_PLAYER": [(0, 0, 0), (0, 1, 0)],
    "LEGACY_BURNER": [(0, 0, 0), (1, 0, 0), (0, 1, 0), (1, 1, 0)],
}
EMPTY_CELL = "empty_cell"       # 老格子（格号超出现在的形状）的空模型：blockstate 不能缺变体
FACINGS = ("north", "east", "south", "west")
FACING_Y = {"north": 0, "east": 90, "south": 180, "west": 270}
ALL6 = ("north", "south", "east", "west", "up", "down")
# 面在哪根轴的哪一端（切开后只有贴着原盒子那一端的段保留这个面）
_FACE_SIDE = {"west": (0, 0), "east": (0, 1), "down": (1, 0), "up": (1, 1), "north": (2, 0), "south": (2, 1)}


def cell_origin(cell):
    """格子 (右, 上, 后) 的格内原点在整套坐标系里的位置。"""
    r, u, b = cell
    return (-16 * r, 16 * u, 16 * b)


def _num(v):
    v = round(float(v), 4)
    return int(v) if v == int(v) else v


def _translate(e, d):
    """元素平移 d（from、to、旋转中心一起）；返回新元素。"""
    out = json.loads(json.dumps(e))
    out["from"] = [_num(a + b) for a, b in zip(e["from"], d)]
    out["to"] = [_num(a + b) for a, b in zip(e["to"], d)]
    if "rotation" in e:
        out["rotation"]["origin"] = [_num(a + b) for a, b in zip(e["rotation"]["origin"], d)]
    return out


def _face_corners(d, a, b):
    """面的四个角，顺序对应贴图 (u0,v0)、(u1,v0)、(u1,v1)、(u0,v1)，与 tools/preview.py 和游戏的 FaceInfo 一致。"""
    x1, y1, z1 = a
    x2, y2, z2 = b
    return {
        "north": [(x2, y2, z1), (x1, y2, z1), (x1, y1, z1), (x2, y1, z1)],
        "south": [(x1, y2, z2), (x2, y2, z2), (x2, y1, z2), (x1, y1, z2)],
        "east": [(x2, y2, z2), (x2, y2, z1), (x2, y1, z1), (x2, y1, z2)],
        "west": [(x1, y2, z1), (x1, y2, z2), (x1, y1, z2), (x1, y1, z1)],
        "up": [(x1, y2, z1), (x2, y2, z1), (x2, y2, z2), (x1, y2, z2)],
        "down": [(x1, y1, z2), (x2, y1, z2), (x2, y1, z1), (x1, y1, z1)],
    }[d]


def _uv_map(d, a, b, face):
    """原面的贴图坐标是面上位置的仿射函数：返回 p ↦ (u, v)。
    面旋转 R 时，第 k 个角拿到的是未旋转时第 (k − R/90) mod 4 个角的 uv（贴图顺时针转）。"""
    u0, v0, u1, v1 = face["uv"]                 # box() 总是写 uv（游戏缺省 uv 按元素位置算，这里不支持缺省）
    base = [(u0, v0), (u1, v0), (u1, v1), (u0, v1)]
    k = face.get("rotation", 0) // 90
    C = _face_corners(d, a, b)
    uv = [base[(i - k) % 4] for i in range(4)]
    e1 = [C[1][i] - C[0][i] for i in range(3)]
    e3 = [C[3][i] - C[0][i] for i in range(3)]
    n1, n3 = sum(v * v for v in e1), sum(v * v for v in e3)

    def at(p):
        q = [p[i] - C[0][i] for i in range(3)]
        s = sum(q[i] * e1[i] for i in range(3)) / n1 if n1 else 0.0
        t = sum(q[i] * e3[i] for i in range(3)) / n3 if n3 else 0.0
        return tuple(uv[0][j] + s * (uv[1][j] - uv[0][j]) + t * (uv[3][j] - uv[0][j]) for j in range(2))
    return at


def _piece(e, lo, hi):
    """原元素 e 在 [lo, hi] 里的那一段（整套坐标系）：只保留贴着原盒子外表面的面，uv 按位置裁。"""
    a, b = e["from"], e["to"]
    out = {k: v for k, v in e.items() if k not in ("from", "to", "faces")}
    out["from"], out["to"] = list(lo), list(hi)
    faces = {}
    for d, f in e["faces"].items():
        axis, end = _FACE_SIDE[d]
        if (hi if end else lo)[axis] != (b if end else a)[axis]:
            continue                                   # 切口处：原盒子这里没有面
        at = _uv_map(d, a, b, f)
        P = _face_corners(d, lo, hi)
        k = f.get("rotation", 0) // 90
        p0, p2 = at(P[k % 4]), at(P[(k + 2) % 4])
        nf = dict(f)
        nf["uv"] = [_num(p0[0]), _num(p0[1]), _num(p2[0]), _num(p2[1])]
        faces[d] = nf
    out["faces"] = faces
    # 键的顺序和 box() 一致，方便看 JSON
    return {k: out[k] for k in ("from", "to", "faces")} | {k: v for k, v in out.items() if k not in ("from", "to", "faces")}


def split_cells(elements, cells):
    """把整套坐标系里写的元素按格子裁开：跨格的盒子切成几段、uv 按比例裁，每段平移到自己格子的 0–16 坐标。
    返回 {格号: [元素]}（每个格号都有，可能是空表）。带旋转的元素不能跨格；落在格子外面的报 ValueError。"""
    origins = [cell_origin(c) for c in cells]
    cellset = set(map(tuple, cells))
    out = {i: [] for i in range(len(cells))}
    for e in elements:
        a, b = e["from"], e["to"]
        pieces = []
        for i, (o, c) in enumerate(zip(origins, cells)):
            lo, hi, ok = [], [], True
            for k in range(3):
                l, h = max(a[k], o[k]), min(b[k], o[k] + 16)
                if a[k] == b[k]:                       # 零厚度（贴纸）：落在接缝上时只给一格
                    v = a[k]
                    if not (o[k] <= v <= o[k] + 16):
                        ok = False
                    elif v == o[k] + 16:
                        step = [0, 0, 0]
                        step[k] = 1 if k else -1       # 沿 x 往上是 −16（右手边的格子），y、z 往上是 +1 格
                        nb = tuple(c[j] + step[j] for j in range(3))
                        ok = nb not in cellset
                    l = h = v
                elif h <= l:
                    ok = False
                lo.append(l)
                hi.append(h)
            if ok:
                pieces.append((i, lo, hi))
        whole = 1.0
        for k in range(3):
            if b[k] > a[k]:
                whole *= b[k] - a[k]
        got = 0.0
        for _, lo, hi in pieces:
            m = 1.0
            for k in range(3):
                if b[k] > a[k]:
                    m *= hi[k] - lo[k]
            got += m
        if not pieces or abs(got - whole) > 1e-6:
            raise ValueError(f"element {e.get('name', '')} {a}–{b} is not inside the set {cells}")
        if len(pieces) > 1 and e.get("rotation"):
            raise ValueError(f"rotated element {e.get('name', '')} {a}–{b} crosses a cell seam")
        for i, lo, hi in pieces:
            p = e if len(pieces) == 1 else _piece(e, lo, hi)
            o = origins[i]
            out[i].append(_translate(p, (-o[0], -o[1], -o[2])))
    return out


def _check_range(name, elements):
    """游戏只认 −16…32 的模型坐标。"""
    for e in elements:
        pts = list(e["from"]) + list(e["to"]) + list(e.get("rotation", {}).get("origin", []))
        if any(v < -16 or v > 32 for v in pts):
            raise ValueError(f"{name}: element {e.get('name', '')} {e['from']}–{e['to']} is outside -16..32")


def write_empty_cell():
    """models/block/empty_cell.json：没有几何的模型，老格子（迁移前的格号）指向它；粒子借用原版铁块。"""
    path = os.path.join(ASSETS, "models", "block", EMPTY_CELL + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump({"textures": {"particle": "minecraft:block/iron_block"}, "elements": []}, fh, separators=(",", ":"))


def write_multiblock(block_id, cells, elements, textures, parts=(), state_cells=None):
    """多方块：每格写 block/<id>_cell<i>（格内坐标），再写 multipart blockstate——
    每个 facing × cell 一条基础模型；parts 是 [(when 条件, 模型名)]，用于亮 / 灭的灯之类的叠加部件：
    条件里不写 cell 时默认挂在主格（cell 0），模型名相对本模组的 models/（例如 "part/desk_lamp_play_on"），
    部件模型本身是格内坐标（write_part 的 pivot 用 cell_origin(该格)）。
    state_cells：方块状态 cell 属性的取值个数（默认等于格子数）；多出来的格号是改版前的老格子，每个朝向都指向 empty_cell 空模型。"""
    split = split_cells(elements, cells)
    state_cells = max(state_cells or len(cells), len(cells))
    if state_cells > len(cells):
        write_empty_cell()
    textures = {k: v if isinstance(v, str) else write_texture(v) for k, v in textures.items()}   # 各格共用，只写一次
    models = {}
    for i in range(len(cells)):
        models[i] = write_model(f"block/{block_id}_cell{i}", split[i], textures, {"parent": "minecraft:block/block"})
    mp = []
    for f in FACINGS:
        y = FACING_Y[f]
        for i in range(len(cells)):
            apply = {"model": f"{MOD}:block/{block_id}_cell{i}"} | ({"y": y} if y else {})
            mp.append({"when": {"facing": f, "cell": str(i)}, "apply": apply})
        for i in range(len(cells), state_cells):
            mp.append({"when": {"facing": f, "cell": str(i)}, "apply": {"model": f"{MOD}:block/{EMPTY_CELL}"}})
        for when, model in parts:
            cond = {"facing": f, "cell": "0"} | {k: str(v).lower() if isinstance(v, bool) else str(v) for k, v in when.items()}
            ref = model if ":" in model else f"{MOD}:{model}"
            mp.append({"when": cond, "apply": {"model": ref} | ({"y": y} if y else {})})
    path = os.path.join(ASSETS, "blockstates", block_id + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump({"multipart": mp}, fh, indent=1)
    return models


def write_part(name, elements, textures, pivot=(0, 0, 0)):
    """部件模型 models/part/<name>.json：坐标以 pivot 为原点（BER 只做平移 + 旋转）。
    multipart 叠加的静态部件（灯）用 pivot = cell_origin(它所在的格子)，写出来就是格内坐标。"""
    els = [_translate(e, (-pivot[0], -pivot[1], -pivot[2])) for e in elements]
    _check_range(f"part/{name}", els)
    return write_model(f"part/{name}", els, textures)
