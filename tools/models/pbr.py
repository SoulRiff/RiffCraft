"""
LabPBR 1.3 光影贴图（_n 法线、_s 高光/材质）。
生成器画每个像素时记下它的材质和高度（PbrCanvas），这里据此算出两张贴图：
  _n：R、G = 法线 X、Y（128 = 平），B = 环境光遮蔽（255 = 无），A = 高度（255 = 表面）
  _s：R = 光滑度，G = F0/金属（≥230 金属），B = 孔隙度/次表面，A = 自发光（255 = 不发光）
法线来自高度差（干净的倒角），不加噪点。
"""
import math

from PIL import Image

MATERIALS = {
    "gloss": (215, 20, 0, 255),        # 亮光漆
    "gloss_wood": (215, 20, 0, 255),   # 透明亮光漆下的木头（原木色、日落色）：高光同亮光漆，贴图上有木纹
    "matte": (120, 20, 0, 255),        # 哑光漆
    "wood": (140, 0, 8, 255),          # 原木、指板
    "chrome": (235, 255, 0, 255),      # 镀铬 / 镍
    "gold": (225, 231, 0, 255),        # 金色五金 / 黄铜（预设金）
    "black_metal": (180, 255, 0, 255),
    "plastic": (170, 25, 0, 255),      # 护板、拾音器罩、旋钮
    "tortoise": (190, 25, 0, 255),
    "cloth": (90, 0, 30, 255),         # 面网、背带
    "tolex": (140, 0, 30, 255),        # 音箱皮面
    "led_on": (200, 20, 0, 200),       # 亮着的指示灯（自发光）
    "glass": (250, 10, 0, 255),
    "rubber": (60, 0, 0, 255),
}


class PbrCanvas:
    """与贴图同尺寸：每个像素一个材质名和高度（0–255）。"""

    def __init__(self, size, material="plastic", height=128):
        self.w, self.h = size
        self.mat = [material] * (self.w * self.h)
        self.height = [height] * (self.w * self.h)

    def set(self, x, y, material, height=128):
        if 0 <= x < self.w and 0 <= y < self.h:
            i = y * self.w + x
            self.mat[i] = material
            self.height[i] = height

    def fill(self, material, height=128):
        self.mat = [material] * (self.w * self.h)
        self.height = [height] * (self.w * self.h)

    def at(self, x, y):
        x = min(max(x, 0), self.w - 1)
        y = min(max(y, 0), self.h - 1)
        return self.height[y * self.w + x]


def maps(img, canvas, strength=1.0):
    strength = getattr(canvas, "strength", strength)   # 细分过的贴图倒角更宽、更缓，法线要放大
    img = img.convert("RGBA")
    w, h = img.size
    src = img.load()
    n_img = Image.new("RGBA", (w, h))
    s_img = Image.new("RGBA", (w, h))
    n_px, s_px = n_img.load(), s_img.load()
    H = canvas.at
    top_h = max(canvas.height) if canvas.height else 255
    for y in range(h):
        for x in range(w):
            if src[x, y][3] == 0:
                n_px[x, y] = (128, 128, 255, 0)
                s_px[x, y] = (0, 0, 0, 0)
                continue
            gx = (H(x + 1, y - 1) + 2 * H(x + 1, y) + H(x + 1, y + 1)) - (H(x - 1, y - 1) + 2 * H(x - 1, y) + H(x - 1, y + 1))
            gy = (H(x - 1, y + 1) + 2 * H(x, y + 1) + H(x + 1, y + 1)) - (H(x - 1, y - 1) + 2 * H(x, y - 1) + H(x + 1, y - 1))
            nx, ny, nz = -gx / 8 * strength / 255, -gy / 8 * strength / 255, 1.0
            ln = math.sqrt(nx * nx + ny * ny + nz * nz)
            nx, ny = nx / ln, ny / ln
            here = H(x, y)
            top = max(H(x + dx, y + dy) for dx in (-1, 0, 1) for dy in (-1, 0, 1))
            ao = 220 if top - here >= 32 else 255
            depth = max(1, 255 - (top_h - here))   # LabPBR：255 = 表面，越小越深；最高的部件就是表面
            n_px[x, y] = (int(round((nx * 0.5 + 0.5) * 255)), int(round((ny * 0.5 + 0.5) * 255)), ao, depth)
            s_px[x, y] = MATERIALS[canvas.mat[y * w + x]]
    return n_img, s_img


def flat_maps(img, material):
    """整张一种材质；不透明区域边缘一像素略低，出一圈倒角。"""
    return maps(img, flat_canvas(img, material))


def flat_canvas(img, material):
    img = img.convert("RGBA")
    w, h = img.size
    a = img.load()
    cv = PbrCanvas((w, h), material, 128)
    for y in range(h):
        for x in range(w):
            if x in (0, w - 1) or y in (0, h - 1):
                cv.set(x, y, material, 96)
            elif any(a[x + dx, y + dy][3] == 0 for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                cv.set(x, y, material, 96)
    return cv
