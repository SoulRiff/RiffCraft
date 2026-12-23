"""
新一代贴图画布（试点）：一次画出颜色 + LabPBR 两张光影贴图，按"材质"而不是按"颜色"工作。

每种材质 = 一条 7 级色阶（亮部偏暖、暗部偏冷）+ 一组光影参数 + 一个有规律的表面纹样：
  皮面颗粒、面网编织、拉丝、木纹与木孔、滚花……纹样同时改变明暗、高度和光滑度，三张图对得上。
纹样都是确定性的、有方向或有周期的，不是随机噪点。

贴图编码（LabPBR 1.3，与 pbr.py 一致）：
  _n：R、G = 法线（绿色朝下为正，DirectX 式），B = 环境光遮蔽（255 = 无），A = 高度（255 = 表面）
  _s：R = 感知光滑度，G = F0（≥230 金属；231 金，255 = 用颜色当 F0），B = 孔隙度 0–64，A = 自发光（255 = 不发光）
"""
import hashlib
import io
import math
import os

from PIL import Image


# ------------------------------------------------------------------ 色阶
def _clamp(v):
    return max(0, min(255, int(round(v))))


def mix(a, b, t):
    return tuple(_clamp(a[i] + (b[i] - a[i]) * t) for i in range(3))


def ramp(base, contrast=1.0, warm=(255, 236, 196), cool=(26, 22, 48)):
    """以 base 为中间级的 7 级色阶（下标 0 最暗、3 = base、6 最亮）：往亮处掺暖白，往暗处掺冷紫。"""
    out = []
    for k in range(-3, 4):
        t = abs(k) * (0.13 if k > 0 else 0.17) * contrast
        out.append(mix(base, warm if k > 0 else cool, min(t, 0.85)))
    return out


def _h(x, y, s=0):
    """确定性的 0..1 散列（只用来错开木纹、拉丝的起点，不直接当噪点画）。"""
    n = (x * 374761393 + y * 668265263 + s * 2147483647) & 0xFFFFFFFF
    n = (n ^ (n >> 13)) * 1274126177 & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFF) / 65535.0


# ------------------------------------------------------------------ 表面纹样：(x, y) → (色阶增减, 高度增减, 光滑度增减)
def p_flat(x, y):
    return 0, 0, 0


def p_tolex(x, y):
    """皮面颗粒：4×3 的砖式错位小颗粒，颗粒顶亮而滑，缝暗而糙。"""
    row = y // 3
    cx = (x + (row % 2) * 2) % 4
    cy = y % 3
    if cx == 3 or cy == 2:
        return -1, -0.16, -16
    if cx == 1 and cy == 0:
        return 1, 0.12, 12
    return 0, 0.06, 6


def p_weave(x, y):
    """面网编织：经线、纬线两格一换，压在上面的那根亮。"""
    over = ((x // 2) + (y // 2)) % 2
    k = (x if over else y) % 2
    if over:
        return (1 if k == 0 else 0), 0.35 - 0.3 * k, 10
    return (-1 if k == 0 else -2), -0.2 - 0.25 * k, -14


def _brush(a, b):
    """沿 a 方向的拉丝：每行分成长短不一的段，段内一个深浅。"""
    seg = 9 + int(_h(b, 0, 5) * 9)
    v = _h((a + int(_h(b, 1, 6) * seg)) // seg, b, 11)
    t = -0.6 if v < 0.3 else 0.6 if v > 0.76 else 0
    return t, t * 0.12, int((v - 0.5) * 34)


def p_brush_h(x, y):
    return _brush(x, y)


def p_brush_v(x, y):
    return _brush(y, x)


def p_grain(x, y):
    """直木纹（枫木）：顺 V 方向的细纹，缓慢漂移，纹线处略糙。"""
    d = x + 1.6 * math.sin(y * 0.045) + 0.8 * math.sin(y * 0.017 + 2)
    w = math.sin(d * 0.95) + 0.5 * math.sin(d * 2.3 + 1)
    t = -0.7 if w < -0.95 else 0.6 if w > 1.05 else 0
    return t, t * 0.05, int(t * 9)


def p_ash(seam):
    """琴身木纹（漆下）：顺琴长的直纹，大致平行、略有起伏；两块板在中缝（贴图第 seam 列）拼接，两边纹路不同相。
    只跟贴图位置走，切角的台阶上不断。漆面本身保持光滑。"""
    def pattern(x, y):
        if x == seam:
            return -0.6, 0, 0
        k = 0 if x < seam else 1
        d = x + 1.3 * math.sin(y * 0.021 + 2.1 * k) + 0.6 * math.sin(y * 0.057 + 1.3 + k)
        c = int(math.floor(d))
        v = _h(c, k, 21)
        if v < 0.16 and _h(c, (y + int(_h(c, 3, 22) * 40)) // 46, 23) > 0.22:      # 深纹：长段，偶尔断开
            return -0.6, 0, 0
        if v > 0.88:
            return 0.5, 0, 0
        return 0, 0, 0
    return pattern


def p_rosewood(x, y):
    """玫瑰木：深浅纵条 + 短促的木孔（孔里暗、低、很糙）。"""
    c = _h(x, (y + int(_h(x, 0, 3) * 23)) // 23, 4)
    t = -0.8 if c < 0.3 else 0.8 if c > 0.78 else 0
    if _h(x, (y + int(_h(x, 1, 8) * 7)) // 5, 9) < 0.13:
        return t - 1.1, -0.35, -38
    return t, 0, int(t * 8)


def p_rubber(x, y):
    """橡胶：细密的错位点阵。"""
    return (0.5, 0.15, 5) if (x + 2 * (y % 2)) % 4 == 0 and y % 2 == 0 else (0, 0, 0)


def p_ribs(x, y):
    """横向防滑棱（橡胶垫）：4 像素一条，棱顶亮。"""
    k = y % 4
    return ((1, 0.5, 14), (0, 0.4, 6), (-1, -0.4, -10), (-1.6, -0.6, -16))[k]


def p_hammer(x, y):
    """锤纹漆：错位排列的浅坑，坑沿一侧亮一侧暗。"""
    row = y // 4
    a, b = (x + (row % 2) * 3) % 6, y % 4
    if (a, b) in ((1, 1), (2, 0)):
        return 0.55, 0.12, 8
    if (a, b) in ((4, 2), (3, 3)):
        return -0.6, -0.14, -12
    return 0, 0, 0


def p_perf(x, y):
    """冲孔铁网：错位圆孔。"""
    return (-2.6, -1.0, -120) if (x + 2 * ((y // 2) % 2)) % 4 < 2 and y % 2 == 0 else (0.3, 0, 0)


def p_knurl(x, y):
    """滚花：竖槽，两像素一齿。"""
    return ((1, 0.35, 10), (-1.4, -0.35, -22))[x % 2]


def p_webbing(x, y):
    """背带织带：斜纹。"""
    k = (x + y) % 4
    return (0.6, 0.25, 6) if k < 2 else (-0.6, -0.2, -8)


def p_pearl(x, y):
    """珠光漆：大块、边界弯曲的淡淡一级明暗，像贝母的层；光滑度跟着变。"""
    v = math.sin(x * 0.07 + math.sin(y * 0.05) * 1.8) + math.sin(y * 0.06 - x * 0.03)
    return (0.5, 0, 10) if v > 0.7 else (0, 0, 0)


def p_tortoise(x, y):
    """玳瑁：两像素一格的大块深浅斑，边界弯曲、有方向，三级色。"""
    i, j = x // 2, y // 2
    v = math.sin(i * 0.42 + math.sin(j * 0.25) * 2.5) + math.sin(j * 0.33 - i * 0.13)
    return (2, 0, 4) if v > 1.15 else (1, 0, 2) if v > 0.35 else (-1, 0, 0) if v < -1.1 else (0, 0, 0)


class Mat:
    """rgb 或 7 级色阶 + (光滑度, F0, 孔隙度) + 纹样。"""

    def __init__(self, rgb, smooth, f0=10, porosity=0, pattern=p_flat, contrast=1.0, colors=None):
        self.colors = colors or ramp(rgb, contrast)
        self.smooth, self.f0, self.porosity, self.pattern = smooth, f0, porosity, pattern

    def tinted(self, rgb, contrast=1.0):
        return Mat(rgb, self.smooth, self.f0, self.porosity, self.pattern, contrast)


# 金属的色阶要拉得更开：普通光照下全靠明暗对比才像金属
CHROME_RAMP = [(58, 62, 78), (98, 104, 120), (142, 148, 162), (184, 189, 198), (214, 217, 222), (238, 239, 238), (254, 252, 244)]
STEEL_RAMP = [(50, 52, 62), (82, 85, 95), (112, 115, 124), (142, 145, 151), (168, 170, 172), (194, 194, 192), (220, 218, 210)]
BRASS_RAMP = [(70, 42, 26), (108, 72, 34), (148, 106, 46), (188, 142, 64), (214, 174, 88), (234, 204, 124), (250, 232, 172)]
LED_OFF = 255


class Surf:
    """像素级画布。坐标是贴图像素；每个像素记颜色、高度、光滑度、F0、孔隙度、自发光、遮蔽，外加一个"大形"坡度。"""

    def __init__(self, w, h=None, ppu=8):
        self.w, self.h, self.ppu = w, h or w, ppu
        n = self.w * self.h
        self.rgb = [None] * n
        self.z = [0.0] * n
        self.spec = [(0, 0, 0, 255)] * n
        self.ao = [255] * n
        self.slope = [(0.0, 0.0)] * n

    def px(self, x, y, mat, tone=0.0, z=0.0, emit=LED_OFF, ds=0, plain=False, slope=None, ao=None):
        if not (0 <= x < self.w and 0 <= y < self.h):
            return
        dt, dz, dsm = (0, 0, 0) if plain else mat.pattern(x, y)
        i = y * self.w + x
        self.rgb[i] = mat.colors[max(0, min(6, int(math.floor(3 + tone + dt + 0.5))))]
        self.z[i] = z + dz
        self.spec[i] = (max(0, min(255, mat.smooth + dsm + ds)), mat.f0, mat.porosity, emit)
        self.slope[i] = slope or (0.0, 0.0)
        self.ao[i] = 255 if ao is None else ao

    def rect(self, x0, y0, x1, y1, mat, tone=0.0, z=0.0, **k):
        for y in range(int(y0), int(y1)):
            for x in range(int(x0), int(x1)):
                self.px(x, y, mat, tone, z, **k)

    def panel(self, x0, y0, x1, y1, mat, z=0.0, tone=0.0, hi=1.4, lo=-1.4, **k):
        """带刻意描边的面：上、左一像素亮，下、右一像素暗，角上不叠加。"""
        for y in range(y0, y1):
            for x in range(x0, x1):
                t, dz = tone, z
                if y == y0 or x == x0:
                    t += hi
                    dz -= 0.6
                elif y == y1 - 1 or x == x1 - 1:
                    t += lo
                    dz -= 0.6
                self.px(x, y, mat, t, dz, **k)

    def disc(self, cx, cy, r, mat, tone=0.0, z=0.0, edge=None, dome=0.0, **k):
        """圆片（像素圆）；edge=(宽, 色阶)：外圈换深浅；dome：中间鼓起，法线往外倒。"""
        for y in range(int(cy - r) - 1, int(cy + r) + 2):
            for x in range(int(cx - r) - 1, int(cx + r) + 2):
                dx, dy = x + 0.5 - cx, y + 0.5 - cy
                d = math.hypot(dx, dy)
                if d > r:
                    continue
                t = tone
                if edge and d > r - edge[0]:
                    t = edge[1]
                sl = (dx / r * dome, dy / r * dome) if dome else None
                self.px(x, y, mat, t, z, slope=sl, **k)

    def shade(self, x0, y0, x1, y1, steps, ao=None):
        """把已画好的区域压暗（接触阴影）：steps = 每级乘 0.86，冷色偏移。"""
        for y in range(int(y0), int(y1)):
            for x in range(int(x0), int(x1)):
                if 0 <= x < self.w and 0 <= y < self.h:
                    i = y * self.w + x
                    if self.rgb[i]:
                        k = 0.84 ** steps
                        r, g, b = self.rgb[i]
                        self.rgb[i] = (_clamp(r * k), _clamp(g * k), _clamp(b * (k + 0.03 * min(1, steps))))
                        if ao is not None:
                            self.ao[i] = min(self.ao[i], ao)

    def drop(self, x0, y0, x1, y1, reach=1, steps=1.4):
        """凸起部件 [x0,x1)×[y0,y1) 周围一圈接触阴影。"""
        for r in range(reach, 0, -1):
            k = steps / reach
            a, b, c, d = x0 - r, y0 - r, x1 + r, y1 + r
            self.shade(a, b, c, d, k, 255 - int(70 * (reach - r + 1) / reach))

    def set(self, x, y, rgb, smooth=150, f0=10, z=0.3, emit=LED_OFF):
        """直接给颜色（丝印字、刻度）：不过色阶。"""
        if 0 <= x < self.w and 0 <= y < self.h:
            i = y * self.w + x
            if self.rgb[i] is None:
                return
            self.rgb[i] = tuple(rgb)
            self.z[i] = z if z is not None else self.z[i]
            self.spec[i] = (smooth, f0, 0, emit)

    def text(self, s, cx, y, rgb, scale=1, style="block", gap=1, vertical=False, smooth=150, f0=10, z=None, emit=LED_OFF):
        """像素字：cx 为中心（vertical=True 时字从下往上读，cx 是字高方向的左边、y 是中心）。"""
        from . import pixfont as PF
        w = PF.text_width(s, scale, style, gap)
        for dx, dy in PF.pixels(s, 1, style, gap):
            for a in range(scale):
                for b in range(scale):
                    u, v = dx * scale + a, dy * scale + b
                    if vertical:
                        self.set(int(cx) + v, int(y + w / 2) - 1 - u, rgb, smooth, f0, z, emit)
                    else:
                        self.set(int(round(cx - w / 2)) + u, int(y) + v, rgb, smooth, f0, z, emit)
        return w

    # -------------------------------------------------------------- 输出
    def images(self):
        w, h = self.w, self.h
        c = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        n = Image.new("RGBA", (w, h), (128, 128, 255, 0))
        s = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        cp, np_, sp = c.load(), n.load(), s.load()
        live = [z for z, r in zip(self.z, self.rgb) if r]
        top = max(live) if live else 0

        def H(x, y, d):
            if 0 <= x < w and 0 <= y < h and self.rgb[y * w + x]:
                return self.z[y * w + x]
            return d
        for y in range(h):
            for x in range(w):
                i = y * w + x
                if self.rgb[i] is None:
                    continue
                z = self.z[i]
                gx = (H(x + 1, y, z) - H(x - 1, y, z)) / 2 - self.slope[i][0]
                gy = (H(x, y + 1, z) - H(x, y - 1, z)) / 2 - self.slope[i][1]
                gx, gy = max(-1.5, min(1.5, gx)), max(-1.5, min(1.5, gy))
                ln = math.sqrt(gx * gx + gy * gy + 1)
                cp[x, y] = self.rgb[i] + (255,)
                np_[x, y] = (_clamp((-gx / ln * 0.5 + 0.5) * 255), _clamp((-gy / ln * 0.5 + 0.5) * 255),
                             self.ao[i], max(1, _clamp(255 - (top - z) * 14)))
                sp[x, y] = self.spec[i]
        return c, n, s


def write(surf, tex_dir, ref_prefix):
    """按三张图的内容哈希写盘，返回贴图 id。"""
    blobs = []
    for im in surf.images():
        b = io.BytesIO()
        im.save(b, "PNG")
        blobs.append(b.getvalue())
    h = hashlib.sha1(b"|".join(blobs)).hexdigest()[:12]
    os.makedirs(tex_dir, exist_ok=True)
    for suf, data in zip(("_n.png", "_s.png", ".png"), (blobs[1], blobs[2], blobs[0])):   # 本体最后写
        with open(os.path.join(tex_dir, h + suf), "wb") as f:
            f.write(data)
    return f"{ref_prefix}/{h}"
