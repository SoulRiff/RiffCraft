#!/usr/bin/env python3
"""
带光照的近似预览（LIT APPROXIMATION）：读 _n / _s，按 LabPBR 1.3 解码法线、光滑度、F0/金属、遮蔽、自发光，
用一盏主光 + 阴影 + 简单天空反射着色。只用来判断材质感，不等于任何一款真实光影包。
plain（原来的 preview.render）仍是"不开光影"的依据。
用法：python3 tools/preview_lit.py <模型 ref> <输出.png> [--size 640] [--dark]
"""
import math
import os
import sys

from PIL import Image, ImageChops, ImageDraw, ImageMath

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import preview as P  # noqa: E402

LABEL = "LIT APPROXIMATION (not a real shader)"
KEY = (-0.55, 0.75, 0.62)          # 相对相机：左上前方来光（右、上、朝相机）
KEY_RGB = (3.1, 2.85, 2.45)


def _tex(ref, suf, like, fill):
    try:
        return P.load_tex(ref + suf)
    except FileNotFoundError:
        return Image.new("RGBA", like.size, fill)


def faces(model, transform):
    """[(四角, 颜色, 法线, 材质, T, B)]：T、B 是贴图 u、v 增大的世界方向（含镜像与面旋转）。"""
    out = []
    tex = model.get("textures", {})
    for e in model.get("elements", []):
        for d, f in e["faces"].items():
            ref = P.resolve(tex, f["texture"])
            if not ref:
                continue
            col = P.load_tex(ref)
            trio = (col, _tex(ref, "_n", col, (128, 128, 255, 255)), _tex(ref, "_s", col, (0, 10, 0, 255)))
            W, H = col.size
            uv = f.get("uv", [0, 0, 16, 16])
            u0, v0, u1, v1 = [round(c * (H if i % 2 else W) / 16, 3) for i, c in enumerate(uv)]
            l, r = sorted((u0, u1))
            t, b = sorted((v0, v1))
            box = (int(l), int(t), max(int(l) + 1, int(math.ceil(r))), max(int(t) + 1, int(math.ceil(b))))
            crops = []
            for im in trio:
                c = im.crop(box)
                if u1 < u0:
                    c = c.transpose(Image.FLIP_LEFT_RIGHT)
                if v1 < v0:
                    c = c.transpose(Image.FLIP_TOP_BOTTOM)
                if f.get("rotation"):
                    c = c.rotate(-f["rotation"], expand=True)
                crops.append(c)
            pts = [tuple(float(v) for v in transform(P.rot_point(c, e.get("rotation")))) for c in P.face_corners(d, e["from"], e["to"])]
            k = f.get("rotation", 0) // 90
            # 第 i 个角拿到未旋转时第 i−k 个角的 uv
            c0, c1, c3 = pts[k % 4], pts[(k + 1) % 4], pts[(k + 3) % 4]
            T, B = P._sub(c1, c0), P._sub(c3, c0)
            if P._norm(T) < 1e-9 or P._norm(B) < 1e-9:
                continue
            T, B = P._unit(T), P._unit(B)
            if u1 < u0:
                T = tuple(-v for v in T)
            if v1 < v0:
                B = tuple(-v for v in B)
            out.append((pts, crops, T, B))
    return out


def _raster(fs, right, up, fwd, S, scale, ox, oy, want):
    """正交投影 + 深度缓冲。want = 每个面要贴的图数（0 = 只要深度）。"""
    z = Image.new("F", (S, S), 1e9)
    ids = Image.new("I", (S, S), 0)
    bufs = [Image.new("RGBA", (S, S), (0, 0, 0, 0)) for _ in range(want)]
    GX, GY = P._grids(S)
    for n, (pts, crops, _, _) in enumerate(fs, 1):
        nrm = P._cross(P._sub(pts[3], pts[0]), P._sub(pts[1], pts[0]))
        if P._norm(nrm) < 1e-9 or P._dot(nrm, fwd) >= -1e-6:
            continue
        dst = [(P._dot(p, right) * scale + ox, -P._dot(p, up) * scale + oy) for p in pts]
        x0, x1 = max(0, int(min(p[0] for p in dst))), min(S, int(max(p[0] for p in dst)) + 2)
        y0, y1 = max(0, int(min(p[1] for p in dst))), min(S, int(max(p[1] for p in dst)) + 2)
        if x1 <= x0 or y1 <= y0:
            continue
        w, h = crops[0].size
        local = [(x - x0, y - y0) for x, y in dst]
        co = P.homography(local, [(0, 0), (w, 0), (w, h), (0, h)])
        plane = P._solve([[dst[i][0], dst[i][1], 1] for i in range(3)], [P._dot(p, fwd) for p in pts[:3]])
        if co is None or plane is None:
            continue
        bb, sz = (x0, y0, x1, y1), (x1 - x0, y1 - y0)
        warped = [c.transform(sz, Image.PERSPECTIVE, tuple(co), Image.NEAREST) for c in crops[:max(1, want)]]
        mask = Image.new("L", sz, 0)
        ImageDraw.Draw(mask).polygon(local, fill=255)
        opaque = warped[0].getchannel("A").point(lambda v: 255 if v > 127 else 0)
        pa, pb, pc = plane
        zz = ImageMath.lambda_eval(lambda m: m["x"] * pa + m["y"] * pb + pc, x=GX.crop(bb), y=GY.crop(bb))
        near = ImageMath.lambda_eval(lambda m: m["z"] < m["b"], z=zz, b=z.crop(bb)).convert("L").point(lambda v: 255 if v else 0)
        sel = ImageChops.multiply(ImageChops.multiply(mask, opaque), near)
        z.paste(zz, (x0, y0), sel)
        ids.paste(n, bb, sel)
        for b, wimg in zip(bufs, warped):
            wimg = wimg.copy()
            b.paste(wimg, (x0, y0), sel)
    return z, ids, bufs


def _env(ry, rx, rough):
    """天空反射：天顶蓝、地平线亮、地面暗；粗糙度越高越趋向平均。"""
    if ry > 0:
        t = min(1.0, ry * 1.5)
        c = (1.05 - 0.72 * t, 1.02 - 0.55 * t, 0.98 - 0.2 * t)
    else:
        t = min(1.0, -ry * 5)
        c = (1.05 - 0.87 * t, 1.02 - 0.86 * t, 0.98 - 0.84 * t)
    avg = (0.46, 0.48, 0.55)
    k = min(1.0, rough * 1.3)
    side = 1.0 + 0.25 * rx * (1 - k)
    return tuple((c[i] * (1 - k) + avg[i] * k) * side * 0.72 for i in range(3))


_LIN = [(v / 255) ** 2.2 for v in range(256)]
_SQ = [v / 127.5 - 1 for v in range(256)]


def render(fs, cam_dir, size=640, margin=0.06, ss=2, dark=False, px_per_unit=None, frame=None):
    """frame = (左, 下, 右, 上)：按视平面上的模型坐标取景，一像素正好一个贴图像素（配 px_per_unit、ss=1 出界面底图）。"""
    c = P._unit(cam_dir)
    fwd = tuple(-v for v in c)
    right = P._unit(P._cross(fwd, (0, 0, 1) if abs(c[1]) > 0.999 else (0, 1, 0)))      # 正俯视：画面上方 = 模型背面（+z）
    up = P._cross(right, fwd)
    allp = [p for f in fs for p in f[0]]
    xs, ys = [P._dot(p, right) for p in allp], [-P._dot(p, up) for p in allp]
    span = max(max(xs) - min(xs), max(ys) - min(ys)) or 1
    if frame:
        size = int(round(max(frame[2] - frame[0], frame[3] - frame[1]) * px_per_unit))
    elif px_per_unit:
        size = int(math.ceil(span * px_per_unit / (1 - 2 * margin)))
    S = size * ss
    scale = S * (1 - 2 * margin) / span
    ox, oy = S / 2 - (max(xs) + min(xs)) / 2 * scale, S / 2 - (max(ys) + min(ys)) / 2 * scale
    if frame:
        scale = px_per_unit * ss
        ox, oy = -frame[0] * scale, frame[3] * scale
    z, ids, (cb, nb, sb) = _raster(fs, right, up, fwd, S, scale, ox, oy, 3)
    # 主光与它的阴影深度图
    L = P._unit(tuple(KEY[0] * right[i] + KEY[1] * up[i] + KEY[2] * c[i] for i in range(3)))
    lf = tuple(-v for v in L)
    lr = P._unit(P._cross(lf, (0.01, 1, 0.02)))
    lu = P._cross(lr, lf)
    lx, ly = [P._dot(p, lr) for p in allp], [-P._dot(p, lu) for p in allp]
    lspan = max(max(lx) - min(lx), max(ly) - min(ly)) or 1
    LS = min(2048, S)
    lsc = LS * 0.98 / lspan
    lox, loy = LS / 2 - (max(lx) + min(lx)) / 2 * lsc, LS / 2 - (max(ly) + min(ly)) / 2 * lsc
    lz, _, _ = _raster(fs, lr, lu, lf, LS, lsc, lox, loy, 0)
    lzp = lz.load()
    H = P._unit(tuple(L[i] + c[i] for i in range(3)))
    VH = max(0.0, P._dot(c, H))
    basis = [None] + [(f[2], f[3]) for f in fs]
    norms = [None]
    for pts, _, _, _ in fs:
        nrm = P._cross(P._sub(pts[3], pts[0]), P._sub(pts[1], pts[0]))
        norms.append(P._unit(nrm) if P._norm(nrm) > 1e-9 else (0, 0, 1))
    out = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    op, zp, ip, cp, np_, sp = out.load(), z.load(), ids.load(), cb.load(), nb.load(), sb.load()
    kl = 0.1 if dark else 1.0
    bias = 0.05
    fres = (1 - VH) ** 5
    for y in range(S):
        for x in range(S):
            n = ip[x, y]
            if not n:
                continue
            r, g, b, _ = cp[x, y]
            nr, ng, ao, _ = np_[x, y]
            sm, f0, _, em = sp[x, y]
            T, B = basis[n]
            N0 = norms[n]
            a, d = _SQ[nr], _SQ[ng]
            if abs(a) < 0.006:
                a = 0
            if abs(d) < 0.006:
                d = 0
            q = math.sqrt(max(0.0, 1 - a * a - d * d))
            N = (T[0] * a + B[0] * d + N0[0] * q, T[1] * a + B[1] * d + N0[1] * q, T[2] * a + B[2] * d + N0[2] * q)
            al = (_LIN[r], _LIN[g], _LIN[b])
            NL = max(0.0, P._dot(N, L))
            NV = max(0.05, P._dot(N, c))
            lit = 1.0
            if NL > 0 and P._dot(N0, L) > 0:
                wx, wy, wz = (x - ox) / scale, -(y - oy) / scale, zp[x, y]
                W = tuple(right[i] * wx + up[i] * wy + fwd[i] * wz + N0[i] * 0.04 for i in range(3))
                sx, sy, sd = P._dot(W, lr) * lsc + lox, -P._dot(W, lu) * lsc + loy, P._dot(W, lf)
                hit = 0
                for qx, qy in ((0, 0), (1, 0), (0, 1), (-1, 0), (0, -1)):
                    ix, iy = int(sx) + qx, int(sy) + qy
                    if 0 <= ix < LS and 0 <= iy < LS and lzp[ix, iy] < sd - bias:
                        hit += 1
                lit = 1 - hit / 5
            else:
                lit = 0.0
            rough = max(0.03, (1 - sm / 255) ** 2)
            metal = f0 >= 230
            F0 = al if metal else (f0 / 255,) * 3
            NH = max(0.0, P._dot(N, H))
            a2 = rough * rough
            D = a2 / (math.pi * ((NH * NH * (a2 - 1) + 1) ** 2))
            k = rough / 2
            Vis = 1 / (4 * (NL * (1 - k) + k) * (NV * (1 - k) + k))
            sun = NL * lit * kl
            spec = min(12.0, D * Vis) * sun
            hemi = (0.34 + 0.24 * N[1]) * kl * ao / 255
            R = tuple(2 * P._dot(N, c) * N[i] - c[i] for i in range(3))
            env = _env(R[1], P._dot(R, right), math.sqrt(rough))
            fr = (1 - NV) ** 5
            px = []
            for i in range(3):
                F = F0[i] + (1 - F0[i]) * fres
                Fe = F0[i] + (max(1 - rough, F0[i]) - F0[i]) * fr
                v = env[i] * Fe * kl * ao / 255 + spec * F * KEY_RGB[i] * 0.8
                if not metal:
                    v += al[i] * (sun * KEY_RGB[i] * 0.34 + hemi * (0.95, 1.0, 1.15)[i])
                if em < 255:
                    v += al[i] * em / 254 * 2.6
                v = v * (1 + v / 9) / (1 + v)
                px.append(int(max(0, min(1, v * 1.5)) ** (1 / 2.2) * 255))
            op[x, y] = (px[0], px[1], px[2], 255)
    if frame:
        out = out.crop((0, 0, int(round((frame[2] - frame[0]) * scale)), int(round((frame[3] - frame[1]) * scale))))
        return out if ss == 1 else out.resize((out.width // ss, out.height // ss), Image.LANCZOS)
    return out.resize((size, size), Image.LANCZOS)


def label(img, text):
    ImageDraw.Draw(img).text((8, img.height - 16), text, fill=(210, 214, 222, 255))
    return img


def main(argv):
    size = int(argv[argv.index("--size") + 1]) if "--size" in argv else 640
    m = P.load_model(argv[0])
    cam = (0.6, 0.35, 1.0) if "guitar" in argv[0] else (0.55, 0.6, -1.0)
    im = P.bg(render(faces(m, P.ident), cam, size, dark="--dark" in argv))
    label(im, LABEL).save(argv[1])


if __name__ == "__main__":
    main(sys.argv[1:])
