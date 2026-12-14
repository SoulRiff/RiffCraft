#!/usr/bin/env python3
"""
唱机整套摆设（J3 §16 / §18，1 宽 × 2 高）：直驱黑胶唱机（致敬名 "SPINWELL SW-12"）放在 1 格高的 Hi-Fi 柜上。
与其他设备同一套（tools/models/gear.py：0.5 单位一格的格子层 → 细分质感 → _n/_s 贴图），不手画。
由 gen_gear.main() 调用（它会先清空 gear/gen 贴图目录，所以唱机必须跟着它一起重新生成）：
    python3 tools/gen_gear.py
审美关卡预览：python3 tools/preview_sets.py record_player --out docs/preview

比例（§18 / 构建者决定 11）：家具按真实高度（1 格 = 1 m），器材按放大倍数。
唱机的倍数 MM_PER_UNIT = 453 / 16 ≈ 28.3 mm/单位（约 2.26 倍），让唱机本体正好 1 格宽；和录音台的 26.2 mm/单位接近。

唱机（直驱 DJ 唱机，尺寸只用公开的规格文字，没有下载或描摹任何图片）：
- Technics SL-1200MK2 规格（HiFi-Wiki 规格表）：外形 453 × 162 × 360 mm（W × H × D）；唱盘直径 332 mm；
  唱臂有效长度 230 mm（转轴到针尖），超距（overhang）15 mm。
  https://hifi-wiki.com/index.php/Technics_SL-1200MK2
  换算：宽 453 → 16 单位；深 360 → 12.7 → 12.5 单位；唱盘 332 → 11.7 → 11.5 单位；12 英寸唱片 302 mm → 10.7 → 10.5 单位；
  唱臂 230 → 8.1 → 8 单位；转轴到唱盘中心 = 230 − 15 = 215 mm → 7.6 单位（取格子上最近的 7.75）。
- 规格高 162 mm 含防尘盖；不做防尘盖（会挡住唱盘），底座 3 单位 + 脚 0.5 单位（约 100 mm）：构建者取值。
- 唱盘的位置（左边、前后居中，四周约 0.5 单位）、唱臂在右后方、启停键在左前角、33/45 转速键在前沿、
  右前方的变速推子：按直驱唱机常见布局，构建者取值。唱片厚度画 0.25 单位（真实 2 mm 放大后不到 0.1，画 0.5 太厚）。

Hi-Fi 柜（家具，按真实高度）：
- §18 规定做满 1 格（1 m，落地式音响柜常见高度 0.9–1.1 m）；宽 1 格、深 14.5 单位（放得下唱机 12.5 单位的深度）：构建者取值，
  没有用某一款机柜的规格。
- 胡桃木中古风：四条短腿、左边（观众看）是放唱片的开格，唱片按唱机同一倍数（10.5 单位高）书脊朝外竖放；右边一扇
  竖条纹木门、黄铜拉手：构建者取值。

名字是致敬名 "SPINWELL SW-12"，不用任何真实品牌、型号或 logo。
整套坐标系（tools/models/gear.py 的约定）：朝北、主格（Hi-Fi 柜）x 0…16、y 0…16，唱机本体在上一格 y 16…32；
+x 是观众的左手边，所以贴图 u = 16 − x。
"""
import json
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import gear as Gr  # noqa: E402

PLAYER_ID = "record_player"
MM_PER_UNIT = 453 / 16                # 唱机宽 453 mm → 16 单位
REAL_MM = {"width": 453, "height": 162, "depth": 360, "platter": 332, "record": 302, "arm": 230, "overhang": 15}
BRAND = "SPINWELL"
MODEL = "SW-12"
ALL6 = ("north", "south", "east", "west", "up", "down")

# ------------------------------------------------------------------ 尺寸（整套坐标，单位 1/16 格）
CAB_TOP = 16                          # Hi-Fi 柜做满 1 格
CAB_Z = (1.0, 15.5)                   # 柜体前后
LEG_H = 2.5                           # 中古风短腿
SHELF = (8.5, 15.0)                   # 唱片开格的 x 范围（观众左手边）
RECORD_Z0 = 3.0                       # 唱片书脊离柜门 2 单位（开格的深度感）

PLINTH = (0.0, 16.0, 1.5, 14.0)       # 唱机底座 x0, x1, z0, z1（宽 16、深 12.5）
FOOT_H = 0.5
PLINTH_Y = (CAB_TOP + FOOT_H, CAB_TOP + FOOT_H + 3.0)
DECK = PLINTH_Y[1]                    # 底座顶面 19.5

PLATTER_D = 11.5
RECORD_D = 10.5
PLATTER_CENTER = (9.75, DECK, 7.75)   # 唱盘中心（底座顶面上）；直径 23 个半格，中心落在 0.25
PLATTER_H = 1.0                       # 唱盘 + 胶垫
RECORD_H = 0.25
ARM_PIVOT = (2.5, DECK, 10.5)         # 唱臂转轴（右后方）
ARM_LEN = 8.0                         # 转轴到针尖
ARM_REST_DEG = 0.0                    # 静止：唱臂朝前（−z）搁在臂架上
GROOVE_START = RECORD_D / 2 - 0.25    # 放下唱臂时针尖离中心多远（唱片最外圈的引入纹）

# 控件（x 范围、z 范围；顶面以上的高度）
START_KEY = (14.5, 15.5, 2.0, 3.5)
SPEED_KEYS = {"33": (12.0, 13.0, 1.5, 2.0), "45": (10.5, 11.5, 1.5, 2.0)}
POWER_LAMP = (15.0, 16.0, 4.0, 5.0)   # 左前角的频闪灯（直驱唱机照亮唱盘侧面频闪点的那盏），兼电源灯
PITCH = (0.5, 1.5, 2.0, 6.5)          # 变速推子槽
ARM_REST = (2.0, 3.0, 2.5, 3.5)       # 臂架

# ------------------------------------------------------------------ 颜色
WALNUT = (112, 74, 46)
WALNUT_GRAIN = (98, 64, 40)
WALNUT_DARK = (78, 50, 32)
BRASS = (204, 162, 74)
SPINES = [(178, 52, 44), (226, 200, 140), (40, 70, 120), (232, 232, 226), (34, 34, 36), (210, 120, 40), (70, 120, 80),
          (150, 40, 90), (200, 190, 60), (60, 140, 170), (120, 90, 70), (230, 150, 150)]
SILVER = (176, 178, 182)
PLINTH_SIDE = (34, 34, 36)
INK = (226, 226, 220)
PLATTER_SIDE = (196, 198, 202)
STROBE = (46, 46, 50)
MAT = (26, 26, 28)
MAT_RIB = (40, 40, 42)
VINYL = (20, 20, 22)
GROOVE = (38, 38, 42)
LABEL = (206, 44, 44)                 # 与母带唱片物品的红标签同色（gen_accessories.DISCS["master_disc"]）
LABEL_DARK = (146, 26, 26)
GOLD = (226, 170, 48)                 # 与物品的金边同色
CHROME = (210, 212, 216)
ARM_BLACK = (30, 30, 32)
LAMP_ON = (255, 110, 52)               # 频闪灯的暖橙红
LAMP_OFF = (70, 26, 18)


def _num(v):
    return Gr._num(v)


def _raw(x0, y0, z0, x1, y1, z1, faces, name=None, emissive=False, rotation=None):
    """和 Gr.box 一样，但不吸附 0.5 格（唱片厚度、唱臂这种居中在转轴上的细件）。"""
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


# ------------------------------------------------------------------ 圆（唱盘、唱片）：0.5 格的台阶圆
def circle_rows(d):
    """直径 d 单位的台阶圆：返回 [(z0, z1, x0, x1)]（相对圆心，单位），同样宽度的相邻行合成一个盒子。"""
    n = int(round(d * 2))
    r = d / 2
    rows = []
    for j in range(n):
        zc = -r + (j + 0.5) * 0.5
        cells = [i for i in range(n) if (-r + (i + 0.5) * 0.5) ** 2 + zc ** 2 <= (r + 0.08) ** 2]
        x0, x1 = -r + cells[0] * 0.5, -r + (cells[-1] + 1) * 0.5
        z0 = -r + j * 0.5
        if rows and rows[-1][2:] == (x0, x1):
            rows[-1] = (rows[-1][0], z0 + 0.5, x0, x1)
        else:
            rows.append((z0, z0 + 0.5, x0, x1))
    return rows


def _inside(d, i, j):
    """贴图格子 (i, j)（0.5 单位一格，从圆的外接方形左上角数）在不在台阶圆里（与 circle_rows 同一条规则）。"""
    r = d / 2
    return (-r + (i + 0.5) * 0.5) ** 2 + (-r + (j + 0.5) * 0.5) ** 2 <= (r + 0.08) ** 2


def _disc_px(img, cx, cy, r, rgb, mat, h, ring=None):
    """细节层上的实心圆（ring = 内半径时只画圆环）。"""
    px, cv = img.load(), img.info["pbr"]
    for y in range(int(cy - r) - 1, int(cy + r) + 2):
        for x in range(int(cx - r) - 1, int(cx + r) + 2):
            dd = (x + 0.5 - cx) ** 2 + (y + 0.5 - cy) ** 2
            if dd <= r * r and (ring is None or dd > ring * ring) and 0 <= x < img.width and 0 <= y < img.height and px[x, y][3]:
                px[x, y] = tuple(rgb) + (255,)
                cv.set(x, y, mat, h)


def _round(center, d, y0, y1, top, side, name, raw=False):
    """台阶圆柱：每行一个盒子；顶面 uv 按位置取自同一张 d × d 的顶面贴图，侧面用 side 贴图。"""
    cx, _, cz = center
    r = d / 2
    els = []
    for z0, z1, x0, x1 in circle_rows(d):
        faces = {"up": (top, [x0 + r, z0 + r, x1 + r, z1 + r]), "down": (top, [x0 + r, z0 + r, x1 + r, z1 + r])}
        h = y1 - y0
        for f, w in (("north", x1 - x0), ("south", x1 - x0), ("east", z1 - z0), ("west", z1 - z0)):
            faces[f] = (side, [0, 0, _num(w), _num(h)])
        els.append(_raw(cx + x0, y0, cz + z0, cx + x1, y1, cz + z1, faces, name=name))
    return els


# ------------------------------------------------------------------ 贴图
def _walnut(w, h):
    return Gr.face(w, h, lambda i, j: (WALNUT_GRAIN if i % 3 == 1 else WALNUT, "wood", 128))


def _walnut_edge(w, h):
    return Gr.face(w, h, lambda i, j: (WALNUT_DARK if j == 0 else WALNUT, "wood", 120 if j == 0 else 128))


def _door():
    """右边的柜门（6.5 × 11.5 单位）：竖条纹木门（每 1 单位一道暗缝），四周一圈框。"""
    W, H = SHELF[0] - 1 - 1, CAB_TOP - 1 - (LEG_H + 1)
    cw, ch = int(W * 2), int(H * 2)

    def paint(i, j):
        if i in (0, cw - 1) or j in (0, ch - 1):
            return (WALNUT_DARK, "wood", 116)
        if i % 2 == 1:
            return (Gr.shade(WALNUT, 0.82), "wood", 118)
        return (WALNUT, "wood", 130)
    return Gr.face(W, H, paint)


def _spines():
    """唱片书脊（开格里竖放的一排唱片，正面看过去）：每张 2 像素宽，颜色轮着来，偶尔一张略矮、顶上一道白字条。"""
    W, H = SHELF[1] - SHELF[0], 10.5
    img = Gr.face(W, H, lambda i, j: (SPINES[0], "plastic", 128))
    px, cv = img.load(), img.info["pbr"]
    w, h = int(W * Gr.PX), int(H * Gr.PX)
    for x in range(w):
        k = x // 2
        rgb = SPINES[(k * 7) % len(SPINES)]
        short = (k * 5) % 9 == 0                         # 有几张唱片封套略矮一点
        for y in range(h):
            if short and y < 3:
                px[x, y] = (24, 18, 14, 255)             # 露出开格的深色背板
                cv.set(x, y, "matte", 110)
                continue
            c = Gr.shade(rgb, 0.8) if x % 2 == 1 else rgb   # 每张封套的右边一像素暗一点（分得开）
            if 10 <= y < 12 and k % 3 == 0:
                c = (236, 232, 220)                      # 书脊上的白字条
            px[x, y] = tuple(c) + (255,)
            cv.set(x, y, "plastic", 124 if x % 2 else 132)
    return img


def _plinth_top():
    """底座顶面（16 × 12.5 单位）：拉丝铝，前沿印 33 / 45，左前角电源灯旁印 POWER 的小点；u = 16 − x，v = z − z0
    （面上 rotation 180，字头朝后、从正面读）。"""
    x0, x1, z0, z1 = PLINTH
    W, D = x1 - x0, z1 - z0
    img = Gr.face(W, D, lambda i, j: (Gr.shade(SILVER, 0.9) if j == 0 or i in (0, int(W * 2) - 1) else SILVER, "black_metal", 128))
    # 变速推子刻度（推子槽两边的小横线）
    for k in range(7):
        Gr.mark(img, 16 - PITCH[0] + 0.25, PITCH[2] - z0 + 0.25 + k * 0.6, 2, 1, (60, 60, 64))
    return img


def _plinth_front():
    """底座正面（16 × 3 单位）：黑色，左边品牌、右边型号（u 从观众左边数）。"""
    W, H = PLINTH[1] - PLINTH[0], PLINTH_Y[1] - PLINTH_Y[0]
    img = Gr.face(W, H, lambda i, j: (PLINTH_SIDE, "plastic", 120 if j == int(H * 2) - 1 else 128))
    Gr.mark(img, 8, 0.25, int(15 * Gr.PX), 1, (90, 92, 98))                    # 顶边一条亮饰线
    Gr.text(img, BRAND, 4.0, 1.2, INK)
    Gr.text(img, MODEL, 13.5, 1.2, (200, 200, 196))
    return img


def _key_top(w, d, rgb, label=None):
    img = Gr.face(w, d, lambda i, j: (Gr.shade(rgb, 0.7) if i in (0, int(w * 2) - 1) or j in (0, int(d * 2) - 1) else rgb, "plastic", 140))
    if label:
        Gr.text(img, label, w / 2, 0.05, (30, 30, 32))
    return img


def _platter_side():
    """唱盘侧面：银色铝，两排频闪点（直驱唱机侧面的小凸点，转起来在频闪灯下看起来静止），点间隔 2 像素。"""
    img = Gr.face(16, PLATTER_H, lambda i, j: (PLATTER_SIDE, "chrome", 132))
    px, cv = img.load(), img.info["pbr"]
    for x in range(0, 16 * Gr.PX, 2):
        px[x, 3] = tuple(STROBE) + (255,)
        cv.set(x, 3, "black_metal", 150)
    return img


def _mat_top():
    """唱盘顶面（11.5 × 11.5）：黑色橡胶垫，同心的凸棱；中间银色轴。"""
    d = PLATTER_D
    img = Gr.face(d, d, lambda i, j: (MAT, "rubber", 128) if _inside(d, i, j) else None)
    c = d / 2 * Gr.PX
    for r in range(8, int(c) - 2, 5):
        _disc_px(img, c, c, r + 1, MAT_RIB, "rubber", 136, ring=r)
    _disc_px(img, c, c, 2, CHROME, "chrome", 160)
    return img


def _record_top():
    """唱片顶面（10.5 × 10.5）：黑胶 + 一圈圈纹路，红标签（直径约 3.5 单位，和物品配色一致）、标签外一圈暗红，中心轴孔，沿台阶外沿一圈金边。"""
    d = RECORD_D
    img = Gr.face(d, d, lambda i, j: (VINYL, "gloss", 128) if _inside(d, i, j) else None)
    c = d / 2 * Gr.PX
    R = int(c)
    for r in range(17, R - 3, 3):                                                # 纹路
        _disc_px(img, c, c, r + 1, GROOVE, "gloss", 124, ring=r)
    _disc_px(img, c, c, 14.5, VINYL, "gloss", 126)                               # 标签外的无纹区
    _disc_px(img, c, c, 14, LABEL_DARK, "plastic", 128)
    _disc_px(img, c, c, 13, LABEL, "plastic", 130)
    _disc_px(img, c, c, 8, Gr.shade(LABEL, 0.88), "plastic", 128, ring=7)        # 标签上一圈细线
    _disc_px(img, c, c, 1.5, (12, 12, 12), "plastic", 100)                       # 轴孔
    _outline(img, d, GOLD, "gold", 132)                                          # 金边：沿台阶外沿 1 像素
    return img


def _outline(img, d, rgb, mat, h):
    """沿台阶圆的外沿画 1 像素的边（跟着 0.5 格的台阶走，不画成真圆，免得台阶角上露出黑色缺口）。"""
    px, cv = img.load(), img.info["pbr"]
    q = Gr.PX // 2                                     # 每个半格多少细节像素
    n = int(round(d * 2))

    def inside(x, y):
        return 0 <= x < n * q and 0 <= y < n * q and _inside(d, x // q, y // q)
    for y in range(n * q):
        for x in range(n * q):
            if inside(x, y) and not all(inside(x + dx, y + dy) for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                px[x, y] = tuple(rgb) + (255,)
                cv.set(x, y, mat, h)


def _cabinet_textures():
    return {
        "walnut": _walnut(16, 16),
        "walnut_edge": _walnut_edge(16, 1),
        "leg": Gr.flat(WALNUT_DARK, "wood", edge=False),
        "brass": Gr.flat(BRASS, "gold", edge=False),
        "door": _door(),
        "spines": _spines(),
        "shelf_back": Gr.flat((40, 28, 20), "matte", edge=False),
    }


def _player_textures():
    return {
        "plinth_top": _plinth_top(),
        "plinth_front": _plinth_front(),
        "plinth_side": Gr.flat(PLINTH_SIDE, "plastic"),
        "rubber": Gr.flat((20, 20, 22), "rubber", edge=False),
        "key_start": _key_top(1, 1.5, (200, 202, 206)),
        "key_33": _key_top(1, 0.5, (150, 152, 156), "33"),
        "key_45": _key_top(1, 0.5, (150, 152, 156), "45"),
        "key_side": Gr.flat((90, 92, 96), "plastic", edge=False),
        "slot": Gr.flat((14, 14, 16), "plastic", edge=False),
        "chrome": Gr.flat(CHROME, "chrome", edge=False),
        "arm_black": Gr.flat(ARM_BLACK, "black_metal", edge=False),
    }


# ------------------------------------------------------------------ 几何
def _cabinet():
    walnut = {f: "walnut" for f in ALL6}
    z0, z1 = CAB_Z
    els = []
    for x0 in (1.0, 14.0):                       # 四条短腿
        for lz in (2.0, 13.5):
            els.append(Gr.box(x0, 0, lz, x0 + 1, LEG_H, lz + 1, {f: "leg" for f in ALL6}, name="leg"))
            els.append(Gr.box(x0, 0, lz, x0 + 1, 0.5, lz + 1, {f: "brass" for f in ("north", "south", "east", "west", "down")},
                              name="leg_cap"))
    y0 = LEG_H
    edge = {"north": ("walnut_edge", [0, 0, 16, 1]), "south": ("walnut_edge", [0, 0, 16, 1]),
            "east": ("walnut_edge", [0, 0, 14.5, 1]), "west": ("walnut_edge", [0, 0, 14.5, 1])}
    els.append(Gr.box(0, y0, z0, 16, y0 + 1, z1, {**walnut, **edge}, name="cab_bottom"))
    els.append(Gr.box(0, CAB_TOP - 1, z0, 16, CAB_TOP, z1, {**walnut, **edge}, name="cab_top"))
    els.append(Gr.box(15, y0 + 1, z0, 16, CAB_TOP - 1, z1, walnut, name="cab_side"))
    els.append(Gr.box(0, y0 + 1, z0, 1, CAB_TOP - 1, z1, walnut, name="cab_side"))
    els.append(Gr.box(1, y0 + 1, z1 - 0.5, 15, CAB_TOP - 1, z1, {**walnut, "north": "shelf_back"}, name="cab_back"))
    els.append(Gr.box(SHELF[0] - 1, y0 + 1, z0, SHELF[0], CAB_TOP - 1, z1 - 0.5, walnut, name="cab_divider"))
    # 柜门（观众右手边，x 1…7.5）+ 黄铜拉手
    dw, dh = SHELF[0] - 2, CAB_TOP - 1 - (y0 + 1)
    els.append(Gr.box(1, y0 + 1, z0, SHELF[0] - 1, CAB_TOP - 1, z0 + 1,
                      {"north": ("door", [0, 0, dw, dh]), "up": "walnut", "down": "walnut", "east": "walnut", "west": "walnut"},
                      name="door"))
    els.append(Gr.box(6.0, 8.5, z0 - 0.5, 6.5, 10.5, z0, {f: "brass" for f in ("north", "east", "west", "up", "down")}, name="knob"))
    # 开格里竖放的唱片（书脊朝外）
    sx0, sx1 = SHELF
    els.append(Gr.box(sx0, y0 + 1, RECORD_Z0, sx1, y0 + 1 + 10.5, z1 - 0.5,
                      {"north": ("spines", [0, 0, sx1 - sx0, 10.5]), "up": "shelf_back"}, name="records"))
    return els


def _player():
    x0, x1, z0, z1 = PLINTH
    py0, py1 = PLINTH_Y
    els = []
    for fx in (0.5, 13.5):                       # 四只减震脚
        for fz in (2.0, 12.0):
            els.append(Gr.box(fx, CAB_TOP, fz, fx + 2, py0, fz + 1.5, {f: "rubber" for f in ALL6}, name="foot"))
    els.append(Gr.box(x0, py0, z0, x1, py1, z1,
                      {"up": ("plinth_top", [0, 0, x1 - x0, z1 - z0], 180), "north": ("plinth_front", [0, 0, x1 - x0, py1 - py0]),
                       "south": "plinth_side", "east": "plinth_side", "west": "plinth_side", "down": "plinth_side"},
                      name="plinth"))
    for hx in (3.0, 11.0):                       # 后面的防尘盖铰链（盖子本身不做）
        els.append(Gr.box(hx, py1 - 1.5, z1, hx + 2, py1, z1 + 0.5, {f: "plinth_side" for f in ALL6}, name="hinge"))
    # 启停键、33 / 45 转速键（凸出顶面 0.5）
    side = {f: "key_side" for f in ("north", "south", "east", "west")}
    kx0, kx1, kz0, kz1 = START_KEY
    els.append(Gr.box(kx0, DECK, kz0, kx1, DECK + 0.5, kz1, {**side, "up": ("key_start", [0, 0, 1, 1.5], 180)}, name="key_start"))
    for label, (sx0, sx1, sz0, sz1) in SPEED_KEYS.items():
        els.append(Gr.box(sx0, DECK, sz0, sx1, DECK + 0.5, sz1, {**side, "up": (f"key_{label}", [0, 0, 1, 0.5], 180)},
                          name=f"key_{label}"))
    # 变速推子：槽 + 银色推子帽
    px0, px1, pz0, pz1 = PITCH
    els.append(_raw(px0 + 0.25, DECK, pz0, px1 - 0.25, DECK + 0.05, pz1, {"up": "slot"}, name="pitch_slot"))
    els.append(Gr.box(px0, DECK, 4.0, px1, DECK + 0.5, 4.5, {f: "chrome" for f in ("north", "south", "east", "west", "up")},
                      name="pitch_cap"))
    # 唱臂底座（不转的那圈）和臂架
    ax, _, az = ARM_PIVOT
    els.append(Gr.box(ax - 1.5, DECK, az - 1.5, ax + 1.5, DECK + 0.5, az + 1.5, {f: "arm_black" for f in ("north", "south", "east", "west", "up")},
                      name="arm_base"))
    rx0, rx1, rz0, rz1 = ARM_REST
    els.append(Gr.box(rx0, DECK, rz0, rx1, DECK + 1.5, rz1, {f: "arm_black" for f in ("north", "south", "east", "west", "up")},
                      name="arm_rest"))
    # 唱盘下面的轴承座（唱盘本身是 BER 画的部件）
    cx, _, cz = PLATTER_CENTER
    els.append(_raw(cx - 0.75, DECK, cz - 0.75, cx + 0.75, DECK + 0.25, cz + 0.75, {f: "chrome" for f in ("north", "south", "east", "west", "up")},
                    name="platter_bearing"))
    return els


def set_elements():
    """整套的静态几何（整套坐标系）：Hi-Fi 柜 + 唱机底座、按键、唱臂底座。唱盘、唱片、唱臂、电源灯是部件。"""
    return _cabinet() + _player()


def set_textures():
    t = _cabinet_textures()
    t.update(_player_textures())
    return t


# ------------------------------------------------------------------ 部件
def arm_play_deg():
    """唱臂放到唱片最外圈引入纹上的转角（和 preview_sets.pose / BER 同一个约定：绕 y 轴右手定则，度）。
    静止时唱臂朝前（−z），转角 θ 时针尖在转轴 + (−L·sinθ, ·, −L·cosθ)；取针尖离唱盘中心最接近 GROOVE_START 的整数度。"""
    ax, _, az = ARM_PIVOT
    cx, _, cz = PLATTER_CENTER
    best = None
    for deg in range(-90, 1):
        t = math.radians(deg)
        sx, sz = ax - ARM_LEN * math.sin(t), az - ARM_LEN * math.cos(t)
        err = abs(math.hypot(sx - cx, sz - cz) - GROOVE_START)
        if best is None or err < best[0] - 1e-9:
            best = (err, deg)
    return float(best[1])


# 转动的分工（用户在 Task 10 审美关卡选"只转标签纹路"）：唱盘、唱片是台阶圆，转到非 90° 的角度外沿会锯齿，
# 所以它们（连同金边、黑边、同心纹路）不转；转的只有轴（turntable_spindle）和贴在唱片上的一张标签层
# （turntable_label：红标签 + 不对称的印字条 + 纹路上的一道反光），标签层不透明的像素离外沿至少半格。
LABEL_Y = PLATTER_H + RECORD_H + 0.05          # 标签层贴在唱片顶面上方一点（避免深度冲突）
SPIN_LIMIT = RECORD_D / 2 - 0.5                # 标签层不透明像素的最大半径（单位）
STRIPE = (236, 226, 196)                       # 标签上的米白印字条
STRIPE_INK = (60, 40, 36)


def _platter_part():
    top, side = "mat", "side"
    els = _round((0, 0, 0), PLATTER_D, 0, PLATTER_H, top, side, "platter")
    Gr.write_part("turntable_platter", els, {"mat": _mat_top(), "side": _platter_side()})


def _spindle_part():
    """唱盘中心的轴（单独一个部件，跟着唱盘的角度转）。"""
    els = [_raw(-0.25, PLATTER_H, -0.25, 0.25, PLATTER_H + 0.75, 0.25, {f: "spindle" for f in ("north", "south", "east", "west", "up")},
                name="spindle")]
    Gr.write_part("turntable_spindle", els, {"spindle": Gr.flat(CHROME, "chrome", edge=False)})


def _groove_rgb(dist):
    """唱片顶面（_record_top）在离中心 dist 细节像素处的颜色：纹路环或黑胶（和 _record_top 同一组环）。"""
    R = int(RECORD_D / 2 * Gr.PX)
    for r in range(17, R - 3, 3):
        if r * r < dist * dist <= (r + 1) * (r + 1):
            return GROOVE
    return VINYL


def _label_top():
    """标签层（RECORD_D × RECORD_D，外面透明）：红标签（和 _record_top 同色同大小）、标签上半边一条米白印字条
    （带几个深色"字"），纹路区一道 24° 的反光（把底下的纹路提亮，纹路线还在）。都在 SPIN_LIMIT 以内。"""
    d = RECORD_D
    img = Gr.face(d, d, lambda i, j: None)
    px, cv = img.load(), img.info["pbr"]
    c = d / 2 * Gr.PX
    lim = SPIN_LIMIT * Gr.PX

    def put(x, y, rgb, mat, h):
        px[x, y] = tuple(rgb) + (255,)
        cv.set(x, y, mat, h)
    for y in range(int(2 * c)):
        for x in range(int(2 * c)):
            dx, dy = x + 0.5 - c, y + 0.5 - c
            dist = math.hypot(dx, dy)
            if dist > lim:
                continue
            if dist <= 13:
                rgb = LABEL
                if 7 < dist <= 8:
                    rgb = Gr.shade(LABEL, 0.88)                     # 标签上一圈细线
                if -10 <= dy <= -6 and abs(dx) <= 8 and dist <= 12:  # 印字条（只在上半边：不对称）
                    rgb = STRIPE
                    if dy in (-8.5,) and int(dx + 8) % 3 != 2 and abs(dx) <= 6:
                        rgb = STRIPE_INK                            # 一行小"字"
                put(x, y, rgb, "plastic", 130)
            elif dist <= 14:
                put(x, y, LABEL_DARK, "plastic", 128)
            elif dist > 17:
                ang = math.degrees(math.atan2(dy, dx))
                if -102 <= ang <= -78:                              # 一道反光（12 点方向，24° 宽）
                    k = 1.0 + 0.9 * (1 - abs(ang + 90) / 12)
                    put(x, y, Gr.shade(_groove_rgb(dist), k), "gloss", 132)
    return img


def _label_part():
    """标签层：一张平面，只有顶面，以唱盘中心为原点，跟着唱盘的角度转。"""
    r = RECORD_D / 2
    els = [_raw(-r, LABEL_Y, -r, r, LABEL_Y, r, {"up": ("label", [0, 0, _num(RECORD_D), _num(RECORD_D)])}, name="label")]
    Gr.write_part("turntable_label", els, {"label": _label_top()})


def _disc_part():
    """放在唱盘上的母带唱片：坐标以唱盘中心（底座顶面）为原点，躺在胶垫上。"""
    els = _round((0, 0, 0), RECORD_D, PLATTER_H, PLATTER_H + RECORD_H, "top", "rim", "record")
    Gr.write_part("turntable_disc", els, {"top": _record_top(), "rim": Gr.flat(Gr.shade(VINYL, 1.3), "gloss", 16, 1, edge=False)})


def _tonearm_part():
    """唱臂（坐标以转轴为原点，静止时朝前 −z）：转座、银色臂管、后面的配重、前端的唱头壳（带 22.5° 偏角）和针。"""
    y_tube = PLATTER_H + RECORD_H + 1.0           # 臂管高度：唱片上方 1 单位
    chrome = {f: "chrome" for f in ("north", "south", "east", "west", "up", "down")}
    black = {f: "black" for f in ("north", "south", "east", "west", "up", "down")}
    els = [
        _raw(-1.0, 0.5, -1.0, 1.0, 1.25, 1.0, black, name="arm_gimbal"),
        _raw(-0.5, 1.25, -0.5, 0.5, y_tube + 0.5, 0.5, chrome, name="arm_post"),
        _raw(-0.25, y_tube, -ARM_LEN + 1.25, 0.25, y_tube + 0.5, 0.5, chrome, name="arm_tube"),
        _raw(-0.75, y_tube - 0.25, 0.75, 0.75, y_tube + 0.75, 2.5, black, name="counterweight"),
        _raw(-0.5, y_tube - 0.25, 1.0, 0.5, y_tube + 0.75, 1.25, chrome, name="counterweight_ring"),
        _raw(-0.5, y_tube - 0.25, -ARM_LEN - 0.25, 0.5, y_tube + 0.25, -ARM_LEN + 1.5, black, name="headshell",
             rotation={"origin": [0, y_tube, -ARM_LEN + 1.25], "axis": "y", "angle": 22.5}),
        _raw(-0.25, PLATTER_H + RECORD_H, -ARM_LEN - 0.25, 0.25, y_tube - 0.25, -ARM_LEN + 0.25,
             {f: "stylus" for f in ("north", "south", "east", "west", "down")}, name="cartridge"),
    ]
    Gr.write_part("tonearm", els, {"chrome": Gr.flat(CHROME, "chrome", edge=False), "black": Gr.flat(ARM_BLACK, "black_metal", edge=False),
                                   "stylus": Gr.flat((236, 200, 60), "plastic", edge=False)})


def _power_lamp(on):
    """电源灯（主格坐标，multipart 用）：亮的稍大一圈（0.05），盖住灭的那颗。"""
    x0, x1, z0, z1 = POWER_LAMP
    e = Gr.box(x0, DECK, z0, x1, DECK + 1.0, z1, {f: "lamp" for f in ("north", "south", "east", "west", "up")},
               name="power_lamp", emissive=on)
    if on:
        e["from"] = [_num(v - 0.05) for v in e["from"]]
        e["to"] = [_num(v + 0.05) for v in e["to"]]
    tex = Gr.flat(LAMP_ON, "led_on", edge=False) if on else Gr.flat(LAMP_OFF, "glass", edge=False)
    return [e], {"lamp": tex}


def _parts():
    _platter_part()
    _spindle_part()
    _disc_part()
    _label_part()
    _tonearm_part()
    for on in (True, False):
        Gr.write_part(f"turntable_power_{'on' if on else 'off'}", *_power_lamp(on))


def parts_data():
    return {"frame": "north-facing set coordinates in 1/16 block; main cell (hi-fi cabinet) spans y 0..16, the turntable y 16..32",
            "platterCenter": list(PLATTER_CENTER), "armPivot": list(ARM_PIVOT),
            "armRestDeg": ARM_REST_DEG, "armPlayDeg": arm_play_deg(),
            "yaw": "degrees about +y, right-handed (preview_sets.pose); the arm at 0 points to the front (-z)"}


def _parts_json():
    """BER 用的坐标（Task 10 的 Java 读这个文件，不手抄数字）。"""
    path = os.path.join(Gr.ASSETS, "riffcraft_parts", PLAYER_ID + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(parts_data(), fh, indent=1)


ITEM_DISPLAY = {     # 物品显示整套（1 × 2 格）
    "gui": {"rotation": [30, 225, 0], "translation": [0, -3.5, 0], "scale": [0.36, 0.36, 0.36]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.15, 0.15, 0.15]},
    "fixed": {"rotation": [0, 180, 0], "translation": [0, -3.5, 0], "scale": [0.36, 0.36, 0.36]},
    "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2, 0], "scale": [0.2, 0.2, 0.2]},
    "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, -2, 0], "scale": [0.24, 0.24, 0.24]},
    "firstperson_lefthand": {"rotation": [0, 225, 0], "translation": [0, -2, 0], "scale": [0.24, 0.24, 0.24]},
}


def turntable():
    els, tex = set_elements(), set_textures()
    lamps = [({"playing": True}, "part/turntable_power_on"), ({"playing": False}, "part/turntable_power_off")]
    Gr.write_multiblock(PLAYER_ID, Gr.SHAPES["RECORD_PLAYER"], els, tex, parts=lamps)
    _parts()
    _parts_json()
    refs = {k: v if isinstance(v, str) else Gr.write_texture(v) for k, v in tex.items()}
    Gr.write_model(f"item/{PLAYER_ID}", els, refs, {"parent": "minecraft:block/block", "display": ITEM_DISPLAY})



# ------------------------------------------------------------------ 审美关卡预览（tools/preview_sets.py record_player）
def _register_preview():
    import preview_sets as PS
    shape = Gr.SHAPES["RECORD_PLAYER"]
    rest, play = ARM_REST_DEG, arm_play_deg()
    # 唱盘、唱片不转；轴和标签层按 BER 的约定转（从上往下看顺时针 = 绕 +y 的负角度）
    empty = [("turntable_platter", PS.pose(PLATTER_CENTER)), ("turntable_spindle", PS.pose(PLATTER_CENTER)),
             ("tonearm", PS.pose(ARM_PIVOT, yaw=rest))]
    loaded = [("turntable_platter", PS.pose(PLATTER_CENTER)), ("turntable_spindle", PS.pose(PLATTER_CENTER)),
              ("turntable_disc", PS.pose(PLATTER_CENTER)), ("turntable_label", PS.pose(PLATTER_CENTER)),
              ("tonearm", PS.pose(ARM_PIVOT, yaw=rest))]
    playing = [("turntable_platter", PS.pose(PLATTER_CENTER)), ("turntable_spindle", PS.pose(PLATTER_CENTER, yaw=-30)),
               ("turntable_disc", PS.pose(PLATTER_CENTER)), ("turntable_label", PS.pose(PLATTER_CENTER, yaw=-30)),
               ("tonearm", PS.pose(ARM_PIVOT, yaw=play))]
    scenes = [{"name": n, "block": PLAYER_ID, "shape": shape, "state": st, "parts": parts}
              for n, st, parts in (("empty", {"playing": False}, empty),
                                   ("loaded", {"playing": False}, loaded),
                                   ("playing", {"playing": True}, playing))]
    far = {"scenes": ["empty", "loaded", "playing"], "distance": 8}
    # 比例对照：观众右手边放录音台整套（2 × 2），再往右地上放一个效果器（世界里按 0.5 倍画，同 PedalBlockRenderer）
    desk = [(f"riffcraft:block/recording_desk_cell{i}",
             PS.place(tuple(o + d for o, d in zip(Gr.cell_origin(c), (-24, 0, 0)))))
            for i, c in enumerate(Gr.SHAPES["DESK"])]
    compare = desk + [("riffcraft:item/pedal_verdant_od", PS.place((-64, 0, -2), scale=0.5))]
    PS.register("record_player", {"kind": "blocks", "scenes": scenes, "compare": compare, "far": far})


_register_preview()


if __name__ == "__main__":
    import gen_gear
    sys.exit(gen_gear.main())
