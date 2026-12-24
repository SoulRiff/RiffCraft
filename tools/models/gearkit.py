"""
设备零件库（试点）：圆的东西用"四条长方体转 0/45/90/−45°"拼成真正的八边形；每种零件自带材质与光影参数。
坐标：方块模型单位；正面朝北（z 小）。贴图密度与旧设备一致：每单位 8 像素（操作界面直接用这些贴图，不能改）。
"""
import math

from . import gear as Gr
from . import surface as S
from .luthier import Atlas, el, side_faces

PX = 8
ALL6 = ("north", "south", "east", "west", "up", "down")
COS, SIN = math.cos(math.pi / 8), math.sin(math.pi / 8)

# 几种"黑"各有各的色相与亮度，放在一起分得开
TOLEX = S.Mat((25, 24, 28), 66, 3, 24, S.p_tolex, 0.28)            # 皮面：近黑；颗粒靠法线。F0 取 3（约 1%）：颗粒坑里反光被挡掉，不然光影下整面泛灰
BLACK_PLASTIC = S.Mat((40, 39, 46), 172, 11)                       # 塑料：滑一点
RUBBER = S.Mat((44, 41, 42), 52, 8, 0, S.p_rubber, 0.8)            # 橡胶：最哑，偏暖
RIBBED = S.Mat((50, 47, 49), 58, 8, 0, S.p_ribs, 0.9)
KNURL = S.Mat((44, 42, 50), 150, 11, 0, S.p_knurl, 0.9)
CHROME = S.Mat(None, 238, 255, 0, colors=S.CHROME_RAMP)
STEEL = S.Mat(None, 208, 255, 0, S.p_brush_h, colors=S.STEEL_RAMP)
ALU = S.Mat((150, 153, 160), 176, 255, 0, S.p_brush_h, 0.9)
BRASS = S.Mat(None, 196, 231, 0, S.p_brush_h, colors=S.BRASS_RAMP)
BRASS_CAP = S.Mat(None, 214, 231, 0, colors=S.BRASS_RAMP)
HOLE = S.Mat((20, 18, 24), 30, 8)
GLASS = S.Mat((22, 28, 30), 246, 13)


class Kit(Atlas):
    """一件设备的零件贴图 + 元素表。"""

    def __init__(self, size=128, key="parts"):
        super().__init__(size, key)
        self.els = []
        self.tex = {key: self.s}
        A = self
        A.add("chrome_v", 8, 8, lambda s, x, y: [s.px(x + a, y + b, CHROME, (1.8, 2.6, 1, 0, -1, -2.2, -1, 0.4)[b], slope=(0, (b - 3.5) * 0.1)) for a in range(8) for b in range(8)])
        A.add("chrome_flat", 12, 12, lambda s, x, y: s.rect(x, y, x + 12, y + 12, CHROME, -0.6))
        A.add("chrome_nut", 12, 12, lambda s, x, y: s.rect(x, y, x + 12, y + 12, CHROME, 0.8))
        A.add("chrome_dome", 12, 12, lambda s, x, y: s.disc(x + 6, y + 6, 9, CHROME, 2.4, dome=0.6))
        A.add("dark_top", 12, 12, lambda s, x, y: s.rect(x, y, x + 12, y + 12, BLACK_PLASTIC, 0.6))
        A.add("dark_cap", 12, 12, lambda s, x, y: s.rect(x, y, x + 12, y + 12, BLACK_PLASTIC, 1.3))
        A.add("dark_side", 12, 6, lambda s, x, y: [s.px(x + a, y + b, BLACK_PLASTIC, 1.0 if b == 0 else 0 if b < 3 else -1) for a in range(12) for b in range(6)])
        A.add("knurl", 12, 10, lambda s, x, y: [s.px(x + a, y + b, KNURL, 0.6 if b == 0 else -0.1 * b) for a in range(12) for b in range(10)])
        A.add("brass_top", 12, 12, lambda s, x, y: s.rect(x, y, x + 12, y + 12, BRASS_CAP, 0.7))
        A.add("brass_side", 12, 6, lambda s, x, y: [s.px(x + a, y + b, BRASS_CAP, 1.2 if b == 0 else -0.6) for a in range(12) for b in range(6)])
        A.add("rubber", 12, 12, lambda s, x, y: s.rect(x, y, x + 12, y + 12, RUBBER))
        A.add("rubber_side", 16, 4, lambda s, x, y: [s.px(x + a, y + b, RUBBER, 0.8 if b == 0 else -0.8) for a in range(16) for b in range(4)])
        A.add("ink", 4, 4, lambda s, x, y: s.rect(x, y, x + 4, y + 4, S.Mat((238, 236, 226), 160, 11), 0))
        A.add("ink_dark", 4, 4, lambda s, x, y: s.rect(x, y, x + 4, y + 4, S.Mat((40, 32, 26), 150, 11), 0))
        A.add("hole", 8, 8, lambda s, x, y: s.rect(x, y, x + 8, y + 8, HOLE))
        A.add("steel", 16, 16, lambda s, x, y: s.panel(x, y, x + 16, y + 16, STEEL, 0, 0.4))

    # ---- 基本元素
    def box(self, x0, y0, z0, x1, y1, z1, faces, name=None, rot=None, glow=False):
        e = el(x0, y0, z0, x1, y1, z1, faces, name, rot)
        if glow:
            e["neoforge_data"] = {"block_light": 15, "sky_light": 15}
        self.els.append(e)
        return e

    def oct(self, c, axis, a0, a1, r, top, side, name, first=None, back=False):
        """八边形柱：c = 垂直于轴的中心，axis = "y"（立在顶面上）或 "z"（装在正面上，a0 < a1，朝 −z 露出）。
        first：第一条的名字（测试、界面按名字找零件中心）。"""
        w, d = (round(r * v * 16) / 16 for v in (COS, SIN))         # 1/16 的整数倍：写盘取 4 位小数也不走样，同型零件尺寸完全一致
        for k, (hw, hd, ang) in enumerate(((w, d, 0), (d, w, 0), (w, d, 45), (w, d, -45))):
            nm = first if (k == 0 and first) else name
            if axis == "y":
                x, z = c
                self.box(x - hw, a0, z - hd, x + hw, a1, z + hd, {"up": self[top], **side_faces(self[side], ("north", "south", "east", "west"))},
                         nm, (ang, "y", (x, a0, z)) if ang else None)
            elif axis == "z":
                x, y = c
                f = {"north": self[top], **side_faces(self[side])}
                if back:
                    f = {"south": self[top], **side_faces(self[side])}
                self.box(x - hw, y - hd, a0, x + hw, y + hd, a1, f, nm, (ang, "z", (x, y, a0)) if ang else None)
            else:
                y, z = c
                self.box(a0, y - hd, z - hw, a1, y + hd, z + hw, {"east": self[top], "west": self[top], "up": self[side], "down": self[side],
                                                                   "north": self[side], "south": self[side]}, nm, (ang, "x", (a0, y, z)) if ang else None)

    def star(self, c, axis, a0, a1, h, top, side, name, first=None):
        """省元素的圆：两只长方体十字相叠 = 像素圆（小直径用；转 45° 叠会变成齿轮）。"""
        p, q, e = h * 1.12, h * 0.66, 0.012
        for k, (m, n) in enumerate(((p, q), (q, p))):
            nm = first if (k == 0 and first) else name
            u, v = c
            if axis == "y":
                self.box(u - m, a0, v - n, u + m, a1 - e * k, v + n, {"up": self[top], **side_faces(self[side], ("north", "south", "east", "west"))}, nm)
            elif axis == "z":                                       # 朝北、朝南两头都缩一点，前后面板都能用
                self.box(u - m, v - n, a0 + e * k, u + m, v + n, a1 - e * k, {"north": self[top], "south": self[top], **side_faces(self[side])}, nm)
            else:
                self.box(a0 + e * k, u - m, v - n, a1 - e * k, u + m, v + n, {"east": self[top], "west": self[top], "north": self[side], "south": self[side],
                                                                              "up": self[side], "down": self[side]}, nm)

    # ---- 顶面零件（效果器）
    def knob_y(self, x, z, y, r=0.8, h=1.4, cap="dark_cap", body="knurl", skirt=("dark_top", "dark_side"), ptr="ink", top=0.76):
        """旋钮：矮裙边 + 旋钮身 + 帽 + 一条指针。默认黑色滚花；alu_knob() 之后可以换成铝的。"""
        self.oct((x, z), "y", y, y + 0.3, r, *skirt, "knob_part", first="knob")
        self.oct((x, z), "y", y + 0.3, y + h, r * top, cap, body, "knob_part")
        self.box(x - 0.09, y + h - 0.02, z - 0.05, x + 0.09, y + h + 0.03, z + r * top * 0.9, {d: self[ptr] for d in ("up", "north", "south", "east", "west")}, "knob_part")

    def alu_knob(self):
        """铝旋钮的贴图：拉丝顶、竖纹侧面。"""
        self.add("alu_cap", 12, 12, lambda s, x, y: s.rect(x, y, x + 12, y + 12, ALU, 2.0))
        self.add("alu_side", 12, 10, lambda s, x, y: [s.px(x + a, y + b, ALU, (2.4 if a % 2 else 0.4) - 0.1 * b, plain=True) for a in range(12) for b in range(10)])

    def footswitch(self, x, z, y):
        """脚踏开关：垫圈 → 六角螺母（八边近似）→ 柱塞 → 圆顶。"""
        self.oct((x, z), "y", y, y + 0.15, 1.15, "chrome_flat", "chrome_v", "switch_nut")
        self.oct((x, z), "y", y + 0.15, y + 0.5, 0.78, "chrome_nut", "chrome_v", "switch_nut")
        self.oct((x, z), "y", y + 0.5, y + 1.05, 0.5, "chrome_dome", "chrome_v", "switch_plunger")

    def side_jack(self, x, y, z, out):
        """侧面插孔（out = ±1 朝外）：螺母 + 金属孔圈 + 黑孔。位置与旧模型一致。"""
        s = 1 if out > 0 else -1
        a, b = sorted((x, x + s * 0.22))
        self.star((y, z), "x", a, b, 0.56, "chrome_flat", "chrome_v", "jack_part")
        a, b = sorted((x, x + s * 0.5))
        self.box(a, y - 0.375, z - 0.375, b, y + 0.375, z + 0.375, {**side_faces(self["chrome_v"], ("north", "south", "up", "down")),
                                                                    ("east" if s > 0 else "west"): self["jack_face"]}, "jack")

    def jack_face(self):
        self.add("jack_face", 6, 6, lambda s, x, y: [s.px(x + a, y + b, HOLE if 1 <= a <= 4 and 1 <= b <= 4 and (a, b) not in ((1, 1), (4, 4), (1, 4), (4, 1)) else CHROME,
                                                          0 if a in (0, 5) or b in (0, 5) else -0.4, -0.8 if 1 <= a <= 4 and 1 <= b <= 4 else 0) for a in range(6) for b in range(6)])


def led_atlas(rgb, on, halo=None, size=32):
    """指示灯贴图（亮、灭各一张）："lamp" 灯珠；"halo" 灯周围的底面（halo = (贴图, u, v, w, h) 取自哪里）。
    亮：中心近白、边缘饱和，自发光；周围一圈底面被照亮，弱自发光。灭：深色半透明塑料，仍有一点高光。"""
    A = Atlas(size, "led_on" if on else "led_off")
    hot = S.mix(rgb, (255, 250, 235), 0.62)
    if on:
        mat = S.Mat(None, 210, 11, colors=[S.mix(rgb, (0, 0, 0), 0.35), S.mix(rgb, (0, 0, 0), 0.15), rgb, S.mix(rgb, hot, 0.35), S.mix(rgb, hot, 0.7), hot, (255, 252, 240)])
    else:
        mat = S.Mat(S.mix(rgb, (14, 12, 18), 0.72), 214, 11)

    def lamp(s, x, y):
        for a in range(4):
            for b in range(4):
                c = 1 <= a <= 2 and 1 <= b <= 2
                s.px(x + a, y + b, mat, (2.4 if c else 0.2) if on else (2.2 if (a, b) == (1, 1) else 0.3 if c else -0.8), 0.2,
                     emit=(250 if c else 190) if on else 255)
    A.add("lamp", 4, 4, lamp)
    if halo:
        src, hu, hv, w, h = halo

        def ring(s, x, y):
            for a in range(w):
                for b in range(h):
                    i, j = (hv + b) * src.w + hu + a, (y + b) * s.w + x + a
                    s.rgb[j], s.z[j], s.spec[j], s.ao[j], s.slope[j] = src.rgb[i], src.z[i], src.spec[i], src.ao[i], src.slope[i]
                    e = (((a + 0.5 - w / 2) / (w / 2)) ** 2 + ((b + 0.5 - h / 2) / (h / 2)) ** 2) ** 0.5
                    if on and e < 1.0:
                        f = 0.62 if e < 0.55 else 0.42 if e < 0.8 else 0.2
                        s.rgb[j] = S.mix(src.rgb[i], rgb, f)
                        s.spec[j] = (src.spec[i][0], 12, 0, int(110 * f))
        A.add("halo", w, h, ring)
    return A


def put_text(s, t, cu, v, rgb, scale=1, z=0.12, smooth=150):
    """丝印：单位坐标。"""
    return s.text(t, cu * PX, round(v * PX), rgb, scale=scale, z=z, smooth=smooth)


def finish(kit, extra_tex):
    """把 Surf 写盘，返回 {键: 贴图 id}。"""
    return {k: (v if isinstance(v, str) else S.write(v, Gr.TEX_DIR, f"{Gr.MOD}:item/gear/gen")) for k, v in {**extra_tex, **kit.tex}.items()}
