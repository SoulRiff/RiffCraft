#!/usr/bin/env python3
"""
简易模型预览渲染器：读取 Minecraft 方块/物品模型 JSON 和贴图，用正交投影渲染成 PNG。
不需要启动游戏就能快速检查模型外观。用法：python3 tools/preview.py <输出目录>
只用 PIL（本机没有 numpy）：深度缓冲是一张浮点图，每个面按屏幕上的深度平面用 ImageMath 比较。
"""
import json
import math
import os
import sys

from array import array

from PIL import Image, ImageChops, ImageDraw, ImageMath

ASSETS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "common", "src", "main", "resources", "assets")
SS = 2  # 超采样倍数


def load_model(ref):
    ns, path = ref.split(":") if ":" in ref else ("minecraft", ref)
    with open(os.path.join(ASSETS, ns, "models", path + ".json"), encoding="utf-8") as f:
        m = json.load(f)
    if "elements" not in m and "parent" in m and not m["parent"].startswith("minecraft:"):
        parent = load_model(m["parent"])
        parent.setdefault("textures", {}).update(m.get("textures", {}))
        return parent
    return m


_tex_cache = {}


def load_tex(ref):
    if ref not in _tex_cache:
        ns, path = ref.split(":")
        _tex_cache[ref] = Image.open(os.path.join(ASSETS, ns, "textures", path + ".png")).convert("RGBA")
    return _tex_cache[ref]


def resolve(textures, key):
    v = textures.get(key.lstrip("#"))
    while v and v.startswith("#"):
        v = textures.get(v[1:])
    return v


def _sub(a, b):
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def _dot(a, b):
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def _cross(a, b):
    return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])


def _norm(a):
    return math.sqrt(_dot(a, a))


def _unit(a):
    n = _norm(a)
    return (a[0] / n, a[1] / n, a[2] / n)


def rot_point(p, rot):
    p = tuple(float(v) for v in p)
    if not rot:
        return p
    o = rot["origin"]
    a = math.radians(rot["angle"])
    x, y, z = _sub(p, o)
    c, s = math.cos(a), math.sin(a)
    if rot["axis"] == "x":
        q = (x, y * c - z * s, y * s + z * c)
    elif rot["axis"] == "y":
        q = (x * c + z * s, y, -x * s + z * c)
    else:
        q = (x * c - y * s, x * s + y * c, z)
    return (q[0] + o[0], q[1] + o[1], q[2] + o[2])


def face_corners(d, a, b):
    """面的四个角，顺序对应贴图 (u0,v0)、(u1,v0)、(u1,v1)、(u0,v1)（面旋转为 0 时；与游戏的 FaceInfo 一致）。"""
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


def _solve(A, B):
    """高斯消元（列主元），奇异时返回 None。"""
    n = len(B)
    M = [list(map(float, A[i])) + [float(B[i])] for i in range(n)]
    for c in range(n):
        p = max(range(c, n), key=lambda r: abs(M[r][c]))
        if abs(M[p][c]) < 1e-12:
            return None
        M[c], M[p] = M[p], M[c]
        for r in range(n):
            if r != c:
                k = M[r][c] / M[c][c]
                if k:
                    M[r] = [x - k * y for x, y in zip(M[r], M[c])]
    return [M[i][n] / M[i][i] for i in range(n)]


def homography(dst, src):
    A, B = [], []
    for (x, y), (u, v) in zip(dst, src):
        A.append([x, y, 1, 0, 0, 0, -u * x, -u * y]); B.append(u)
        A.append([0, 0, 0, x, y, 1, -v * x, -v * y]); B.append(v)
    return _solve(A, B)


DARK = 0.15     # 暗处图：不发光的面乘这个亮度，发光元素（neoforge_data）不变


def _scaled(crop, k):
    rgb = crop.convert("RGB").point(lambda v: int(v * k))
    rgb.putalpha(crop.getchannel("A"))
    return rgb


def collect_faces(model, transform, dark=False):
    """返回 [(3D 四角, 贴图 Image)]，transform 把模型坐标变换到场景坐标。
    dark=True：模拟暗处——不发光的面亮度 ×DARK，发光元素（带 neoforge_data 的，游戏里满亮度）保持原样。"""
    out = []
    tex = model.get("textures", {})
    for e in model.get("elements", []):
        a, b = e["from"], e["to"]
        glow = bool(e.get("neoforge_data"))
        for d, f in e["faces"].items():
            ref = resolve(tex, f["texture"])
            if not ref:
                continue
            img = load_tex(ref)
            uv = f.get("uv", [0, 0, 16, 16])
            W, H = img.size
            u0, v0, u1, v1 = [round(c * (W if i % 2 == 0 else H) / 16, 3) for i, c in enumerate(uv)]      # 去掉小数舍入误差，免得多裁一行透明像素
            l, r = sorted((u0, u1)); t, btm = sorted((v0, v1))
            crop = img.crop((int(l), int(t), max(int(l) + 1, int(math.ceil(r))), max(int(t) + 1, int(math.ceil(btm)))))
            if u1 < u0: crop = crop.transpose(Image.FLIP_LEFT_RIGHT)
            if v1 < v0: crop = crop.transpose(Image.FLIP_TOP_BOTTOM)
            if f.get("rotation"):
                crop = crop.rotate(-f["rotation"], expand=True)
            shade = {"up": 1.0, "north": 0.8, "south": 0.8, "east": 0.62, "west": 0.62, "down": 0.5}[d]
            if shade < 1:
                crop = _scaled(crop, shade)
            if dark and not glow:
                crop = _scaled(crop, DARK)
            pts = [tuple(float(v) for v in transform(rot_point(c, e.get("rotation")))) for c in face_corners(d, a, b)]
            out.append((pts, crop))
    return out


_grid_cache = {}


def _grids(S):
    """S×S 的浮点坐标图（x、y），给深度平面求值用。"""
    if S not in _grid_cache:
        row = Image.frombytes("F", (S, 1), array("f", range(S)).tobytes()).resize((S, S), Image.NEAREST)
        _grid_cache[S] = (row, row.transpose(Image.TRANSPOSE))
    return _grid_cache[S]


def render(faces, cam_dir, size=512, margin=0.08, px_per_unit=None):
    """正交投影出图。默认把场景缩放到 size 见方；给了 px_per_unit（每模型单位多少像素）时按固定比例出图，
    图的边长按场景跨度算（用来模拟"多远看"）。"""
    c = _unit(cam_dir)
    f = (-c[0], -c[1], -c[2])
    r = _unit(_cross(f, (0, 1, 0)))
    u = _cross(r, f)
    proj = []
    for pts, img in faces:
        P = pts
        n = _cross(_sub(P[3], P[0]), _sub(P[1], P[0]))
        if _norm(n) < 1e-9:
            # 零厚度面（贴纸）：用相邻两边求法线
            n = _cross(_sub(P[2], P[1]), _sub(P[1], P[0]))
        if _norm(n) < 1e-9 or _dot(n, c) <= 1e-6:
            continue
        xy = [(_dot(p, r), -_dot(p, u)) for p in P]
        proj.append((xy, img, [_dot(p, f) for p in P]))
    if not proj:
        return Image.new("RGBA", (size, size))
    xs = [x for xy, _, _ in proj for x, _ in xy]
    ys = [y for xy, _, _ in proj for _, y in xy]
    span = max(max(xs) - min(xs), max(ys) - min(ys)) or 1.0
    if px_per_unit:
        size = max(1, int(math.ceil(span * px_per_unit / (1 - 2 * margin))))
    S = size * SS
    scale = S * (1 - 2 * margin) / span
    ox = S / 2 - (max(xs) + min(xs)) / 2 * scale
    oy = S / 2 - (max(ys) + min(ys)) / 2 * scale
    color = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    zbuf = Image.new("F", (S, S), 1e9)
    GX, GY = _grids(S)
    for xy, img, pts3 in proj:
        dst = [(x * scale + ox, y * scale + oy) for x, y in xy]
        xs_ = [p[0] for p in dst]; ys_ = [p[1] for p in dst]
        x0, x1 = max(0, int(min(xs_))), min(S, int(max(xs_)) + 2)
        y0, y1 = max(0, int(min(ys_))), min(S, int(max(ys_)) + 2)
        if x1 <= x0 or y1 <= y0:
            continue
        w, h = img.size
        local = [(x - x0, y - y0) for x, y in dst]
        coeffs = homography(local, [(0, 0), (w, 0), (w, h), (0, h)])
        if coeffs is None:
            continue
        box = (x0, y0, x1, y1)
        bw, bh = x1 - x0, y1 - y0
        warped = img.transform((bw, bh), Image.PERSPECTIVE, tuple(coeffs), Image.NEAREST)
        mask = Image.new("L", (bw, bh), 0)
        ImageDraw.Draw(mask).polygon(local, fill=255)
        opaque = warped.getchannel("A").point(lambda v: 255 if v > 127 else 0)
        # 正交投影下深度在屏幕上是线性的：用三个角拟合平面
        plane = _solve([[dst[i][0], dst[i][1], 1] for i in range(3)], pts3[:3]) or [0.0, 0.0, sum(pts3) / 4]
        pa, pb, pc = plane
        z = ImageMath.lambda_eval(lambda m: m["x"] * pa + m["y"] * pb + (pc - 1e-4), x=GX.crop(box), y=GY.crop(box))
        nearer = ImageMath.lambda_eval(lambda m: m["z"] < m["b"], z=z, b=zbuf.crop(box))
        nearer = nearer.convert("L").point(lambda v: 255 if v else 0)
        sel = ImageChops.multiply(ImageChops.multiply(mask, opaque), nearer)
        color.paste(warped, (x0, y0), sel)
        zbuf.paste(z, (x0, y0), sel)
    return color.resize((size, size), Image.LANCZOS)


def ident(p):
    return p


def translate_scale(dx, dy, dz, s=1.0, center=(8, 8, 8)):
    cx, cy, cz = center

    def t(p):
        return ((p[0] - cx) * s + cx + dx, (p[1] - cy) * s + cy + dy, (p[2] - cz) * s + cz + dz)
    return t


def bg(img, color=(52, 56, 64)):
    out = Image.new("RGBA", img.size, color + (255,))
    out.alpha_composite(img)
    return out


def main(outdir):
    os.makedirs(outdir, exist_ok=True)
    front_left = (0.55, 0.45, -1.0)   # 从前方偏左、略高处看（正面朝北）
    top_front = (0.3, 1.2, -1.0)

    head = load_model("riffcraft:block/amp_head_brit")
    cab = load_model("riffcraft:block/cabinet_brit_412")
    board = load_model("riffcraft:block/pedalboard_small")

    bg(render(collect_faces(head, ident), front_left)).save(os.path.join(outdir, "amp_head.png"))
    bg(render(collect_faces(cab, ident), front_left)).save(os.path.join(outdir, "cabinet_412.png"))

    stack = collect_faces(cab, ident) + collect_faces(cab, translate_scale(0, 16, 0)) + \
        collect_faces(head, translate_scale(0, 32, 0))
    bg(render(stack, front_left, size=640)).save(os.path.join(outdir, "full_stack.png"))

    pedal_ids = ["pedal_verdant_od", "pedal_ember_ds", "pedal_echolane_dl", "pedal_halo_rv"]
    tiles = []
    for pid in pedal_ids:
        m = load_model(f"riffcraft:item/{pid}_on")
        tiles.append(bg(render(collect_faces(m, ident), top_front, size=320)))
    sheet = Image.new("RGBA", (320 * len(tiles), 320))
    for i, t in enumerate(tiles):
        sheet.paste(t, (i * 320, 0))
    sheet.save(os.path.join(outdir, "pedals.png"))

    # 效果器板 + 3 个效果器（与 PedalboardRenderer 中的布局一致）
    scene = collect_faces(board, ident)
    slots = [(0.80, 0.5), (0.50, 0.5), (0.20, 0.5)]
    for (sx, sz), pid in zip(slots, pedal_ids[:3]):
        m = load_model(f"riffcraft:item/{pid}_on")
        # 物品模型中心 (8,8,8) → 槽位中心；模型底部 y=0 → 板面 2.5
        scene += collect_faces(m, translate_scale(sx * 16 - 8, 2.5, sz * 16 - 8, 0.5, center=(8, 0, 8)))
    bg(render(scene, top_front, size=640)).save(os.path.join(outdir, "pedalboard.png"))

    guitar = load_model("riffcraft:item/guitar_st")
    bg(render(collect_faces(guitar, ident), (0.25, 0.15, 1.0), size=512)).save(os.path.join(outdir, "guitar.png"))
    print("previews written to", outdir)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "preview")
