#!/usr/bin/env python3
"""
唱片刻录机整套摆设（J3 §16 / §18，2 宽 × 2 高）：刻纹车床（致敬名 "GROOVEWELL GL-70"）放在 2 格宽的机柜上。
与其他设备同一套（tools/models/gear.py：0.5 单位一格的格子层 → 细分质感 → _n/_s 贴图），不手画。
由 gen_gear.main() 调用（它会先清空 gear/gen 贴图目录，所以刻录机必须跟着它一起重新生成）：
    python3 tools/gen_gear.py
审美关卡预览：python3 tools/preview_sets.py burner --out docs/preview

比例（§18 / 构建者决定 11）：家具（机柜）按真实高度，器材（车床）按放大倍数。
车床的倍数 MM_PER_UNIT = 1000 / 32 = 31.25 mm/单位（约 2 倍），让车床台面正好铺满两格机柜；
和唱机的 28.3、录音台的 26.2 mm/单位接近，三台放在一起不显得一大一小。

刻纹车床（尺寸只用公开的文字，没有下载或描摹任何图片）：
- 唱盘直径 16 英寸 = 406 mm：Copper Magazine "Around the World in 80 Lathes, Part Nine"（PS Audio）里提到
  Neumann VMS-70 的唱盘是 16 英寸。
  https://www.psaudio.com/copper/article/around-the-world-in-80-lathes-part-nine
  换算：406 → 13.0 单位。
- 漆盘（刻片用的空白盘）14 英寸 = 356 mm（行业常用规格，构建者取值）→ 11.4 → 11.5 单位。
- 车床台面宽 1000 mm：构建者取值（找不到公开的整机尺寸），正好 32 单位 = 两格。
- 刻纹头、导轨（丝杠）、显微镜、电子机架（两只电平表、刻录灯、四颗进度灯）的位置和大小：按刻纹车床常见布局，构建者取值。
  刻纹头从最外圈（离中心 5.25 单位）朝中心走到标签边（2.25 单位），和真车床一样由外向内刻。

机柜（家具，按真实高度）：§18 规定做满下排 1 格（1 m，落地机柜常见高度 0.9–1.1 m），宽 2 格、深 14 单位，
浅暖灰烤漆、两扇柜门、深色台面板：构建者取值，没有用某一款机柜的规格。

名字是致敬名 "GROOVEWELL GL-70"，和录音台 "TAPEWELL TW-4"、唱机 "SPINWELL SW-12" 同一个系列，不用任何真实品牌、型号或 logo。
整套坐标系（tools/models/gear.py 的约定）：朝北、主格 x 0…16（观众左手边），格 1 在观众右手边 x −16…0；
下排 y 0…16 是机柜，上排 y 16…32 是台面以上的部件；+x 是观众的左手边，所以正面贴图 u = 16 − x。
"""
import json
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import gear as Gr  # noqa: E402

BURNER_ID = "disc_burner"
MM_PER_UNIT = 1000 / 32               # 车床台面宽 1000 mm → 32 单位
REAL_MM = {"width": 1000, "platter": 406, "disc": 356}
BRAND = "GROOVEWELL"
MODEL = "GL-70"
ALL6 = ("north", "south", "east", "west", "up", "down")
SIDES4 = ("north", "south", "east", "west")

# ------------------------------------------------------------------ 尺寸（整套坐标，单位 1/16 格）
DECK_Y = 16                           # 台面顶面（机柜做满下排）
CAB_Z = (1.0, 15.0)                   # 柜体前后
DECK_Z = (0.5, 15.5)                  # 台面板比柜体前后各宽出 0.5
KICK_H = 1.0

PLATTER_D = 13.0
DISC_D = 11.5
PLATTER_H = 1.0
DISC_H = 0.25
BEARING_H = 0.5
PLATTER_CENTER = (-7.5, DECK_Y + BEARING_H, 7.0)       # 唱盘中心（轴承座顶面上）：右边那格
LABEL_R = 1.75                        # 中心压片（漆盘没有纸标签）的半径
TIP_Y = PLATTER_CENTER[1] + PLATTER_H + DISC_H          # 针尖落在漆盘顶面
HEAD_FROM = (PLATTER_CENTER[0] + 5.25, TIP_Y, PLATTER_CENTER[2])   # 最外圈（朝机架那边）
HEAD_TO = (PLATTER_CENTER[0] + 2.25, TIP_Y, PLATTER_CENTER[2])     # 标签边
RAIL = (-15.0, 1.0, 13.5, 15.5)       # 导轨（丝杠罩）x0, x1, z0, z1
RAIL_H = 2.5

RACK = (2.0, 15.0, 6.0, 14.5)         # 电子机架 x0, x1, z0, z1（主格上面）
RACK_H = 13.0
RACK_TOP = DECK_Y + RACK_H            # 29
LAMP_Y = (19.5, 20.5)                 # 四颗进度灯
LAMP_X = (13.0, 10.5, 8.0, 5.5)       # 观众从左到右：进度灯 0…3 的中心
BEACON = (7.5, 9.5, 9.0, 11.0)        # 机架顶上的刻录灯 x0, x1, z0, z1
BEACON_H = 1.5

# ------------------------------------------------------------------ 颜色
CAB = (196, 190, 176)                 # 浅暖灰烤漆
CAB_DARK = (150, 144, 132)
DECK = (52, 54, 58)
CHROME = (210, 212, 216)
RACK_FACE = (140, 144, 150)
RACK_SIDE = (110, 114, 120)
WELL = (24, 24, 26)
INK = (226, 226, 220)
VU_FACE = (232, 220, 170)
VU_RED = (200, 50, 40)
MAT = (30, 30, 32)
LACQUER = (16, 16, 20)
LACQUER_SHEEN = (60, 62, 74)
ALU = (176, 178, 182)
STYLUS = (220, 40, 50)                # 红宝石刻针（刻的时候是热针）
CUT_ON, CUT_OFF = (255, 64, 40), (84, 24, 18)
PROG_ON, PROG_OFF = (255, 178, 52), (74, 50, 20)


def _num(v):
    return Gr._num(v)


def _raw(x0, y0, z0, x1, y1, z1, faces, name=None, emissive=False, rotation=None):
    """和 Gr.box 一样，但不吸附 0.5 格（漆盘厚度、刻针、丝杠这种细件）。"""
    e = Gr.box(0, 0, 0, 1, 1, 1, {}, name=name, emissive=emissive, rotation=rotation)
    e["from"], e["to"] = [_num(x0), _num(y0), _num(z0)], [_num(x1), _num(y1), _num(z1)]
    dims = {"north": (x1 - x0, y1 - y0), "south": (x1 - x0, y1 - y0), "east": (z1 - z0, y1 - y0),
            "west": (z1 - z0, y1 - y0), "up": (x1 - x0, z1 - z0), "down": (x1 - x0, z1 - z0)}
    fs = {}
    for f, spec in faces.items():
        tex, uv = (spec[0], spec[1]) if isinstance(spec, tuple) else (spec, [0, 0, _num(dims[f][0]), _num(dims[f][1])])
        fs[f] = {"texture": "#" + tex, "uv": uv}
    e["faces"] = fs
    return e


def _all(tex, faces=ALL6):
    return {f: tex for f in faces}


# ------------------------------------------------------------------ 圆（唱盘、漆盘）：沿用唱机的 0.5 格台阶圆
def _turntable():
    import gen_turntable
    return gen_turntable


def _round(d, y0, y1, top, side, name):
    return _turntable()._round((0, 0, 0), d, y0, y1, top, side, name)


# ------------------------------------------------------------------ 贴图
def _fill(img, x0, y0, x1, y1, rgb, mat="plastic", h=128):
    px, cv = img.load(), img.info["pbr"]
    for y in range(max(0, int(y0)), min(img.height, int(y1))):
        for x in range(max(0, int(x0)), min(img.width, int(x1))):
            px[x, y] = tuple(rgb) + (255,)
            cv.set(x, y, mat, h)


def _cab_front(main):
    """柜门（16 × 14 单位）：一圈门框、中间凹进去的门板、竖缝把一格分成两扇；主格那扇门上一块品牌铭牌，右边那格是百叶通风。"""
    W, H = 16, 14
    img = Gr.face(W, H, lambda i, j: (CAB, "matte", 128))
    P = Gr.PX
    _fill(img, 0, 0, W * P, 1, Gr.shade(CAB, 1.08), "matte", 132)                     # 顶边亮一线
    _fill(img, 0, H * P - 1, W * P, H * P, CAB_DARK, "matte", 112)
    for x0, x1 in ((1, 7.75), (8.25, 15)):                                         # 两扇门：凹槽 + 门板
        _fill(img, x0 * P, 1 * P, x1 * P, (H - 1) * P, CAB_DARK, "matte", 110)
        _fill(img, x0 * P + 1, 1 * P + 1, x1 * P - 1, (H - 1) * P - 1, Gr.shade(CAB, 0.96), "matte", 124)
    for hx in (7.25, 8.75):                                                        # 拉手（竖条）
        _fill(img, hx * P - 1, 5.5 * P, hx * P + 1, 8.5 * P, CHROME, "chrome", 150)
    if main:
        _fill(img, 2.5 * P, 2.5 * P, 6.25 * P, 4.0 * P, (40, 40, 44), "black_metal", 140)   # 铭牌
        Gr.text(img, "GL-70", 4.375, 2.85, (220, 210, 170))
    else:
        for k in range(6):                                                         # 百叶
            y = (2.5 + k * 1.5) * P
            _fill(img, 2.5 * P, y, 6.25 * P, y + 3, (60, 58, 54), "matte", 100)
            _fill(img, 2.5 * P, y + 3, 6.25 * P, y + 4, Gr.shade(CAB, 1.1), "matte", 132)
    return img


def _cab_side():
    return Gr.face(14, 14, lambda i, j: (CAB_DARK if j in (0, 27) else CAB, "matte", 120 if j in (0, 27) else 128))


def _deck_top():
    """台面板顶面（16 × 15 单位，每格一张）：深灰哑光金属，前沿一道镀铬饰边。"""
    img = Gr.face(16, 15, lambda i, j: (Gr.shade(DECK, 1.15) if j == 0 else DECK, "black_metal", 124 if j == 0 else 128))
    _fill(img, 0, 0, 16 * Gr.PX, 2, CHROME, "chrome", 140)
    return img


def _deck_edge():
    return Gr.face(16, 1, lambda i, j: (CHROME, "chrome", 136))


def _rack_front():
    """电子机架正面（13 × 13 单位，u 从观众左边数 = 15 − x）：品牌、两只电平表（米黄表面 + 红区 + 指针）、
    四颗进度灯的灯座（灯本身是 multipart 部件）和标号、一排小旋钮记号。"""
    W, H = RACK[1] - RACK[0], RACK_H
    P = Gr.PX
    img = Gr.face(W, H, lambda i, j: (RACK_FACE, "black_metal", 128))
    _fill(img, 0, 0, W * P, 1, Gr.shade(RACK_FACE, 1.15), "black_metal", 132)
    _fill(img, 0, H * P - 1, W * P, H * P, Gr.shade(RACK_FACE, 0.75), "black_metal", 112)

    def v(y):                                   # 整套 y → 贴图行（顶在上）
        return (RACK_TOP - y) * P

    def u(x):
        return (RACK[1] - x) * P
    Gr.text(img, BRAND, 5.0, 0.6, INK)                 # 左上品牌，右上型号（u 单位，从观众左边数）
    Gr.text(img, MODEL, 11.0, 0.6, (240, 200, 90))
    for x0, x1 in ((13.5, 9.0), (7.5, 3.0)):     # 两只电平表（x 从大到小 = 观众从左到右）
        a, b = u(x0), u(x1)
        top, bot = v(26.5), v(22.0)
        _fill(img, a - 1, top - 1, b + 1, bot + 1, WELL, "plastic", 110)
        _fill(img, a, top, b, bot, VU_FACE, "glass", 124)
        cx, cy, r = (a + b) / 2, bot + 6, (b - a) * 0.55
        px, cv = img.load(), img.info["pbr"]
        for k in range(26):                     # 刻度弧：右边一段红
            t = math.radians(-50 + k * 4)
            x, y = int(cx + r * math.sin(t)), int(cy - r * math.cos(t))
            if a <= x < b and top <= y < bot:
                px[x, y] = tuple(VU_RED if k >= 19 else (40, 36, 30)) + (255,)
                cv.set(x, y, "glass", 130)
        for s in range(int(r) - 2):             # 指针（停在 −7 dB 附近）
            t = math.radians(-22)
            x, y = int(cx + s * math.sin(t)), int(cy - s * math.cos(t))
            if a <= x < b and top <= y < bot:
                px[x, y] = (20, 20, 20, 255)
                cv.set(x, y, "plastic", 140)
        _fill(img, a, bot - 3, b, bot, Gr.shade(VU_FACE, 0.85), "glass", 122)
    for k, cx in enumerate(LAMP_X):             # 进度灯座 + 标号 1–4
        _fill(img, u(cx + 0.75), v(LAMP_Y[1] + 0.25), u(cx - 0.75), v(LAMP_Y[0] - 0.25), WELL, "plastic", 108)
        Gr.text(img, str(k + 1), RACK[1] - cx, RACK_TOP - 21.6, INK)
    Gr.text(img, "CUT", RACK[1] - 9.25, RACK_TOP - 19.1, (200, 200, 196))
    for cx in (13.5, 11.0, 6.0, 3.5):           # 一排小旋钮的刻度点
        Gr.mark(img, RACK[1] - cx, RACK_TOP - 17.0, 1, 1, INK)
    return img


def _rack_top():
    """机架顶面：散热百叶（横缝）。"""
    W, D = RACK[1] - RACK[0], RACK[3] - RACK[2]
    return Gr.face(W, D, lambda i, j: ((70, 72, 78) if j % 3 == 1 and 1 <= i < int(W * 2) - 1 else RACK_SIDE, "black_metal",
                                       110 if j % 3 == 1 else 126))


def _platter_top():
    """唱盘顶面（13 × 13）：黑色真空吸盘面，一圈圈吸气孔（点），中心轴。"""
    T = _turntable()
    d = PLATTER_D
    img = Gr.face(d, d, lambda i, j: (MAT, "rubber", 128) if T._inside(d, i, j) else None)
    px, cv = img.load(), img.info["pbr"]
    c = d / 2 * Gr.PX
    for r in range(10, int(c) - 2, 7):          # 吸气孔：同心圆上每隔一段一个点
        n = max(6, int(2 * math.pi * r / 6))
        for k in range(n):
            t = 2 * math.pi * k / n
            x, y = int(c + r * math.cos(t)), int(c + r * math.sin(t))
            if px[x, y][3]:
                px[x, y] = (70, 70, 74, 255)
                cv.set(x, y, "rubber", 110)
    T._disc_px(img, c, c, 2, CHROME, "chrome", 160)
    return img


def _platter_side():
    return Gr.face(16, PLATTER_H, lambda i, j: (CHROME, "chrome", 132))


def _disc_top():
    """漆盘顶面（11.5 × 11.5）：黑亮漆，外沿 1 像素露出铝芯（沿台阶走），外圈一道已刻好的细纹带。"""
    T = _turntable()
    d = DISC_D
    img = Gr.face(d, d, lambda i, j: (LACQUER, "gloss", 128) if T._inside(d, i, j) else None)
    c = d / 2 * Gr.PX
    R = int(c)
    for r in range(R - 8, R - 2, 2):            # 已刻的外圈细纹
        T._disc_px(img, c, c, r + 1, (34, 34, 40), "gloss", 124, ring=r)
    T._outline(img, d, ALU, "chrome", 136)
    return img


def _spin_top():
    """转的那一层（DISC_D × DISC_D，外面透明）：中心镀铬压片 + 两道不对称的漆面反光，都离台阶外沿至少半格，
    转到任何角度都碰不到外沿（同唱机"只转标签纹路"的做法）。"""
    d = DISC_D
    img = Gr.face(d, d, lambda i, j: None)
    px, cv = img.load(), img.info["pbr"]
    c = d / 2 * Gr.PX
    lim = (d / 2 - 0.5) * Gr.PX
    hub = LABEL_R * Gr.PX
    for y in range(int(2 * c)):
        for x in range(int(2 * c)):
            dx, dy = x + 0.5 - c, y + 0.5 - c
            dist = math.hypot(dx, dy)
            if dist > lim:
                continue
            if dist <= hub:
                rgb = Gr.shade(CHROME, 0.8) if dist > hub - 1.5 else CHROME
                if dist < 1.5:
                    rgb = (20, 20, 22)             # 轴孔
                if -hub + 3 <= dx <= -hub + 6 and abs(dy) <= 1:
                    rgb = (60, 60, 64)             # 压片上的一道刻痕（看得出在转）
                px[x, y] = tuple(rgb) + (255,)
                cv.set(x, y, "chrome", 150)
                continue
            ang = math.degrees(math.atan2(dy, dx))
            for centre, width, k in ((-90, 14, 1.0), (40, 8, 0.6)):   # 一宽一窄两道反光（不对称）
                off = (ang - centre + 180) % 360 - 180
                if abs(off) <= width and dist > hub + 3:
                    t = 1 - abs(off) / width
                    rgb = tuple(int(a + (b - a) * t * k) for a, b in zip(LACQUER, LACQUER_SHEEN))
                    px[x, y] = rgb + (255,)
                    cv.set(x, y, "gloss", 132)
                    break
    return img


# ------------------------------------------------------------------ 几何
def _cabinet():
    els = []
    z0, z1 = CAB_Z
    for x0, main in ((0.0, True), (-16.0, False)):
        x1 = x0 + 16
        els.append(Gr.box(x0, 0, z0 + 1, x1, KICK_H, z1 - 1, _all("kick"), name="kick"))
        faces = {"north": ("cab_front_main" if main else "cab_front", [0, 0, 16, 14]), "south": ("cab_side", [0, 0, 14, 14]),
                 "down": "cab_side"}
        faces["east" if main else "west"] = ("cab_side", [0, 0, 14, 14])     # 外侧：主格 +x，右边那格 −x
        els.append(Gr.box(x0, KICK_H, z0, x1, DECK_Y - 1, z1, faces, name="cabinet"))
        d0, d1 = DECK_Z
        deck = {"up": ("deck_top", [0, 0, 16, d1 - d0]), "north": ("deck_edge", [0, 0, 16, 1]),
                "south": ("deck_edge", [0, 0, 16, 1]), "down": "deck_side"}
        deck["east" if main else "west"] = ("deck_edge", [0, 0, d1 - d0, 1])
        els.append(Gr.box(x0, DECK_Y - 1, d0, x1, DECK_Y, d1, deck, name="deck"))
    return els


def _lathe():
    els = []
    cx, _, cz = PLATTER_CENTER
    # 唱盘底下的轴承座（唱盘本身是 BER 画的部件）
    els.append(_raw(cx - 1.0, DECK_Y, cz - 1.0, cx + 1.0, DECK_Y + BEARING_H, cz + 1.0, _all("chrome", SIDES4 + ("up",)),
                    name="bearing"))
    # 导轨（丝杠罩）+ 前面一根镀铬丝杠 + 两端的支座
    x0, x1, rz0, rz1 = RAIL
    els.append(Gr.box(x0, DECK_Y, rz0, x1, DECK_Y + RAIL_H, rz1,
                      {"north": ("rail_front", [0, 0, x1 - x0, RAIL_H]), "up": ("rail_top", [0, 0, x1 - x0, rz1 - rz0]),
                       "south": "rack_side", "east": "rack_side", "west": "rack_side"}, name="rail"))
    els.append(_raw(x0 + 0.5, DECK_Y + 0.75, rz0 - 0.25, x1 - 0.5, DECK_Y + 1.25, rz0, _all("chrome", ("north", "up", "down")),
                    name="lead_screw"))
    # 右前角的小控制盒（深度、螺距两个旋钮）
    els.append(Gr.box(-16.0, DECK_Y, 1.0, -14.5, DECK_Y + 1.5, 4.0, {"north": "rack_side", "up": ("pod_top", [0, 0, 1.5, 3]),
                                                                      "east": "rack_side", "west": "rack_side"}, name="pod"))
    # 电子机架（主格上面）
    rx0, rx1, rz0, rz1 = RACK
    W = rx1 - rx0
    els.append(Gr.box(rx0, DECK_Y, rz0, rx1, RACK_TOP, rz1,
                      {"north": ("rack_front", [0, 0, W, RACK_H]), "up": ("rack_top", [0, 0, W, rz1 - rz0]),
                       "south": "rack_side", "east": "rack_side", "west": "rack_side"}, name="rack"))
    for kx in (13.5, 11.0, 6.0, 3.5):            # 一排小旋钮（凸出面板）
        els.append(Gr.box(kx - 0.5, 17.5, rz0 - 0.5, kx + 0.5, 18.5, rz0, _all("knob", SIDES4 + ("up", "down")), name="knob"))
    bx0, bx1, bz0, bz1 = BEACON                  # 刻录灯的底座（灯罩是 multipart 部件）
    els.append(Gr.box(bx0 - 0.5, RACK_TOP, bz0 - 0.5, bx1 + 0.5, RACK_TOP + 0.5, bz1 + 0.5, _all("chrome", SIDES4 + ("up",)),
                      name="beacon_base"))
    return els


def set_elements():
    """整套的静态几何（整套坐标系）：机柜、台面、轴承座、导轨、电子机架。唱盘、漆盘、刻纹头、灯是部件。"""
    return _cabinet() + _lathe()


def set_textures():
    return {
        "kick": Gr.flat((40, 40, 42), "matte", edge=False),
        "cab_front_main": _cab_front(True),
        "cab_front": _cab_front(False),
        "cab_side": _cab_side(),
        "deck_top": _deck_top(),
        "deck_edge": _deck_edge(),
        "deck_side": Gr.flat(DECK, "black_metal", edge=False),
        "chrome": Gr.flat(CHROME, "chrome", edge=False),
        "rail_front": Gr.face(16, RAIL_H, lambda i, j: ((34, 34, 38) if j == 1 else Gr.shade(DECK, 1.3), "black_metal", 110 if j == 1 else 128)),
        "rail_top": Gr.face(16, 2, lambda i, j: (Gr.shade(DECK, 1.3), "black_metal", 128)),
        "rack_front": _rack_front(),
        "rack_top": _rack_top(),
        "rack_side": Gr.flat(RACK_SIDE, "black_metal"),
        "knob": Gr.flat((30, 30, 32), "plastic", edge=False),
        "pod_top": Gr.face(1.5, 3, lambda i, j: ((30, 30, 32) if j in (1, 4) and i in (1,) else RACK_SIDE, "black_metal", 128)),
    }


# ------------------------------------------------------------------ 部件（BER 画的会动的部分 + multipart 的灯）
def _platter_part():
    els = _round(PLATTER_D, 0, PLATTER_H, "mat", "side", "platter")
    Gr.write_part("lathe_platter", els, {"mat": _platter_top(), "side": _platter_side()})


def _disc_part():
    """刻录时躺在唱盘上的漆盘：坐标以唱盘中心为原点。"""
    els = _round(DISC_D, PLATTER_H, PLATTER_H + DISC_H, "top", "rim", "lacquer")
    Gr.write_part("lathe_disc", els, {"top": _disc_top(), "rim": Gr.flat(ALU, "chrome", 16, 1, edge=False)})


def _spin_part():
    """转的那一层：一张平面，只有顶面，贴在漆盘上方 0.05。"""
    r = DISC_D / 2
    y = PLATTER_H + DISC_H + 0.05
    els = [_raw(-r, y, -r, r, y, r, {"up": ("spin", [0, 0, _num(DISC_D), _num(DISC_D)])}, name="spin")]
    Gr.write_part("lathe_spin", els, {"spin": _spin_top()})


def _head_part():
    """刻纹头（坐标以针尖为原点）：骑在导轨上的滑座、朝前伸到唱盘上方的悬臂、刻纹头本体和红宝石刻针，
    旁边一支朝下看针尖的显微镜（刻纹车床最好认的样子）。"""
    rail_top = DECK_Y + RAIL_H - TIP_Y           # 导轨顶面相对针尖的高度
    rz0 = RAIL[2] - PLATTER_CENTER[2]            # 导轨前沿相对针尖的 z
    rz1 = RAIL[3] - PLATTER_CENTER[2]
    dark = _all("dark")
    chrome = _all("chrome")
    els = [
        _raw(-1.5, rail_top - 0.25, rz0 - 0.5, 1.5, rail_top + 2.0, rz1, dark, name="carriage"),
        _raw(-1.25, rail_top + 2.0, rz0, 1.25, rail_top + 2.25, rz1 - 0.5, chrome, name="carriage_cap"),
        _raw(-0.5, 2.0, 1.0, 0.5, 2.75, rz0 - 0.5, chrome, name="arm"),
        _raw(-1.0, 0.5, -1.25, 1.0, 2.75, 1.25, {**dark, "north": "head_front"}, name="cutter"),
        _raw(-0.75, 2.75, -0.75, 0.75, 3.25, 0.75, chrome, name="cutter_cap"),
        _raw(-0.25, 0.0, -0.25, 0.25, 0.5, 0.25, _all("stylus", SIDES4 + ("down",)), name="stylus"),
        # 显微镜：观众右手边（−x）一根立柱，顶上斜着的镜筒，下端物镜对着针尖
        _raw(-2.25, 0.75, 0.5, -1.75, 5.0, 1.0, chrome, name="scope_post"),
        _raw(-2.5, 4.0, -1.0, -1.5, 7.0, 0.0, dark, name="scope_tube",
             rotation={"origin": [-2.0, 4.0, -0.5], "axis": "x", "angle": 22.5}),
        _raw(-2.375, 7.0, -0.875, -1.625, 7.5, -0.125, chrome, name="eyepiece",
             rotation={"origin": [-2.0, 4.0, -0.5], "axis": "x", "angle": 22.5}),
    ]
    head_front = Gr.face(2, 2.25, lambda i, j: ((40, 40, 44), "black_metal", 128))
    Gr.text(head_front, "GW", 1.0, 0.6, (230, 200, 90))
    Gr.write_part("lathe_head", els, {"dark": Gr.flat((44, 44, 48), "black_metal", edge=False),
                                      "chrome": Gr.flat(CHROME, "chrome", edge=False),
                                      "stylus": Gr.flat(STYLUS, "glass", edge=False), "head_front": head_front})


def _lamp(name, box, rgb_on, rgb_off, on):
    """multipart 叠加的灯（主格坐标）：亮的稍大一圈（0.05），盖住灭的那颗；亮的带 neoforge_data，_s 的 alpha 是自发光 200。"""
    x0, y0, z0, x1, y1, z1 = box
    faces = _all("lamp", SIDES4 + ("up",))
    e = _raw(x0, y0, z0, x1, y1, z1, faces, name=name, emissive=on)
    if on:
        e["from"] = [_num(v - 0.05) for v in e["from"]]
        e["to"] = [_num(v + 0.05) for v in e["to"]]
    tex = Gr.flat(rgb_on, "led_on", edge=False) if on else Gr.flat(rgb_off, "glass", edge=False)
    return [e], {"lamp": tex}


def _lamp_parts():
    bx0, bx1, bz0, bz1 = BEACON
    beacon = (bx0, RACK_TOP + 0.5, bz0, bx1, RACK_TOP + 0.5 + BEACON_H, bz1)
    for on in (True, False):
        Gr.write_part(f"lathe_active_{'on' if on else 'off'}", *_lamp("cut_lamp", beacon, CUT_ON, CUT_OFF, on))
        for k, cx in enumerate(LAMP_X):
            box = (cx - 0.5, LAMP_Y[0], RACK[2] - 0.5, cx + 0.5, LAMP_Y[1], RACK[2])
            Gr.write_part(f"lathe_progress_{k}_{'on' if on else 'off'}", *_lamp(f"progress_{k}", box, PROG_ON, PROG_OFF, on))


def _parts():
    _platter_part()
    _disc_part()
    _spin_part()
    _head_part()
    _lamp_parts()


def lamp_conditions():
    """multipart 的灯：刻录灯按 active；进度灯 i 在 progress > i 时亮（"|" 是 multipart 的"或"）。"""
    out = [({"active": True}, "part/lathe_active_on"), ({"active": False}, "part/lathe_active_off")]
    for i in range(4):
        out.append(({"progress": "|".join(str(p) for p in range(i + 1, 5))}, f"part/lathe_progress_{i}_on"))
        out.append(({"progress": "|".join(str(p) for p in range(0, i + 1))}, f"part/lathe_progress_{i}_off"))
    return out


def parts_data():
    return {"frame": "north-facing set coordinates in 1/16 block; main cell (left cabinet) x 0..16, the right cell x -16..0, "
                     "the lathe deck at y 16",
            "platterCenter": list(PLATTER_CENTER), "headFrom": list(HEAD_FROM), "headTo": list(HEAD_TO),
            "head": "the stylus tip moves on the straight line headFrom -> headTo, position = progress / 4"}


def _parts_json():
    path = os.path.join(Gr.ASSETS, "riffcraft_parts", BURNER_ID + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(parts_data(), fh, indent=1)


# ------------------------------------------------------------------ 界面面板（§18：和录音台同一套紧凑像素风格，models/guipanel.py）
# 248 × 150 GUI 像素（1 贴图像素 = 1 GUI 像素），机架面板的浅灰：
#   顶上：GROOVEWELL GL-70 铭牌、关闭键；状态液晶窗。
#   左：文件列表（绿色液晶窗）。右：主手唱片窗、16 个标签颜色色块（两排，§19）、选中文件的信息窗、问题列表窗。
#   底部：10 颗进度灯 + 3 位百分比数码管；"导出""导入"两个实物按键。
# 会变的东西（文字、色块颜色、灯、数字）由 Java 端画在这些 rect 上；名字和 Java 的 DiscBurnerLayout 一致。

PANEL_W, PANEL_H = 248, 150
PANEL_INK = (34, 34, 38)                 # 浅灰面板上的深色丝印
LCD_GLASS = (18, 30, 22)
READOUT = (24, 26, 30)                   # 信息 / 问题窗：深灰玻璃（白字、琥珀字）
SEG_GLASS = (34, 12, 10)
KEY_GREY = (70, 72, 78)
KEY_EXPORT = (190, 36, 32)
KEY_IMPORT = (40, 92, 170)
EXPORT_GLYPH = ["00100", "01110", "10101", "00100", "00100", "00000", "11111"]   # 向上箭头 + 底线 = 存出去
IMPORT_GLYPH = ["00100", "00100", "10101", "01110", "00100", "00000", "11111"]   # 向下箭头 + 底线 = 收进来


def panel_texture():
    from models import guipanel as GP
    import gen_desk as D
    P = GP.Panel(PANEL_W, PANEL_H, RACK_FACE)
    put = P.put
    w = P.text(BRAND, 4, 4, PANEL_INK)
    P.text(MODEL, 4 + w + 3, 4, (200, 40, 32))
    P.key(put("done", (232, 2, 244, 14)), KEY_GREY, D.GLYPH["x"])
    P.window(put("status", (4, 17, 244, 29)), LCD_GLASS)
    P.window(put("list", (4, 32, 124, 124)), LCD_GLASS)
    P.window(put("disc", (128, 32, 244, 44)), LCD_GLASS)
    for k in range(16):
        x0, y0 = 129 + (k % 8) * 14, 47 + (k // 8) * 9
        r = put(f"swatch{k}", (x0, y0, x0 + 12, y0 + 7))
        P.well(*r, (60, 60, 64))
    P.window(put("info", (128, 66, 244, 88)), READOUT)
    P.window(put("problems", (128, 90, 244, 124)), READOUT)
    # 底排：进度灯、百分比、两个大键
    prog = put("progress", (4, 130, 96, 142))
    P.well(*prog, (40, 40, 44))
    for k in range(10):
        lx = prog[0] + 2 + 9 * k
        P.led_socket((lx, 133, lx + 6, 139), (70, 52, 18))
    pct = put("percent", (99, 130, 123, 142))
    P.window(pct, SEG_GLASS, glare=False)
    P.glyph(["11001", "11010", "00100", "01011", "10011"], 127, 136, PANEL_INK)   # %
    for name, r, rgb, g, label in (("export", (140, 129, 190, 145), KEY_EXPORT, EXPORT_GLYPH, "EXPORT"),
                                   ("import", (194, 129, 244, 145), KEY_IMPORT, IMPORT_GLYPH, "IMPORT")):
        P.key(put(name, r), rgb, g, glyph_dx=-16)
        P.text(label, (r[0] + r[2]) / 2 + 5, (r[1] + r[3]) / 2 - 2, (240, 236, 226), center=True)
    return P


def panel():
    P = panel_texture()
    P.write(Gr.ASSETS, Gr.MOD, BURNER_ID)


ITEM_DISPLAY = {     # 物品显示整套（2 × 2 格），同录音台
    "gui": {"rotation": [30, 225, 0], "translation": [0, -1, 0], "scale": [0.32, 0.32, 0.32]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.12, 0.12, 0.12]},
    "fixed": {"rotation": [0, 180, 0], "translation": [0, -1, 0], "scale": [0.3, 0.3, 0.3]},
    "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2, 0], "scale": [0.18, 0.18, 0.18]},
    "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 0, 0], "scale": [0.2, 0.2, 0.2]},
    "firstperson_lefthand": {"rotation": [0, 225, 0], "translation": [0, 0, 0], "scale": [0.2, 0.2, 0.2]},
}


def lathe():
    els, tex = set_elements(), set_textures()
    Gr.write_multiblock(BURNER_ID, Gr.SHAPES["BURNER"], els, tex, parts=lamp_conditions())
    _parts()
    _parts_json()
    panel()
    # 物品：整套居中（x 往 +8 挪，整套 −16…16 → −8…24，在模型允许的 −16…32 里）
    refs = {k: v if isinstance(v, str) else Gr.write_texture(v) for k, v in tex.items()}
    Gr.write_model(f"item/{BURNER_ID}", [Gr._translate(e, (8, 0, 0)) for e in els], refs,
                   {"parent": "minecraft:block/block", "display": ITEM_DISPLAY})


# ------------------------------------------------------------------ 审美关卡预览（tools/preview_sets.py burner）
def _register_preview():
    import preview_sets as PS
    shape = Gr.SHAPES["BURNER"]

    def head(t):
        return PS.pose(tuple(a + (b - a) * t for a, b in zip(HEAD_FROM, HEAD_TO)))
    lamps_off = {"active": False, "progress": 0}
    idle = [("lathe_platter", PS.pose(PLATTER_CENTER)), ("lathe_head", head(0))]
    cutting = [("lathe_platter", PS.pose(PLATTER_CENTER)), ("lathe_disc", PS.pose(PLATTER_CENTER)),
               ("lathe_spin", PS.pose(PLATTER_CENTER, yaw=-30)), ("lathe_head", head(0.5))]
    done = [("lathe_platter", PS.pose(PLATTER_CENTER)), ("lathe_disc", PS.pose(PLATTER_CENTER)),
            ("lathe_spin", PS.pose(PLATTER_CENTER, yaw=-75)), ("lathe_head", head(1))]
    scenes = [{"name": n, "block": BURNER_ID, "shape": shape, "state": st, "parts": parts}
              for n, st, parts in (("idle", lamps_off, idle),
                                   ("exporting", {"active": True, "progress": 2}, cutting),
                                   ("done", {"active": True, "progress": 4}, done))]
    far = {"scenes": ["idle", "exporting", "done"], "distance": 8}
    # 比例对照：观众右手边放录音台整套（2 × 2），再往右放唱机（1 × 2）
    desk = [(f"riffcraft:block/recording_desk_cell{i}", PS.place(tuple(o + d for o, d in zip(Gr.cell_origin(c), (-40, 0, 0)))))
            for i, c in enumerate(Gr.SHAPES["DESK"])]
    player = [(f"riffcraft:block/record_player_cell{i}", PS.place(tuple(o + d for o, d in zip(Gr.cell_origin(c), (-76, 0, 0)))))
              for i, c in enumerate(Gr.SHAPES["RECORD_PLAYER"])]
    PS.register("burner", {"kind": "blocks", "scenes": scenes, "compare": desk + player, "far": far})


_register_preview()


if __name__ == "__main__":
    import gen_gear
    sys.exit(gen_gear.main())
