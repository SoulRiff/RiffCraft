"""
质感细节（用户选定方案 A）：外形与配色分块不变（每格 1 个"可见像素"），
但每格内部再细分 4×4，按材质画很淡的表面细节，并同步细化 LabPBR 的高度/材质：
  木头：顺着琴长方向的木纹条；亮光漆：大范围的光泽过渡；哑光：极轻的颗粒；
  金属：横向拉丝；塑料：几乎平；玳瑁：斑块；布：织纹。
细节必须淡（明暗变化几个百分点），否则会变回"像素画"。
"""
import hashlib
import math

from PIL import Image

from . import pbr as PBR

F = 4   # 每格细分倍数：32×32 → 128×128

_cache = {}


def _h(x, y, s=0):
    """确定性的 0..1 噪声。"""
    n = (x * 374761393 + y * 668265263 + s * 2147483647) & 0xFFFFFFFF
    n = (n ^ (n >> 13)) * 1274126177 & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFF) / 65535.0


def _smooth(x, y, scale, s=0):
    """低频平滑噪声（双线性插值的格点噪声）。"""
    gx, gy = x / scale, y / scale
    x0, y0 = int(math.floor(gx)), int(math.floor(gy))
    fx, fy = gx - x0, gy - y0
    a, b = _h(x0, y0, s), _h(x0 + 1, y0, s)
    c, d = _h(x0, y0 + 1, s), _h(x0 + 1, y0 + 1, s)
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy


def _detail(mat, X, Y):
    """返回 (明暗倍数, 高度增量)。X、Y 是细分后的贴图像素坐标；木纹顺着 V（琴长方向）。"""
    if mat in ("wood", "gloss_wood"):
        wave = math.sin(X * 0.9 + 3.0 * math.sin(Y * 0.045) + 6.0 * _smooth(X, Y, 23, 7))
        streak = 0.045 * wave + 0.02 * (_h(X, Y // 6, 3) - 0.5)
        return 1 + streak, int(streak * 260) if mat == "wood" else int(streak * 60)
    if mat == "gloss":
        sheen = 0.035 * math.sin((X + Y) * 0.035) + 0.008 * (_h(X, Y, 5) - 0.5)
        return 1 + sheen, 0
    if mat == "matte":
        return 1 + 0.022 * (_h(X, Y, 9) - 0.5), int((_h(X, Y, 9) - 0.5) * 10)
    if mat in ("chrome", "gold", "black_metal"):
        brush = 0.06 * (_h(0, Y, 11) - 0.5) + 0.025 * (_h(X // 3, Y, 12) - 0.5)
        return 1 + brush, int(brush * 120)
    if mat == "tortoise":
        blob = _smooth(X, Y, 5, 13)
        return (0.78 if blob > 0.62 else 1.0) + 0.04 * (_h(X, Y, 14) - 0.5), 0
    if mat == "tolex":
        peb = _smooth(X, Y, 2, 21) - 0.5
        return 1 + 0.12 * peb, int(peb * 50)
    if mat == "rubber":
        return 1 + 0.03 * (_h(X, Y, 23) - 0.5), int((_h(X, Y, 23) - 0.5) * 12)
    if mat == "cloth":
        weave = 0.05 if (X + Y) % 2 else -0.05
        return 1 + weave, int(weave * 120)
    return 1 + 0.012 * (_h(X, Y, 17) - 0.5), 0     # 塑料等


def _blur(vals, w, h, passes=2):
    for _ in range(passes):
        out = vals[:]
        for y in range(h):
            for x in range(w):
                acc, n = 0, 0
                for dy in (-1, 0, 1):
                    yy = y + dy
                    if 0 <= yy < h:
                        for dx in (-1, 0, 1):
                            xx = x + dx
                            if 0 <= xx < w:
                                acc += vals[yy * w + xx]
                                n += 1
                out[y * w + x] = acc // n
        vals = out
    return vals


def refine(img):
    """把一张带 info["pbr"] 的贴图细分 F 倍并加材质细节；同输入只算一次。"""
    cv = img.info.get("pbr")
    if cv is None:
        cv = PBR.flat_canvas(img, "plastic")
    key = hashlib.sha1(img.tobytes() + ("|".join(cv.mat) + ",".join(map(str, cv.height))).encode()).hexdigest()
    if key in _cache:
        big, bcv = _cache[key]
        out = big.copy()
        out.info["pbr"] = _copy_canvas(bcv)    # 之后还会在上面盖字/镶嵌，不能改到缓存里那份
        return out
    w, h = img.size
    W, H = w * F, h * F
    src = img.convert("RGBA").load()
    big = Image.new("RGBA", (W, H))
    px = big.load()
    bcv = PBR.PbrCanvas((W, H))
    base_h = []
    for Y in range(H):
        for X in range(W):
            base_h.append(cv.height[(Y // F) * w + X // F])
    soft = _blur(base_h, W, H)      # 格子交界处的倒角变成几像素宽的圆滑过渡
    for Y in range(H):
        for X in range(W):
            r, g, b, a = src[X // F, Y // F]
            mat = cv.mat[(Y // F) * w + X // F]
            if a == 0:
                px[X, Y] = (0, 0, 0, 0)
                bcv.set(X, Y, mat, soft[Y * W + X])
                continue
            k, dh = _detail(mat, X, Y)
            px[X, Y] = (min(255, int(r * k)), min(255, int(g * k)), min(255, int(b * k)), a)
            bcv.set(X, Y, mat, max(0, min(255, soft[Y * W + X] + dh)))
    bcv.strength = 4.0
    _cache[key] = (big, bcv)
    out = big.copy()
    out.info["pbr"] = _copy_canvas(bcv)
    return out


def _copy_canvas(cv):
    c = PBR.PbrCanvas((cv.w, cv.h))
    c.mat, c.height = cv.mat[:], cv.height[:]
    if hasattr(cv, "strength"):
        c.strength = cv.strength
    return c
