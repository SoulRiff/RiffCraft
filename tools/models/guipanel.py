"""
J3 界面面板（录音台简易版"库乐队"、刻录机）的紧凑像素风格画法（§18）：1 贴图像素 = 1 GUI 像素，所以按键 12 × 12、
推子 40 × 6 这些尺寸在贴图上就是原样。和方块同一套配色；材质感只做两样：横向的拉丝细纹（很淡）和 1 像素的倒角
（凸起的键上亮下暗，凹进去的窗上暗下亮）。字用 pixfont（5 像素高），会变的东西（数字、灯、文字、推子帽）由 Java 在
rect 的位置上画，这里只出底板。

贴图不进方块图集：写到 textures/gui/panels/<id>.png（普通 PNG，没有 _n/_s），尺寸就是面板尺寸，
panels/<id>.txt 里用 texsize 行告诉 Java。
"""
import os

from PIL import Image

from . import pixfont as PF


def shade(rgb, k):
    return tuple(max(0, min(255, int(round(v * k)))) for v in rgb)


def _jitter(x, y):
    """拉丝细纹：每行一个亮度偏移（-2…+2），再加很少的逐像素噪点。确定性，全量重跑结果不变。"""
    row = ((y * 2654435761) >> 7) % 5 - 2
    dot = 1 if ((x * 73856093) ^ (y * 19349663)) % 23 == 0 else 0
    return row + dot


class Panel:
    def __init__(self, w, h, face, brushed=True):
        self.w, self.h, self.face = w, h, face
        self.img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        self.px = self.img.load()
        self.rects = []
        for y in range(h):
            for x in range(w):
                j = _jitter(x, y) if brushed else 0
                self.px[x, y] = tuple(max(0, min(255, c + j)) for c in face) + (255,)
        # 外沿倒角：上、左亮一行，下、右暗一行
        self.edge(0, 0, w, h, shade(face, 1.25), shade(face, 0.6))

    # ---------------------------------------------------------------- 基本笔
    def fill(self, x0, y0, x1, y1, rgb):
        for y in range(max(0, y0), min(self.h, y1)):
            for x in range(max(0, x0), min(self.w, x1)):
                self.px[x, y] = tuple(rgb) + (255,)

    def dot(self, x, y, rgb):
        if 0 <= x < self.w and 0 <= y < self.h:
            self.px[x, y] = tuple(rgb) + (255,)

    def edge(self, x0, y0, x1, y1, light, dark):
        """1 像素边：上、左用 light，下、右用 dark（凸起）；反过来传就是凹进去。"""
        self.fill(x0, y0, x1, y0 + 1, light)
        self.fill(x0, y0, x0 + 1, y1, light)
        self.fill(x0, y1 - 1, x1, y1, dark)
        self.fill(x1 - 1, y0, x1, y1, dark)

    def put(self, name, r):
        self.rects.append((name,) + tuple(r))
        return r

    # ---------------------------------------------------------------- 零件
    def well(self, x0, y0, x1, y1, inner=None):
        """凹槽：外圈上左暗、下右亮；inner 给了就填里面。"""
        if inner is not None:
            self.fill(x0, y0, x1, y1, inner)
        self.edge(x0, y0, x1, y1, shade(self.face, 0.45), shade(self.face, 1.3))

    def window(self, r, glass, glare=False):
        """显示窗（液晶 / 数码管）：凹槽 + 深色玻璃，玻璃上沿一行更暗（内阴影），左上角一点反光。"""
        x0, y0, x1, y1 = r
        self.well(x0, y0, x1, y1, glass)
        self.fill(x0 + 1, y0 + 1, x1 - 1, y0 + 2, shade(glass, 0.6))
        if glare:
            self.dot(x0 + 2, y0 + 2, shade(glass, 1.9))

    def key(self, r, rgb, glyph=None, ink=(226, 226, 220), glyph_dx=0):
        """轻触键：外圈 1 像素暗缝，键帽上亮下暗（凸起），中间印符号。"""
        x0, y0, x1, y1 = r
        self.fill(x0, y0, x1, y1, (16, 16, 18))
        self.fill(x0 + 1, y0 + 1, x1 - 1, y1 - 1, rgb)
        self.edge(x0 + 1, y0 + 1, x1 - 1, y1 - 1, shade(rgb, 1.3), shade(rgb, 0.65))
        if glyph:
            self.glyph(glyph, (x0 + x1) / 2 + glyph_dx, (y0 + y1) / 2, ink)

    def glyph(self, rows, cx, cy, rgb):
        w, h = len(rows[0]), len(rows)
        gx, gy = int(round(cx - w / 2)), int(round(cy - h / 2))
        for j, row in enumerate(rows):
            for i, c in enumerate(row):
                if c == "1":
                    self.dot(gx + i, gy + j, rgb)

    def led_socket(self, r, off_rgb):
        """指示灯座：1 像素暗圈 + 灭着的灯（Java 亮的时候盖上去）。"""
        x0, y0, x1, y1 = r
        self.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, (14, 14, 16))
        self.fill(x0, y0, x1, y1, off_rgb)

    def text(self, s, x, y, rgb, center=False):
        w = PF.text_width(s)
        x0 = int(round(x - w / 2)) if center else int(x)
        PF.stamp(self.img, s, x0, int(y), rgb)
        return w

    def screw(self, x, y):
        """面板螺丝（3 × 3，十字槽）。"""
        self.fill(x, y, x + 3, y + 3, shade(self.face, 0.8))
        self.dot(x + 1, y, shade(self.face, 0.5))
        self.dot(x + 1, y + 2, shade(self.face, 0.5))
        self.dot(x, y + 1, shade(self.face, 0.5))
        self.dot(x + 2, y + 1, shade(self.face, 0.5))
        self.dot(x + 1, y + 1, shade(self.face, 1.4))

    # ---------------------------------------------------------------- 输出
    def write(self, assets_dir, mod, dev_id):
        """写 textures/gui/panels/<id>.png 和 panels/<id>.txt；返回贴图引用。"""
        tex_dir = os.path.join(assets_dir, "textures", "gui", "panels")
        os.makedirs(tex_dir, exist_ok=True)
        self.img.save(os.path.join(tex_dir, dev_id + ".png"))
        ref = f"{mod}:gui/panels/{dev_id}"
        lines = [f"texture {ref}", f"texsize {self.w} {self.h}", f"crop 0 0 {self.w} {self.h}"]
        for name, *r in self.rects:
            lines.append(f"rect {name} " + " ".join(f"{c:g}" for c in r))
        pdir = os.path.join(assets_dir, "panels")
        os.makedirs(pdir, exist_ok=True)
        with open(os.path.join(pdir, dev_id + ".txt"), "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
        return ref
