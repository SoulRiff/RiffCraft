#!/usr/bin/env python3
"""
试点样张：每件出"改前 / 改后"（普通光照，同角度）和"带光照近似"两种图。
用法：python3 tools/pilot_sheets.py <旧资源目录（含 riffcraft/）> <输出目录> [guitar|pedal|amp|receiver|scene ...]
"""
import math
import os
import sys

from PIL import Image, ImageDraw, ImageFont

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import preview as P  # noqa: E402
import preview_lit as PL  # noqa: E402

BG = (70, 76, 88)
NEW = P.ASSETS
OLD = OUT = None


def model(ref, old=False, dy=0):
    P.ASSETS = OLD if old else NEW
    P._tex_cache.clear()
    return P.load_model("riffcraft:" + ref)


def shot(parts, cam, size, lit=False, dark=False, old=False, keep=None, ss=2, crop=None):
    """parts：[(ref, 变换)]；keep：元素过滤（特写用）；crop：(x0, y0, x1, y1) 比例。"""
    fs = []
    for ref, tf in parts:
        m = model(ref, old)
        if keep:
            m = dict(m, elements=[e for e in m["elements"] if keep(e)])
        fs += PL.faces(m, tf) if lit else P.collect_faces(m, tf, dark=dark)
    im = PL.render(fs, cam, size, dark=dark, ss=ss) if lit else P.render(fs, cam, size=size)
    im = P.bg(im, (28, 30, 36) if dark else BG)
    if crop:
        im = im.crop(tuple(int(size * v) for v in crop))
    return im.convert("RGB")


def _font(n):
    try:
        return ImageFont.load_default(n)
    except TypeError:
        return ImageFont.load_default()


def tag(im, text):
    d = ImageDraw.Draw(im)
    f = _font(16)
    w = d.textbbox((0, 0), text, font=f)[2]
    d.rectangle([8, 8, 18 + w, 32], fill=(24, 26, 32))
    d.text((13, 12), text, fill=(236, 238, 242), font=f)
    return im


def sheet(name, ims, cols, note=None):
    w, h = max(i.width for i in ims), max(i.height for i in ims)
    rows = (len(ims) + cols - 1) // cols
    o = Image.new("RGB", (cols * w + (cols + 1) * 6, rows * h + (rows + 1) * 6 + (24 if note else 0)), (24, 26, 32))
    for k, im in enumerate(ims):
        o.paste(im, (6 + k % cols * (w + 6), 6 + k // cols * (h + 6)))
    if note:
        ImageDraw.Draw(o).text((10, o.height - 22), note, fill=(200, 205, 214), font=_font(14))
    os.makedirs(OUT, exist_ok=True)
    o.save(os.path.join(OUT, name + ".png"))
    print(name)


PLAIN = "Plain = vanilla lighting, colour only. Offline render, not an in-game screenshot."
LIT = PL.LABEL + ": key light + sky reflection from the _n / _s maps. Offline render."


def guitar():
    g = "item/guitar_stratoblaster_sunburst3_strung"
    one = [(g, P.ident)]
    tall = (0.28, 0, 0.72, 1)
    F, Q, B, BQ, SB, ST = (0, 0, 1), (-0.75, 0.3, 1), (0, 0, -1), (0.8, 0.3, -1), (-1, 0.12, 0.12), (1, 0.12, 0.12)
    sheet("before_after_guitar", [tag(shot(one, c, 1100, old=o, crop=tall), t) for o, c, t in (
        (True, F, "OLD front"), (False, F, "NEW front"), (True, Q, "OLD 3/4 bass side"), (False, Q, "NEW 3/4 bass side"))], 4, PLAIN)
    sheet("before_after_guitar_back", [tag(shot(one, c, 1100, old=o, crop=tall), t) for o, c, t in (
        (True, B, "OLD back"), (False, B, "NEW back"), (True, BQ, "OLD 3/4 back"), (False, BQ, "NEW 3/4 back"))], 4, PLAIN)
    slim = (0.36, 0, 0.64, 1)
    sheet("guitar_side", [tag(shot(one, c, 1200, old=o, lit=l, crop=slim), t) for o, c, l, t in (
        (True, SB, False, "OLD bass side"), (False, SB, False, "NEW bass side"), (False, SB, True, "NEW lit approx"),
        (True, ST, False, "OLD treble side"), (False, ST, False, "NEW treble side"))], 5, PLAIN)
    head = lambda e: e["from"][1] >= 20.2 and e.get("name") != "fret" or e.get("name") == "nut"
    body = lambda e: e["to"][1] <= 7.6 or (e["from"][1] < 6 and e["to"][1] < 9)
    sheet("guitar_closeup_headstock_nut", [
        tag(shot(one, F, 760, keep=head), "NEW front"), tag(shot(one, (0.75, 0.35, 1), 760, keep=head), "NEW 3/4"),
        tag(shot(one, (-0.6, -0.7, 1), 760, keep=head, lit=True), "NEW from the nut, lit approx"), tag(shot(one, B, 760, keep=head), "NEW back"),
        tag(shot(one, F, 760, old=True, keep=lambda e: e["from"][1] >= 20.4), "OLD front"), tag(shot(one, (0.75, 0.35, 1), 760, keep=head, lit=True), "NEW 3/4, lit approx")], 3, PLAIN)
    hw = lambda e: e.get("name") in ("trem", "trem_wall", "saddle", "pickup", "pickup_end", "knob", "knob_part", "switch", "switch_stem", "switch_slot") or (
        e.get("name") == "guard" and e["to"][1] < 13)
    sheet("guitar_closeup_knobs_bridge", [
        tag(shot(one, F, 900, crop=(0, 0.25, 1, 1), keep=body), "NEW front"), tag(shot(one, (0.3, 0.9, 1), 900, keep=hw), "NEW, body hidden"),
        tag(shot(one, (0.3, 0.9, 1), 900, keep=hw, lit=True), "NEW, body hidden, lit approx")], 3, PLAIN)
    sheet("lit_guitar", [tag(shot(one, c, 1100, lit=True, crop=tall), t) for c, t in (
        (F, "front"), (Q, "3/4 bass side"), ((0.75, 0.3, 1), "3/4 treble side"), (BQ, "3/4 back"))], 4, LIT)


def pedal():
    e, v = "item/pedal_echolane_dl", "item/pedal_verdant_od"
    Q, F, R = (0.45, 1.0, -0.8), (0, 1, -0.75), (0.7, 0.45, 1)
    one = lambda r: [(r, P.ident)]
    sheet("before_after_pedal", [tag(shot(one(r), c, 560, old=o), ("OLD " if o else "NEW ") + t) for r, c, o, t in (
        (e, Q, True, "EL-3 off"), (e + "_on", F, True, "EL-3 on"), (e, Q, False, "EL-3 off"), (e + "_on", F, False, "EL-3 on"),
        (v, Q, True, "VD-9 off"), (v + "_on", F, True, "VD-9 on"), (v, Q, False, "VD-9 off"), (v + "_on", F, False, "VD-9 on"))], 4, PLAIN)
    L = (0.5, 0.7, -1)
    sheet("lit_pedal", [tag(shot(one(r), c, 640, lit=True, dark=d), t) for r, c, d, t in (
        (e, L, False, "EL-3 LED off, day"), (e + "_on", L, False, "EL-3 LED on, day"), (e + "_on", L, True, "EL-3 LED on, dark"),
        (v, L, False, "VD-9 LED off, day"), (v + "_on", L, False, "VD-9 LED on, day"), (v + "_on", R, False, "VD-9 back"))], 3, LIT)


def amp():
    st = [("block/cabinet_brit_412", P.ident), ("block/amp_head_brit", P.translate_scale(0, 16, 0))]
    hd = [("block/amp_head_brit", P.ident)]
    F, Q, B = (0, 0, -1), (0.6, 0.45, -1), (-0.6, 0.5, 1)
    sheet("before_after_amp", [tag(shot(st, c, 760, old=o), ("OLD " if o else "NEW ") + t) for c, o, t in (
        (F, True, "front"), (Q, True, "3/4"), (B, True, "back"), (F, False, "front"), (Q, False, "3/4"), (B, False, "back"))], 3, PLAIN)
    sheet("before_after_amp_head", [tag(shot(hd, (0.3, 0.3, -1), 900, old=o, crop=(0, 0.2, 1, 0.8)), t) for o, t in ((True, "OLD"), (False, "NEW"))], 2, PLAIN)
    sheet("lit_amp", [tag(shot(st, c, 800, lit=True, dark=d), t) for c, d, t in (
        (Q, False, "3/4, day"), (B, False, "back, day"), (Q, True, "3/4, dark: pilot lamp"))], 3, LIT)


def receiver():
    one = [("block/wireless_receiver", P.ident)]
    F, Q, B = (0, 0, -1), (0.6, 0.6, -1), (-0.6, 0.5, 1)
    sheet("before_after_receiver", [tag(shot(one, c, 640, old=o), ("OLD " if o else "NEW ") + t) for c, o, t in (
        (F, True, "front"), (Q, True, "3/4"), (B, True, "back"), (F, False, "front"), (Q, False, "3/4"), (B, False, "back"))], 3, PLAIN)
    sheet("lit_receiver", [tag(shot(one, c, 700, lit=True, dark=d), t) for c, d, t in (
        (Q, False, "3/4, day"), ((-0.5, 1.2, -0.7), False, "from above"), (Q, True, "3/4, dark"))], 3, LIT)


# ---------------------------------------------------------------- 合影：玩家 + 四件，都按游戏里的真实大小
def _rot(ax, deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return {"x": lambda p: (p[0], p[1] * c - p[2] * s, p[1] * s + p[2] * c), "y": lambda p: (p[0] * c + p[2] * s, p[1], -p[0] * s + p[2] * c),
            "z": lambda p: (p[0] * c - p[1] * s, p[0] * s + p[1] * c, p[2])}[ax]


def worn(px, pz):
    """GuitarPose.applyBodyToGuitar（演奏姿势）照搬；玩家脚下在 (px, 0, pz)，面朝北，按原版 0.9375 缩放。"""
    def t(p):
        q = tuple((v / 16 - 0.5) * 0.9 for v in p)
        for ax, d in (("x", 8), ("z", -58), ("y", 180), ("z", 180)):
            q = _rot(ax, d)(q)
        x, y, z = q[0] - 0.16, q[1] + 0.70, q[2] - 0.24
        return (px - x * 15, (1.5 - y) * 15, pz + z * 15)
    return t


def _flat(name, rgb, size=16, fn=None):
    """场景用的临时贴图：放进贴图缓存，不写盘。"""
    im = Image.new("RGBA", (size, size), rgb + (255,))
    if fn:
        for y in range(size):
            for x in range(size):
                im.putpixel((x, y), fn(x, y) + (255,))
    P._tex_cache["scene:" + name] = im
    P._tex_cache["scene:" + name + "_n"] = Image.new("RGBA", (size, size), (128, 128, 255, 255))
    P._tex_cache["scene:" + name + "_s"] = Image.new("RGBA", (size, size), (40, 10, 0, 255))
    return "scene:" + name


def _player(px, pz):
    """32 像素高的玩家色块（自己画的，不用任何皮肤）；双臂抬到弹琴的位置。"""
    k = 0.9375
    skin, shirt, jean, hair, shoe = (178, 132, 104), (62, 74, 96), (52, 54, 72), (58, 40, 32), (70, 66, 66)

    def head(x, y):
        if y < 2 or (y < 4 and x in (0, 7)):
            return hair
        if y == 4 and x in (1, 6):
            return (238, 238, 238)
        if y == 4 and x in (2, 5):
            return (60, 70, 120)
        return (150, 104, 82) if y == 6 and 2 <= x <= 5 else skin
    tx = {"skin": _flat("skin", skin), "shirt": _flat("shirt", shirt), "jean": _flat("jean", jean), "hair": _flat("hair", hair), "shoe": _flat("shoe", shoe),
          "face": _flat("face", skin, 8, head)}
    els = []

    def box(a, b, key, faces=None, rot=None):
        e = {"from": [px + a[0] * k, a[1] * k, pz + a[2] * k], "to": [px + b[0] * k, b[1] * k, pz + b[2] * k],
             "faces": {d: {"texture": "#" + (faces or {}).get(d, key), "uv": [0, 0, 16, 16]} for d in ("north", "south", "east", "west", "up", "down")}}
        if rot:
            e["rotation"] = {"angle": rot[0], "axis": rot[1], "origin": [px + rot[2][0] * k, rot[2][1] * k, pz + rot[2][2] * k]}
        els.append(e)
    for x in (-4, 0.02):
        box((x, 0, -2), (x + 3.98, 2, 2), "shoe")
        box((x, 2, -2), (x + 3.98, 12, 2), "jean")
    box((-4, 12, -2), (4, 24, 2), "shirt")
    box((-4, 24, -4), (4, 32, 4), "skin", {"north": "face", "south": "hair", "up": "hair"})
    for x, a in ((4, 22.5), (-8, 45)):                          # 抬起的双臂：右手在琴身、左手在琴颈
        r = (a, "x", (0, 22, 0))
        box((x, 18, -2), (x + 4, 24, 2), "shirt", rot=r)
        box((x, 12, -2), (x + 4, 18, 2), "skin", rot=r)
    return {"textures": tx, "elements": els}


def _floor(x0, x1, z0, z1):
    def plank(x, y):
        b = y // 4
        if y % 4 == 3 or x == (3 + b * 7) % 16:
            return (96, 74, 46)
        return ((158, 126, 78), (150, 118, 72), (164, 132, 84), (146, 114, 70))[(b + (x + b * 5) // 6) % 4]
    ref = _flat("plank", (150, 118, 72), 16, plank)
    return {"textures": {"p": ref}, "elements": [{"from": [x * 16, -2, z * 16], "to": [x * 16 + 16, 0, z * 16 + 16], "faces": {
        d: {"texture": "#p", "uv": [0, 0, 16, 16 if d == "up" else 2]} for d in ("up", "north", "east")}} for x in range(x0, x1) for z in range(z0, z1)]}


def scene():
    ims = []
    small = lambda dx, dz: (lambda p: ((p[0] - 8) * 0.5 + 8 + dx, p[1] * 0.5, (p[2] - 8) * 0.5 + 8 + dz))
    for lit, dark, text in ((False, False, "vanilla lighting"), (True, False, "lit approx, day"), (True, True, "lit approx, dark")):
        px, pz = -14, 0
        parts = [("block/cabinet_brit_412", P.ident), ("block/amp_head_brit", P.translate_scale(0, 16, 0)), ("block/wireless_receiver", P.translate_scale(16, 0, -4)),
                 ("item/pedal_echolane_dl_on", small(-3, -17)), ("item/pedal_verdant_od", small(4, -17)), ("item/guitar_stratoblaster_sunburst3_strung", worn(px, pz))]
        fs, g = [], PL.faces if lit else P.collect_faces
        for ref, tf in parts:
            fs += g(model(ref), tf)
        for m in (_player(px, pz), _floor(-2, 2, -1, 1)):
            fs += g(m, P.ident)
        im = PL.render(fs, (0.12, 0.38, -1), 1000, dark=dark) if lit else P.render(fs, (0.12, 0.38, -1), size=1000)
        ims.append(tag(P.bg(im, (28, 30, 36) if dark else BG).crop((0, 220, 1000, 780)).convert("RGB"), text))
    sheet("scene", ims, 1, "In-game sizes: player 1.875 blocks, pedals x0.5, guitar pose from GuitarPose. " + LIT)


def v2():
    """第二版对照：<旧资源目录> 传试点版的资源。"""
    g = "item/guitar_stratoblaster_sunburst3_strung"
    one, tall = [(g, P.ident)], (0.28, 0, 0.72, 1)
    F, Q = (0, 0, 1), (-0.75, 0.3, 1)
    name = lambda o: "PILOT " if o else "V2 "
    for lit, note in ((False, PLAIN), (True, LIT)):
        sheet("guitar_" + ("lit" if lit else "plain"), [tag(shot(one, c, 1100, lit=lit, old=o, crop=tall), name(o) + t)
                                                       for c, t in ((F, "front"), (Q, "3/4")) for o in (True, False)], 4, note)
    close = lambda c, lit, o, t: tag(shot(one, c, 2000, lit=lit, old=o, ss=1, crop=(0.36, 0.72, 0.66, 0.96)), name(o) + t)
    sheet("guitar_bridge_pickup", [close(c, l, o, t) for c, l, t in ((F, False, "front"), ((-0.4, 0.5, 1), False, "above"), (F, True, "front, lit approx"))
                                   for o in (True, False)], 2, "Pickup angle is an estimate, no measured source. " + LIT)
    st = [(g + "_strap", P.ident)]
    sheet("guitar_strap", [tag(shot(st, c, 800, old=o, crop=(0.2, 0, 0.8, 1)), name(o) + t) for c, t in (((0, 0, -1), "back"), ((-1, 0.3, 0.5), "side"))
                           for o in (True, False)], 4, PLAIN)
    amp_ = [("block/cabinet_brit_412", P.ident), ("block/amp_head_brit", P.translate_scale(0, 16, 0))]
    for lit, note in ((False, PLAIN), (True, LIT)):
        sheet("amp_" + ("lit" if lit else "plain"), [tag(shot(amp_, c, 760, lit=lit, old=o), name(o) + t)
                                                    for c, t in (((0.6, 0.45, -1), "3/4"), ((-0.6, 0.5, 1), "back")) for o in (True, False)], 4, note)


FAMILY = {"stratoblaster": ("sunburst3", "olympic_white", "fiesta_red", "black", "surf_green"), "pacifico": ("sonic_blue", "black", "natural"),
          "rx": ("black", "jewel_blue", "pearl_white"), "jemm": ("white", "purple", "jade"), "soloest": ("black", "snow_white", "glacier_blue")}


def stage_a():
    """铺开第一批 16 把：总览 + 每个型号的改前 / 改后。"""
    g = lambda m, c, s="_strung": [(f"item/guitar_{m}_{c}{s}", P.ident)]
    F, B, Q = (0, 0, 1), (0, 0, -1), (-0.75, 0.3, 1)
    tall, name = (0.27, 0, 0.73, 1), lambda o: "BEFORE " if o else "AFTER "
    for lit, note in ((False, PLAIN), (True, LIT)):
        sheet("lineup_" + ("lit" if lit else "plain"), [tag(shot(g(m, c), F, 900, lit=lit, crop=tall), f"{m} {c}") for m, cs in FAMILY.items() for c in cs if c != "sunburst3"], 8, note)
    for m, cs in FAMILY.items():
        c = cs[1] if m == "stratoblaster" else cs[0]
        d = cs[2]
        for lit, note in ((False, PLAIN), (True, LIT)):
            ims = [tag(shot(g(m, c), v, 900, lit=lit, old=o, crop=tall), name(o) + t) for v, t in ((F, "front"), (B, "back"), (Q, "3/4")) for o in (True, False)]
            ims += [tag(shot(g(m, c), F, 2800, lit=lit, old=o, ss=1, crop=(0.4, 0.02, 0.548, 0.341)), name(o) + "headstock") for o in (True, False)]
            sheet(f"{m}_" + ("lit" if lit else "plain"), ims, 8, f"{m} {c}. " + note)
        close = lambda v, lit, t, x: tag(shot(g(m, d), v, 1900, lit=lit, ss=1, crop=x), "AFTER " + t)
        sheet(f"{m}_close", [close(F, False, "front", (0.32, 0.58, 0.68, 0.98)), close(F, True, "front, lit approx", (0.32, 0.58, 0.68, 0.98)),
                             close((0.6, 0.4, -1), False, "back", (0.32, 0.55, 0.68, 0.95)), close((-0.4, 0.5, 1), False, "above", (0.32, 0.58, 0.68, 0.98))], 4, f"{m} {d}. " + LIT)


def b1():
    """新琴身样品 5 把：总览 + 每把的改前 / 改后、琴头与琴桥特写。"""
    g = lambda m, c: [(f"item/guitar_{m}_{c}_strung", P.ident)]
    F, B, Q, BQ = (0, 0, 1), (0, 0, -1), (-0.75, 0.3, 1), (0.6, 0.4, -1)
    tall, name = (0.27, 0, 0.73, 1), lambda o: "BEFORE " if o else "AFTER "
    for lit, note in ((False, PLAIN), (True, LIT)):
        sheet("lineup_" + ("lit" if lit else "plain"), [tag(shot(g(m, c), v, 1000, lit=lit, crop=tall), f"{m} {c}") for v in (F, Q) for m, c in B1.items()], 5, note)
    for m, c in B1.items():
        for lit, note in ((False, PLAIN), (True, LIT)):
            ims = [tag(shot(g(m, c), v, 900, lit=lit, old=o, crop=tall), name(o) + t) for v, t in ((F, "front"), (Q, "3/4"), (B, "back")) for o in (True, False)]
            sheet(f"{m}_" + ("lit" if lit else "plain"), ims, 6, f"{m} {c}. " + note)
        ims = [tag(shot(g(m, c), v, 2200, lit=lit, ss=1, crop=x), "AFTER " + t) for v, lit, t, x in (
            (F, False, "front", (0.32, 0.58, 0.68, 0.98)), (Q, False, "3/4", (0.32, 0.56, 0.68, 0.96)), (BQ, False, "back", (0.32, 0.55, 0.68, 0.95)))]
        ims += [tag(shot(g(m, c), v, 4400, lit=lit, ss=1, crop=x), "AFTER " + t) for v, lit, t, x in (
            (F, False, "bridge, controls", (0.42, 0.74, 0.6, 0.94)), (Q, True, "bridge, lit approx", (0.42, 0.72, 0.6, 0.92)), (Q, False, "headstock", (0.41, 0.03, 0.59, 0.23)))]
        sheet(f"{m}_close", ims, 3, f"{m} {c}. " + LIT)


B1 = {"telecastor": "butterscotch", "modern_t_eco": "matte_black_gold", "jazzmeister": "candy_apple_red", "jagwire": "lake_placid_blue", "stage_t": "orange"}
B2 = {"lespole_std": "cherry_burst", "lespole_custom": "ebony", "eclipse": "candy_apple_red", "sj": "heritage_cherry"}


def b2():
    """胶合琴颈的样品 4 把：总览 + 改前 / 改后 + 琴身、琴头、五金、琴踵特写。"""
    g = lambda m, c: [(f"item/guitar_{m}_{c}_strung", P.ident)]
    F, B, Q, T, BQ, H = (0, 0, 1), (0, 0, -1), (-0.75, 0.3, 1), (0.75, 0.3, 1), (0.6, 0.4, -1), (-1, 0.35, -1.1)
    tall, name = (0.27, 0, 0.73, 1), lambda o: "BEFORE " if o else "AFTER "
    for lit, note in ((False, PLAIN), (True, LIT)):
        sheet("lineup_" + ("lit" if lit else "plain"), [tag(shot(g(m, c), v, 1100, lit=lit, crop=tall), f"{m} {c}") for v in (F, Q) for m, c in B2.items()], 4, note)
    sheet("headstocks", [tag(shot(g(m, c), v, 4400, lit=lit, ss=1, crop=x), f"{m} {t}") for v, lit, t, x in (
        (F, False, "front", (0.42, 0.05, 0.58, 0.24)), (Q, True, "lit approx", (0.42, 0.03, 0.58, 0.22)), (BQ, False, "back", (0.42, 0.03, 0.58, 0.22))) for m, c in B2.items()], 4, LIT)
    for m, c in B2.items():
        for lit, note in ((False, PLAIN), (True, LIT)):
            ims = [tag(shot(g(m, c), v, 900, lit=lit, old=o, crop=tall), name(o) + t) for v, t in ((F, "front"), (Q, "3/4"), (B, "back")) for o in (True, False)]
            sheet(f"{m}_" + ("lit" if lit else "plain"), ims, 6, f"{m} {c}. " + note)
        ims = [tag(shot(g(m, c), v, 2200, lit=lit, ss=1, crop=x), "AFTER " + t) for v, lit, t, x in (
            (F, False, "front", (0.32, 0.57, 0.68, 0.98)), (T, True, "3/4, lit approx", (0.32, 0.57, 0.68, 0.98)), (BQ, False, "back", (0.32, 0.55, 0.68, 0.96)))]
        ims += [tag(shot(g(m, c), v, 4200, lit=lit, ss=1, crop=x), "AFTER " + t) for v, lit, t, x in (
            ((-0.35, 0.6, 1), False, "bridge, pickup", (0.41, 0.68, 0.61, 0.9)), (F, False, "headstock", (0.41, 0.03, 0.61, 0.25)), (H, False, "heel", (0.42, 0.44, 0.62, 0.66)))]
        sheet(f"{m}_close", ims, 3, f"{m} {c}. " + LIT)


B3 = {"custom24": "emerald", "flyingvee": "cherry", "exploder": "natural"}


def b3():
    """提琴式拱面、V 形、折线形三把：同 b2 的版式；另出七把合影 lineup（正面 + 3/4），写在输出目录的上一层。"""
    global OUT
    g = lambda m, c: [(f"item/guitar_{m}_{c}_strung", P.ident)]
    F, B, Q, T, BQ, H = (0, 0, 1), (0, 0, -1), (-0.75, 0.3, 1), (0.75, 0.3, 1), (0.6, 0.4, -1), (-1, 0.35, -1.1)
    tall, name = (0.25, 0, 0.75, 1), lambda o: "BEFORE " if o else "AFTER "
    sheet("headstocks", [tag(shot(g(m, c), v, 4400, lit=lit, ss=1, crop=x), f"{m} {t}") for v, lit, t, x in (
        (F, False, "front", (0.40, 0.05, 0.63, 0.26)), (Q, True, "lit approx", (0.40, 0.03, 0.63, 0.24)), (BQ, False, "back", (0.37, 0.03, 0.60, 0.24))) for m, c in B3.items()], 3, LIT)
    for m, c in B3.items():
        for lit, note in ((False, PLAIN), (True, LIT)):
            ims = [tag(shot(g(m, c), v, 900, lit=lit, old=o, crop=tall), name(o) + t) for v, t in ((F, "front"), (Q, "3/4"), (B, "back")) for o in (True, False)]
            sheet(f"{m}_" + ("lit" if lit else "plain"), ims, 6, f"{m} {c}. " + note)
        ims = [tag(shot(g(m, c), v, 2200, lit=lit, ss=1, crop=x), "AFTER " + t) for v, lit, t, x in (
            (F, False, "front", (0.31, 0.55, 0.69, 0.98)), (T, True, "3/4, lit approx", (0.31, 0.55, 0.69, 0.98)), (BQ, False, "back", (0.31, 0.53, 0.69, 0.96)))]
        ims += [tag(shot(g(m, c), v, 4200, lit=lit, ss=1, crop=x), "AFTER " + t) for v, lit, t, x in (
            ((-0.35, 0.6, 1), False, "bridge, pickup", (0.43, 0.66, 0.63, 0.88)), (F, False, "headstock", (0.42, 0.03, 0.62, 0.25)), (H, False, "heel", (0.42, 0.44, 0.62, 0.66)))]
        sheet(f"{m}_close", ims, 3, f"{m} {c}. " + LIT)
    at, OUT = OUT, os.path.dirname(os.path.abspath(OUT))
    sheet("lineup", [tag(shot(g(m, c), v, 1100, crop=tall), f"{m} {c}") for v in (F, Q) for m, c in {**B2, **B3}.items()], 7, PLAIN)
    OUT = at


SETS = {"b1": b1, "b2": b2, "b3": b3, "stage_a": stage_a, "v2": v2, "guitar": guitar, "pedal": pedal, "amp": amp, "receiver": receiver, "scene": scene}

if __name__ == "__main__":
    OLD, OUT = sys.argv[1], sys.argv[2]
    for n in sys.argv[3:] or [k for k in SETS if k not in ("v2", "stage_a", "b1", "b2", "b3")]:
        SETS[n]()
