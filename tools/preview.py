#!/usr/bin/env python3
"""
简易模型预览渲染器：读取 Minecraft 方块/物品模型 JSON 和贴图，用正交投影渲染成 PNG。
不需要启动游戏就能快速检查模型外观。用法：python3 tools/preview.py <输出目录>
"""
import json
import math
import os
import sys

import numpy as np
from PIL import Image, ImageDraw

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


def rot_point(p, rot):
    if not rot:
        return p
    o = np.array(rot["origin"], float)
    a = math.radians(rot["angle"])
    q = p - o
    c, s = math.cos(a), math.sin(a)
    x, y, z = q
    if rot["axis"] == "x":
        q = np.array([x, y * c - z * s, y * s + z * c])
    elif rot["axis"] == "y":
        q = np.array([x * c + z * s, y, -x * s + z * c])
    else:
        q = np.array([x * c - y * s, x * s + y * c, z])
    return q + o


def face_corners(d, a, b):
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


def homography(dst, src):
    A, B = [], []
    for (x, y), (u, v) in zip(dst, src):
        A.append([x, y, 1, 0, 0, 0, -u * x, -u * y]); B.append(u)
        A.append([0, 0, 0, x, y, 1, -v * x, -v * y]); B.append(v)
    try:
        return np.linalg.solve(np.array(A, float), np.array(B, float))
    except np.linalg.LinAlgError:
        return None


def collect_faces(model, transform):
    """返回 [(3D 四角, 贴图 Image)]，transform 把模型坐标变换到场景坐标。"""
    out = []
    tex = model.get("textures", {})
    for e in model.get("elements", []):
        a, b = e["from"], e["to"]
        for d, f in e["faces"].items():
            ref = resolve(tex, f["texture"])
            if not ref:
                continue
            img = load_tex(ref)
            uv = f.get("uv", [0, 0, 16, 16])
            W, H = img.size
            u0, v0, u1, v1 = [c * W / 16 if i % 2 == 0 else c * H / 16 for i, c in enumerate(uv)]
            l, r = sorted((u0, u1)); t, btm = sorted((v0, v1))
            crop = img.crop((int(l), int(t), max(int(l) + 1, int(math.ceil(r))), max(int(t) + 1, int(math.ceil(btm)))))
            if u1 < u0: crop = crop.transpose(Image.FLIP_LEFT_RIGHT)
            if v1 < v0: crop = crop.transpose(Image.FLIP_TOP_BOTTOM)
            if f.get("rotation"):
                crop = crop.rotate(-f["rotation"], expand=True)
            shade = {"up": 1.0, "north": 0.8, "south": 0.8, "east": 0.62, "west": 0.62, "down": 0.5}[d]
            if shade < 1:
                rgb = crop.convert("RGB").point(lambda v: int(v * shade))
                rgb.putalpha(crop.getchannel("A"))
                crop = rgb
            pts = [transform(rot_point(np.array(c, float), e.get("rotation"))) for c in face_corners(d, a, b)]
            out.append((pts, crop))
    return out


def render(faces, cam_dir, size=512, margin=0.08):
    c = np.array(cam_dir, float); c /= np.linalg.norm(c)
    f = -c
    r = np.cross(f, [0, 1, 0]); r /= np.linalg.norm(r)
    u = np.cross(r, f)
    proj = []
    for pts, img in faces:
        P = np.array(pts)
        n = np.cross(P[3] - P[0], P[1] - P[0])
        if np.linalg.norm(n) < 1e-9:
            # 零厚度面（贴纸）：用相邻两边求法线
            n = np.cross(P[2] - P[1], P[1] - P[0])
        if np.linalg.norm(n) < 1e-9 or np.dot(n, c) <= 1e-6:
            continue
        xy = [(float(np.dot(p, r)), float(-np.dot(p, u))) for p in P]
        depth = float(np.mean([np.dot(p, f) for p in P]))
        proj.append((depth, xy, img, [float(np.dot(p, f)) for p in P]))
    if not proj:
        return Image.new("RGBA", (size, size))
    xs = [x for _, xy, _, _ in proj for x, _ in xy]
    ys = [y for _, xy, _, _ in proj for _, y in xy]
    span = max(max(xs) - min(xs), max(ys) - min(ys))
    S = size * SS
    scale = S * (1 - 2 * margin) / span
    ox = S / 2 - (max(xs) + min(xs)) / 2 * scale
    oy = S / 2 - (max(ys) + min(ys)) / 2 * scale
    color = np.zeros((S, S, 4), np.uint8)
    zbuf = np.full((S, S), np.inf)
    gy, gx = np.mgrid[0:S, 0:S]
    for depth, xy, img, pts3 in proj:
        dst = [(x * scale + ox, y * scale + oy) for x, y in xy]
        w, h = img.size
        coeffs = homography(dst, [(0, 0), (w, 0), (w, h), (0, h)])
        if coeffs is None:
            continue
        xs_ = [p[0] for p in dst]; ys_ = [p[1] for p in dst]
        x0, x1 = max(0, int(min(xs_))), min(S, int(max(xs_)) + 2)
        y0, y1 = max(0, int(min(ys_))), min(S, int(max(ys_)) + 2)
        if x1 <= x0 or y1 <= y0:
            continue
        warped = np.asarray(img.transform((S, S), Image.PERSPECTIVE, tuple(coeffs), Image.NEAREST))[y0:y1, x0:x1]
        mask_img = Image.new("L", (S, S), 0)
        ImageDraw.Draw(mask_img).polygon(dst, fill=255)
        mask = np.asarray(mask_img)[y0:y1, x0:x1] > 0
        # 正交投影下深度在屏幕上是线性的：用三个角拟合平面
        A = np.array([[dst[i][0], dst[i][1], 1] for i in range(3)])
        dv = np.array(pts3[:3])
        try:
            plane = np.linalg.solve(A, dv)
        except np.linalg.LinAlgError:
            plane = np.array([0, 0, depth])
        z = plane[0] * gx[y0:y1, x0:x1] + plane[1] * gy[y0:y1, x0:x1] + plane[2] - 1e-4
        sel = mask & (warped[..., 3] > 127) & (z < zbuf[y0:y1, x0:x1])
        region = color[y0:y1, x0:x1]
        region[sel] = warped[sel]
        zbuf[y0:y1, x0:x1][sel] = z[sel]
    canvas = Image.fromarray(color, "RGBA")
    return canvas.resize((size, size), Image.LANCZOS)


def ident(p):
    return p


def translate_scale(dx, dy, dz, s=1.0, center=(8, 8, 8)):
    cx, cy, cz = center

    def t(p):
        return np.array([(p[0] - cx) * s + cx + dx, (p[1] - cy) * s + cy + dy, (p[2] - cz) * s + cz + dz])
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
