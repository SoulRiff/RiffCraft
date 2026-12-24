#!/usr/bin/env python3
"""
录音台、刻录机、唱机的操作界面底图（1 贴图像素 = 1 GUI 像素）：面板外面带一圈真实的机身（侧板、机架耳、螺丝、铭牌），
材质和方块模型同一套（models/surface.py），画完用 preview_lit 的同一盏灯打光再烤成一张普通 PNG。
会变的东西（数字、灯亮、文字、电平、推子帽）由 Java 在 rect 的位置上画，这里只出灭着的底。

控件坐标沿用 gen_desk / gen_lathe 的 panel_texture()（Java 布局测试认的就是它们），这里只重画样子；
机身比面板大出来的部分用 panels/<id>.txt 的 gui 行告诉 Java（格式见 gen_gui_panels.py）。
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_desk as D  # noqa: E402
import gen_lathe as L  # noqa: E402
import preview_lit as PL  # noqa: E402
from models import gear as Gr  # noqa: E402
from models import surface as S  # noqa: E402

WALNUT_H = S.Mat((116, 68, 40), 176, 10, 8, lambda x, y: S.p_rosewood(y, x), 0.8)
WALNUT_V = S.Mat((116, 68, 40), 176, 10, 8, S.p_rosewood, 0.8)
GRAPHITE = S.Mat((62, 64, 73), 130, 11, 0, S.p_brush_h, 0.22)
ALU = S.Mat((150, 153, 160), 168, 255, 0, S.p_brush_h, 0.45)
CAST = S.Mat((50, 50, 58), 118, 24, 0, S.p_hammer, 0.4)
PLATE = S.Mat((17, 18, 23), 60, 8, 0, S.p_flat, 0.8)
SEAT = S.Mat((10, 10, 13), 30, 4, 0, S.p_flat, 0.6)
STEEL = S.Mat(None, 190, 255, 0, colors=S.STEEL_RAMP)
RUBBER = S.Mat((26, 26, 30), 50, 6, 20, S.p_flat, 0.7)
INK, DIM, GOLD = (232, 232, 224), (146, 149, 158), (240, 200, 96)
DARK_INK = (30, 30, 36)


def glass(rgb, smooth=40):
    return S.Mat(rgb, smooth, 8, 0, lambda x, y: (0.35 if y % 2 else 0, 0, 0), 0.5)


LCD, READ, SEG = glass((9, 25, 17)), glass((13, 15, 20)), glass((28, 7, 7))


class Device:
    """w × h 的面板，四周留机身边（左、上、右、下）。画笔坐标都是面板坐标（负数 = 机身边上）。"""

    def __init__(self, dev, w, h, margin, old=None):
        self.dev, self.w, self.h = dev, w, h
        self.l, self.t, r, b = margin
        self.W, self.H = w + self.l + r, h + self.t + b
        self.s = S.Surf(self.W, self.H, 1)
        self.old = {n: tuple(int(c) for c in q) for n, *q in old.rects} if old else {}
        self.rects = [(n, *q) for n, q in self.old.items()]

    def put(self, name, r):
        self.rects.append((name, *r))
        return r

    def rect(self, x0, y0, x1, y1, m, tone=0.0, z=0.0, **k):
        self.s.rect(x0 + self.l, y0 + self.t, x1 + self.l, y1 + self.t, m, tone, z, **k)

    def panel(self, x0, y0, x1, y1, m, z=0.0, tone=0.0, hi=1.4, lo=-1.4, cut=True, **k):
        x0, x1, y0, y1 = x0 + self.l, x1 + self.l, y0 + self.t, y1 + self.t
        keep = [(x, y, self._get(x, y)) for x in (x0, x1 - 1) for y in (y0, y1 - 1)] if cut else []
        self.s.panel(x0, y0, x1, y1, m, z, tone, hi, lo, **k)
        for x, y, v in keep:              # 四角缺一像素 = 圆角
            self._set(x, y, v)

    def _get(self, x, y):
        i, s = y * self.W + x, self.s
        return s.rgb[i], s.z[i], s.spec[i], s.ao[i], s.slope[i]

    def _set(self, x, y, v):
        i, s = y * self.W + x, self.s
        s.rgb[i], s.z[i], s.spec[i], s.ao[i], s.slope[i] = v

    def shade(self, x0, y0, x1, y1, k):
        self.s.shade(x0 + self.l, y0 + self.t, x1 + self.l, y1 + self.t, k)

    def text(self, s, cx, y, rgb, **k):
        return self.s.text(s, cx + self.l, y + self.t, rgb, z=None, **k)

    def dots(self, rows, cx, cy, rgb):
        gx, gy = int(round(cx - len(rows[0]) / 2)), int(round(cy - len(rows) / 2))
        for j, row in enumerate(rows):
            for i, c in enumerate(row):
                if c == "1":
                    self.s.set(gx + i + self.l, gy + j + self.t, rgb, z=None)

    # ---------------------------------------------------------------- 零件
    def window(self, r, m):
        """显示窗：倒角框凹进去，玻璃上沿两行内阴影，右上一道很淡的斜反光。"""
        x0, y0, x1, y1 = r
        self.rect(x0 - 1, y1, x1 + 1, y1 + 1, STEEL, 0.4)                   # 框下沿接光
        self.rect(x1, y0, x1 + 1, y1, STEEL, -0.4)
        self.rect(x0 - 1, y0 - 1, x1 + 1, y0, SEAT, 0)
        self.rect(x0 - 1, y0, x0, y1, SEAT, 0.6)
        self.rect(x0, y0, x1, y1, SEAT, -0.5, -1)
        self.rect(x0 + 1, y0 + 1, x1 - 1, y1 - 1, m, 0, -1)
        self.shade(x0 + 1, y0 + 1, x1 - 1, y0 + 2, 1.6)
        self.shade(x0 + 1, y0 + 2, x1 - 1, y0 + 3, 0.6)
        h = y1 - y0
        for y in range(y0 + 1, y1 - 1):
            for k in range(max(3, h // 4)):
                x = x1 - 6 - (y - y0) // 2 - k
                if x > x0 + 1:
                    self.rect(x, y, x + 1, y + 1, m, 0.8, -1)

    def key(self, r, m, rows=None, ink=INK, dx=0):
        """轻触键：深色键座里凸起的圆角键帽，上沿高光、下半渐暗、底边一道阴影。"""
        x0, y0, x1, y1 = r
        self.panel(x0, y0, x1, y1, SEAT, -0.8, 0, 0, 0.8)
        self.panel(x0 + 1, y0 + 1, x1 - 1, y1 - 1, m, 0.6, 0, 2.0, -1.8)
        self.rect(x0 + 2, y0 + 2, x1 - 2, y0 + 4, m, 0.6, 0.6)
        self.rect(x0 + 2, y1 - 4, x1 - 2, y1 - 2, m, -0.6, 0.6)
        if rows:
            self.dots(rows, (x0 + x1) / 2 + dx, (y0 + y1) / 2, ink)

    def socket(self, r, rgb):
        """灯座：镀镍圈 + 灭着的灯罩（左上一点反光）。"""
        x0, y0, x1, y1 = r
        self.panel(x0 - 1, y0 - 1, x1 + 1, y1 + 1, SEAT, -0.4, 0, 0, 2.2)
        self.rect(x0, y0, x1, y1, S.Mat(rgb, 200, 12), 0, 0.2)
        self.rect(x0, y0, x0 + 1, y0 + 1, S.Mat(rgb, 200, 12), 2.4, 0.2)

    def screw(self, cx, cy, m=STEEL):
        x, y = cx - 2, cy - 2
        self.panel(x - 1, y - 1, x + 6, y + 6, SEAT, -0.6, 0.6, 0, 1.2)
        self.panel(x, y, x + 5, y + 5, m, 0.3, 0, 1, -1.2)
        for k in range(1, 4):                                                # 一字槽，斜着
            self.rect(x + k, y + 4 - k, x + k + 1, y + 5 - k, SEAT, 0, -0.4)

    def nameplate(self, x0, x1):
        """上梁中间的黑色铭牌槽：Java 把歌名 / 设备名写在这里。"""
        self.panel(x0, -13, x1, -2, PLATE, -0.8, 0, -1.6, 1.8)

    # ---------------------------------------------------------------- 输出
    def image(self):
        c, n, sp = self.s.images()
        n.putalpha(255)
        W, H = self.W / 64, self.H / 64          # 整张是一个平面，不该有自阴影：缩到阴影偏移量以内
        quad = [(0, 0, 0), (-W, 0, 0), (-W, -H, 0), (0, -H, 0)]
        im = PL.render([(quad, [c, n, sp], (-1, 0, 0), (0, -1, 0))], (0, 0, -1), ss=1, px_per_unit=64, frame=(0, -H, W, 0))
        a = im.getchannel("A")
        im = im.point([min(255, int(255 * (v / 255) ** 1.3 * 1.1 + 0.5)) for v in range(256)] * 4)   # 暗部压深：窗和键缝要黑得下去
        im.putalpha(a)
        return im

    def write(self):
        ref = f"{Gr.MOD}:gui/panels/{self.dev}"
        d = os.path.join(Gr.ASSETS, "textures", "gui", "panels")
        os.makedirs(d, exist_ok=True)
        self.image().save(os.path.join(d, self.dev + ".png"))
        lines = [f"texture {ref}", f"texsize {self.W} {self.H}", f"crop {self.l} {self.t} {self.w} {self.h}"]
        lines += [f"rect {n} " + " ".join(f"{c:g}" for c in q) for n, *q in self.rects]
        lines.append(f"gui {ref} {self.W} {self.H} {self.W} {self.H} {self.l} {self.t} -1")
        p = os.path.join(Gr.ASSETS, "panels")
        os.makedirs(p, exist_ok=True)
        with open(os.path.join(p, self.dev + ".txt"), "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")


def key_mat(rgb):
    return S.Mat(rgb, 120, 10, 0, S.p_flat, 0.8)


KEY, KEY_LIGHT = key_mat((84, 87, 97)), key_mat((106, 109, 119))


# ------------------------------------------------------------------ 录音台：胡桃木侧板 + 石墨面板 + 铝饰条
def desk():
    P = Device("recording_desk", D.PANEL_W, D.PANEL_H, (12, 17, 12, 10), D.panel_texture())
    w, h, R = P.w, P.h, P.old
    P.panel(-12, -17, w + 12, h + 10, WALNUT_H, 0, 0, 1.2, -1.6)
    for x0, x1 in ((-12, -3), (w + 3, w + 12)):                                  # 两块侧板：竖纹，内侧一道影
        P.panel(x0, -17, x1, h + 10, WALNUT_V, 0.8, 0.3, 1.4, -1.6)
        P.screw((x0 + x1) // 2, -9)
        P.screw((x0 + x1) // 2, h + 2)
    P.shade(-3, -15, -2, h + 9, 1.6)
    P.nameplate(10, w - 10)
    P.rect(-3, -1, w + 3, 0, STEEL, 1.2, 0.4)                                    # 面板四周铝饰条
    P.rect(-3, h, w + 3, h + 1, STEEL, -0.6, 0.4)
    P.panel(0, 0, w, h, GRAPHITE, 0, 0, 1.0, -1.2, cut=False)
    P.panel(8, h + 3, w - 8, h + 8, S.Mat((52, 40, 34), 70, 6, 30, S.p_tolex, 0.3), 0.4, 0, 1, -1.2)   # 手托皮垫

    for n, rgb, g, ink in (("rew", KEY, "rew", INK), ("play", KEY, "play_stop", INK), ("rec", key_mat(D.GUI_REC_IDLE), "rec", (204, 92, 80))):
        P.key(R[n], rgb, D.GLYPH[g], ink)
    for n in ("led_amber", "led_play", "led_rec"):
        P.socket(R[n], D.LED_OFF[n])
    for n, label in (("bpm", "BPM"), ("bars", "BAR")):
        P.window(R[n], SEG)
        P.text(label, (R[n][0] + R[n][2]) / 2, 2, DIM)
    P.key(R["metro"], KEY, D.GLYPH["metro"], GOLD)
    P.text("CLK", 99, 2, DIM)
    P.window(R["lamp_input"], READ)
    P.socket((111, 13, 115, 17), (34, 44, 38))
    P.text("INPUT", 138, 2, DIM)
    P.key(R["more"], KEY_LIGHT, D.GLYPH["menu"], dx=-12)
    P.key(R["done"], KEY, D.GLYPH["x"])
    from models import pixfont as PF
    bw, mw = PF.text_width(D.BRAND), PF.text_width(D.MODEL)
    P.text(D.BRAND, w - 4 - mw - 3 - bw / 2, 2, INK)
    P.text(D.MODEL, w - 4 - mw / 2, 2, GOLD)
    P.window(R["status"], LCD)

    x0, y0, x1, y1 = R["rows"]
    bay = S.Mat((44, 46, 53), 100, 9, 0, S.p_flat, 0.6)
    P.rect(x0 - 1, y0 - 1, x1 + 1, y1 + 1, SEAT, 0, -1)
    P.rect(x0 - 1, y1, x1 + 1, y1 + 1, STEEL, -0.2)
    for r in range(D.ROWS):
        y = y0 + r * D.ROW_H
        P.panel(x0, y, x1, y + D.ROW_H, bay, -0.4, 0.3 if r % 2 else 0, 0.9, -1.4, cut=False)      # 每轨一条插板
        P.rect(*R[f"head{r}"], SEAT, 0, -1)
        a = R[f"name{r}"]
        tape = S.Mat(D.TAPE, 60, 8, 40, lambda x, yy: (-0.5 if (x * 7 + yy * 3) % 19 == 0 else 0, 0, 0), 0.5)
        P.panel(*a, tape, 0.1, 0, 0.6, -1.2)
        for yy in range(a[1] + 1, a[3] - 1, 2):                                  # 胶带右边撕出来的齿
            P.rect(a[2] - 1, yy, a[2], yy + 1, bay, 0.3, -0.4)
        m = R[f"meter{r}"]
        P.rect(m[0] - 1, m[1] - 1, m[2] + 1, m[3] + 1, SEAT, 0, -1)
        P.rect(m[0] - 1, m[3], m[2] + 1, m[3] + 1, STEEL, -1.4)
        for k in range(8):
            sx = m[0] + 1 + 4 * k
            P.rect(sx, m[1] + 1, sx + 3, m[3] - 1, S.Mat((22, 40, 26) if k < 5 else (48, 42, 16) if k < 7 else (54, 20, 18), 150, 10), 0, -0.6)
        P.key(R[f"mute{r}"], KEY_LIGHT, D.GLYPH["M"])
        P.key(R[f"solo{r}"], KEY_LIGHT, D.GLYPH["S"])
        f = R[f"fader{r}"]
        P.panel(f[0], y + 5, f[2], y + 9, SEAT, -1, 0, -0.6, 2.2)                # 推子槽
        for k, t in enumerate(range(0, 41, 4)):
            P.rect(min(f[2] - 1, f[0] + t), y + (2 if k % 5 == 0 else 3), min(f[2], f[0] + t + 1), y + 4, STEEL, 0.6 if k % 5 == 0 else -0.6)
        P.key(R[f"delete{r}"], key_mat((112, 58, 56)), D.GLYPH["x"], (240, 206, 200))
    P.key(R["add_track"], KEY, D.GLYPH["plus"], dx=-42)
    for n in ("prev", "next"):
        P.key(R[n], KEY, D.GLYPH[n])
    return P


# ------------------------------------------------------------------ 刻录机：机架耳 + 拉丝铝面板
def burner():
    P = Device("disc_burner", L.PANEL_W, L.PANEL_H, (14, 17, 14, 8), L.panel_texture())
    w, h, R = P.w, P.h, P.old
    P.panel(-14, -17, w + 14, h + 8, CAST, 0, 0, 1.4, -1.6)
    for cx in (-7, w + 6):                                                       # 机架耳：螺丝、把手
        P.screw(cx, -9)
        P.screw(cx, h)
        P.panel(cx - 3, 26, cx + 4, h - 26, SEAT, -1, 0, 0, 1)
        P.panel(cx - 2, 27, cx + 3, h - 27, STEEL, 1.5, 0, 1.4, -1.8)
        P.rect(cx - 1, 29, cx, h - 29, STEEL, 2.2, 1.5)
    P.nameplate(40, w - 40)
    P.shade(-1, -1, w + 1, h + 1, 1.5)
    P.panel(0, 0, w, h, ALU, 0, 0, 1.4, -1.6, cut=False)
    from models import pixfont as PF
    bw, mw = PF.text_width(L.BRAND), PF.text_width(L.MODEL)
    P.panel(4, 3, int(4 + bw + mw + 13), 12, PLATE, -0.5, 0, 0.6, 1.6)          # 黑色铭牌，奶白 + 金字，和机身上的一样
    P.text(L.BRAND, 9 + bw / 2, 5, INK)
    P.text(L.MODEL, 9 + bw + 3 + mw / 2, 5, GOLD)
    P.key(R["done"], KEY, D.GLYPH["x"])
    for n, m in (("status", LCD), ("list", LCD), ("disc", LCD), ("info", READ), ("problems", READ)):
        P.window(R[n], m)
    for k in range(16):
        x0, y0, x1, y1 = R[f"swatch{k}"]
        P.panel(x0, y0, x1, y1, SEAT, -0.6, 0.4, 0, 2.4)
    x0, y0, x1, y1 = R["progress"]
    P.panel(x0, y0, x1, y1, PLATE, -0.8, 0, -1, 2.2)
    for k in range(10):
        lx = x0 + 2 + 9 * k
        P.socket((lx, 133, lx + 6, 139), (74, 50, 18))
    P.window(R["percent"], SEG)
    P.dots(["11001", "11010", "00100", "01011", "10011"], 130, 136, DARK_INK)
    for n, rgb, g, label in (("export", (196, 42, 38), L.EXPORT_GLYPH, "EXPORT"), ("import", (48, 100, 182), L.IMPORT_GLYPH, "IMPORT")):
        r = R[n]
        P.key(r, key_mat(rgb), g, dx=-16)
        P.text(label, (r[0] + r[2]) / 2 + 5, (r[1] + r[3]) / 2 - 2, (250, 246, 238))
    return P


# ------------------------------------------------------------------ 唱机：石墨底座 + 拉丝铝台面
def player():
    P = Device("record_player", 200, 128, (10, 17, 10, 13))
    w, h = P.w, P.h
    P.panel(-10, -17, w + 10, h + 10, CAST, 0, 0, 1.4, -1.6)
    for x in (2, w - 26):                                                        # 橡胶脚
        P.panel(x, h + 9, x + 24, h + 13, RUBBER, 0, 0, 1, -1)
    P.nameplate(36, w - 36)
    for cx in (-5, w + 4):
        P.screw(cx, -9)
        P.screw(cx, h + 3)
    P.text("SPINWELL", w / 2 - 12, h + 3, INK)
    P.text("SW-12", w / 2 + 24, h + 3, GOLD)
    P.shade(-1, -1, w + 1, h + 1, 1.5)
    P.panel(0, 0, w, h, ALU, 0, -0.4, 1.4, -1.6, cut=False)
    P.window(P.put("head", (6, 3, w - 6, 16)), READ)
    P.window(P.put("list", (6, 19, w - 6, 105)), READ)
    P.put("keys", (6, 110, w - 6, 122))
    P.panel(4, 108, w - 4, 124, SEAT, -0.8, 1.2, -0.6, 2.4)                      # 键槽
    return P


def main():
    for d in (desk, burner, player):
        d().write()


if __name__ == "__main__":
    main()
