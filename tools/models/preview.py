"""
纯 PIL 预览：正面图（各元素正面按深度叠放）+ 斜视图（斜二测：正面原样，侧面/顶面画成平行四边形），
用来在不进游戏的情况下检查外观与厚度。
"""
from PIL import Image, ImageDraw

K = 18   # 每模型单位像素


def _avg(img, uv):
    s = img.width / 16
    u0, v0, u1, v1 = uv
    crop = img.crop((int(u0 * s), int(v0 * s), max(int(u0 * s) + 1, int(u1 * s)), max(int(v0 * s) + 1, int(v1 * s))))
    px = [p for p in crop.getdata() if p[3] > 0]
    if not px:
        return None
    return tuple(sum(p[i] for p in px) // len(px) for i in range(3))


def _face_img(img, uv, w, h):
    s = img.width / 16
    u0, v0, u1, v1 = uv
    crop = img.crop((int(u0 * s), int(v0 * s), max(int(u0 * s) + 1, int(u1 * s)), max(int(v0 * s) + 1, int(v1 * s))))
    return crop.resize((max(1, w), max(1, h)), Image.NEAREST)


def render(model, textures, oblique=True, bg=(64, 82, 104)):
    els = sorted(model["elements"], key=lambda e: (e["to"][2], e["from"][2]))
    ys = [v for e in els for v in (e["from"][1], e["to"][1])]
    xs = [v for e in els for v in (e["from"][0], e["to"][0])]
    zmax = max(e["to"][2] for e in els)
    dz = 0.45 if oblique else 0.0   # 斜视：z 每单位向右上偏移
    W = int((max(xs) - min(xs) + 6) * K)
    H = int((max(ys) - min(ys) + 4) * K)
    img = Image.new("RGBA", (W, H), bg + (255,))
    d = ImageDraw.Draw(img)
    ox, oy = min(xs) - 1.5, max(ys) + 2

    def P(x, y, z):
        return ((x - ox + (z - 8) * dz) * K, (oy - y - (z - 8) * dz) * K)

    tex = {k: v for k, v in textures.items()}
    for e in els:
        (x0, y0, z0), (x1, y1, z1) = e["from"], e["to"]
        f = e["faces"]
        if oblique:
            for face, quad, shade in (("east", [(x1, y0, z0), (x1, y1, z0), (x1, y1, z1), (x1, y0, z1)], 0.7),
                                      ("up", [(x0, y1, z0), (x1, y1, z0), (x1, y1, z1), (x0, y1, z1)], 0.85)):
                if face in f:
                    t = tex.get(f[face]["texture"][1:])
                    c = _avg(t, f[face]["uv"]) if t else None
                    if c:
                        d.polygon([P(*q) for q in quad], fill=tuple(int(v * shade) for v in c) + (255,))
        if "south" in f:
            t = tex.get(f["south"]["texture"][1:])
            if t is None:
                continue
            a, b = P(x0, y1, z1), P(x1, y0, z1)
            ax, ay, bx, by = (int(round(v)) for v in (a[0], a[1], b[0], b[1]))
            w, h = bx - ax, by - ay
            if w > 0 and h > 0:
                face = _face_img(t, f["south"]["uv"], w, h)
                img.alpha_composite(face, (ax, ay))
    return img


def sheet(images, cols=6, pad=8, bg=(64, 82, 104)):
    w = max(i.width for i in images)
    h = max(i.height for i in images)
    rows = (len(images) + cols - 1) // cols
    out = Image.new("RGBA", (cols * (w + pad) + pad, rows * (h + pad) + pad), bg + (255,))
    for k, im in enumerate(images):
        out.alpha_composite(im, (pad + (k % cols) * (w + pad) + (w - im.width) // 2, pad + (k // cols) * (h + pad) + (h - im.height)))
    return out


def player(s=12):
    """同比例的玩家正面（8×32 皮肤像素），用来对照吉他和玩家的像素密度。"""
    im = Image.new("RGBA", (8, 32), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([0, 0, 7, 7], fill=(170, 125, 100, 255))
    d.rectangle([0, 0, 7, 2], fill=(60, 40, 25, 255))
    d.rectangle([1, 4, 2, 4], fill=(255, 255, 255, 255))
    d.rectangle([5, 4, 6, 4], fill=(255, 255, 255, 255))
    d.rectangle([0, 8, 7, 19], fill=(0, 170, 170, 255))
    d.rectangle([0, 20, 7, 31], fill=(60, 60, 160, 255))
    return im.resize((8 * s, 32 * s), Image.NEAREST)


def with_player(images, s=12, bg=(64, 82, 104)):
    """玩家 + 一排吉他（吉他按 K = s 像素/单位渲染，手持缩放 0.9 时与皮肤像素基本同尺度）。"""
    return sheet([player(s)] + list(images), cols=len(images) + 1, pad=24, bg=bg)
