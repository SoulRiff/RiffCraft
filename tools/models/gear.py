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
    if not os.path.exists(path):
        with open(path, "wb") as f:
            f.write(data)
        n_img, s_img = PBR.maps(img, cv)
        n_img.save(os.path.join(TEX_DIR, h + "_n.png"))
        s_img.save(os.path.join(TEX_DIR, h + "_s.png"))
    return f"{MOD}:item/gear/gen/{h}"


def write_model(rel, elements, textures, extra=None):
    """rel：相对 models/ 的路径（不带 .json）；textures：{key: Image}。"""
    refs = {k: write_texture(v) for k, v in textures.items()}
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

